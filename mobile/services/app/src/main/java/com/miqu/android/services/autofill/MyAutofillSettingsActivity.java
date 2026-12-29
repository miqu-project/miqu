package com.miqu.android.services.autofill;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.autofill.AutofillManager;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.services.R;
import com.miqu.android.services.onnx.MiquOnnxService;
import com.miqu.android.services.voice.ModelDownloadManager;
import com.miqu.android.services.voice.ModelManagerActivity;

public class MyAutofillSettingsActivity extends AppCompatActivity {
    private DatabaseHelper databaseHelper;
    private ModelDownloadManager modelDownloader;

    private TextView overallStatusPill;
    private TextView tileVoiceState;
    private TextView tileOnnxState;
    private ImageView tileAutofillIcon;
    private TextView tileAutofillState;

    private TextView voiceSummaryText;
    private TextView voiceStatusPill;
    private TextView onnxSessionsPill;

    private MaterialCardView statusCard;
    private ImageView statusIcon;
    private TextView statusTitle;
    private TextView statusSubtitle;
    private MaterialButton enableButton;
    private TextView savedCountText;
    private TextView savedCountPill;

    private final ActivityResultLauncher<Intent> newPasswordLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    databaseHelper.addNewPassword(
                            data.getStringExtra("name"),
                            data.getStringExtra("url"),
                            data.getStringExtra("username"),
                            data.getStringExtra("password")
                    );
                    Toast.makeText(this, "Credential saved", Toast.LENGTH_SHORT).show();
                    refreshUiState();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_my_autofill_settings);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        databaseHelper = new DatabaseHelper(this);
        modelDownloader = new ModelDownloadManager(this);

        overallStatusPill = findViewById(R.id.pill_overall_status);
        tileVoiceState = findViewById(R.id.tile_voice_state);
        tileOnnxState = findViewById(R.id.tile_onnx_state);
        tileAutofillIcon = findViewById(R.id.tile_autofill_icon);
        tileAutofillState = findViewById(R.id.tile_autofill_state);

        voiceSummaryText = findViewById(R.id.text_voice_summary);
        voiceStatusPill = findViewById(R.id.pill_voice_status);
        onnxSessionsPill = findViewById(R.id.pill_onnx_sessions);

        statusCard = findViewById(R.id.card_autofill_status);
        statusIcon = findViewById(R.id.icon_autofill_status);
        statusTitle = findViewById(R.id.text_autofill_status_title);
        statusSubtitle = findViewById(R.id.text_autofill_status_subtitle);
        enableButton = findViewById(R.id.btn_enable_autofill);
        savedCountText = findViewById(R.id.text_saved_count);
        savedCountPill = findViewById(R.id.pill_saved_count);

        View.OnClickListener openVoice = v -> startActivity(new Intent(this, ModelManagerActivity.class));
        View.OnClickListener openVault = v -> startActivity(new Intent(this, PasswordActivity.class));
        View.OnClickListener openOnnx = v -> showOnnxInfoSheet();

        findViewById(R.id.card_voice_models).setOnClickListener(openVoice);
        findViewById(R.id.tile_voice).setOnClickListener(openVoice);

        findViewById(R.id.card_onnx_host).setOnClickListener(openOnnx);
        findViewById(R.id.tile_onnx).setOnClickListener(openOnnx);

        findViewById(R.id.passwords).setOnClickListener(openVault);
        findViewById(R.id.tile_autofill).setOnClickListener(openVault);

        findViewById(R.id.add_new_password_ll).setOnClickListener(v ->
                newPasswordLauncher.launch(new Intent(this, NewPasswordActivity.class)));

        enableButton.setOnClickListener(v -> openAutofillPicker());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUiState();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (modelDownloader != null) {
            modelDownloader.shutdown();
        }
    }

    private void refreshUiState() {
        int count = databaseHelper.getCredentialCount();
        savedCountText.setText(count == 0
                ? "No saved logins yet"
                : (count == 1 ? "1 saved login" : count + " saved logins"));
        savedCountPill.setText(String.valueOf(count));

        // Voice status snapshot
        boolean hasKitten = modelDownloader.getKittenDir().isDirectory()
                && hasModelFiles(modelDownloader.getKittenDir());
        boolean hasMoonshine = modelDownloader.getMoonshineDir().isDirectory()
                && hasModelFiles(modelDownloader.getMoonshineDir());
        boolean micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;

        int packsReady = (hasKitten ? 1 : 0) + (hasMoonshine ? 1 : 0);
        if (packsReady == 2 && micOk) {
            setPillStyle(voiceStatusPill, "Offline",
                    R.color.status_success_container, R.color.status_on_success_container);
            tileVoiceState.setText("Offline");
            tileVoiceState.setTextColor(ContextCompat.getColor(this, R.color.status_on_success_container));
            voiceSummaryText.setText("KittenTTS & Moonshine ready");
        } else if (packsReady > 0) {
            setPillStyle(voiceStatusPill, packsReady + "/2 packs",
                    R.color.status_purple_container, R.color.status_on_purple_container);
            tileVoiceState.setText(packsReady + "/2 ready");
            tileVoiceState.setTextColor(ContextCompat.getColor(this, R.color.status_on_purple_container));
            voiceSummaryText.setText((hasKitten ? "KittenTTS ready" : "TTS fallback")
                    + " · " + (hasMoonshine ? "Moonshine ready" : "STT fallback"));
        } else {
            int neutralBg = MaterialColors.getColor(voiceStatusPill, com.google.android.material.R.attr.colorSurfaceContainerHigh);
            int neutralFg = MaterialColors.getColor(voiceStatusPill, com.google.android.material.R.attr.colorOnSurfaceVariant);
            voiceStatusPill.setText("Fallback");
            voiceStatusPill.setBackgroundTintList(ColorStateList.valueOf(neutralBg));
            voiceStatusPill.setTextColor(neutralFg);
            tileVoiceState.setText("Fallback");
            tileVoiceState.setTextColor(neutralFg);
            voiceSummaryText.setText(micOk
                    ? "Using Android system TTS & STT"
                    : "System fallback · Mic permission needed");
        }

        // ONNX Runtime status snapshot
        int activeSessions = MiquOnnxService.getActiveSessionCount();
        int maxSessions = MiquOnnxService.MAX_CACHED_SESSIONS;
        String sessionsLabel = activeSessions + "/" + maxSessions;
        onnxSessionsPill.setText(sessionsLabel);
        tileOnnxState.setText("Ready · " + sessionsLabel);

        // Autofill status snapshot
        AutofillManager afm = getSystemService(AutofillManager.class);
        boolean active = afm != null && afm.hasEnabledAutofillServices();
        if (active) {
            int bg = ContextCompat.getColor(this, R.color.status_success_container);
            int fg = ContextCompat.getColor(this, R.color.status_on_success_container);
            statusCard.setCardBackgroundColor(bg);
            statusIcon.setImageResource(R.drawable.ic_shield_24);
            statusIcon.setColorFilter(fg);
            statusTitle.setTextColor(fg);
            statusSubtitle.setTextColor(fg);
            statusTitle.setText("Miqu Autofill Active");
            statusSubtitle.setText("Filling & saving logins across apps");
            enableButton.setVisibility(View.GONE);

            tileAutofillIcon.setImageResource(R.drawable.ic_shield_24);
            tileAutofillIcon.setBackgroundTintList(ColorStateList.valueOf(bg));
            tileAutofillIcon.setColorFilter(fg);
            tileAutofillState.setText("Active");
            tileAutofillState.setTextColor(fg);

            setPillStyle(overallStatusPill, "All ready",
                    R.color.status_success_container, R.color.status_on_success_container);
        } else {
            int bg = MaterialColors.getColor(statusCard, com.google.android.material.R.attr.colorErrorContainer);
            int fg = MaterialColors.getColor(statusCard, com.google.android.material.R.attr.colorOnErrorContainer);
            statusCard.setCardBackgroundColor(bg);
            statusIcon.setImageResource(R.drawable.ic_shield_alert_24);
            statusIcon.setColorFilter(fg);
            statusTitle.setTextColor(fg);
            statusSubtitle.setTextColor(fg);
            statusTitle.setText("Autofill Disabled");
            statusSubtitle.setText("Enable Miqu as your system provider");
            enableButton.setVisibility(View.VISIBLE);

            tileAutofillIcon.setImageResource(R.drawable.ic_shield_alert_24);
            tileAutofillIcon.setBackgroundTintList(ColorStateList.valueOf(bg));
            tileAutofillIcon.setColorFilter(fg);
            tileAutofillState.setText("Disabled");
            tileAutofillState.setTextColor(fg);

            setPillStyle(overallStatusPill, "Setup needed",
                    R.color.status_warning_container, R.color.status_on_warning_container);
        }
    }

    private void showOnnxInfoSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheet = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_onnx_info, null);
        TextView sessionsText = sheet.findViewById(R.id.sheet_onnx_sessions);
        TextView idleText = sheet.findViewById(R.id.sheet_onnx_idle);
        TextView maxSizeText = sheet.findViewById(R.id.sheet_onnx_max_size);

        sessionsText.setText(MiquOnnxService.getActiveSessionCount() + " / " + MiquOnnxService.MAX_CACHED_SESSIONS);
        idleText.setText((MiquOnnxService.IDLE_UNLOAD_MS / 60_000L) + " min · LRU");
        maxSizeText.setText((MiquOnnxService.MAX_MODEL_BYTES / (1024L * 1024L)) + " MB");

        sheet.findViewById(R.id.btn_sheet_close).setOnClickListener(v -> dialog.dismiss());
        dialog.setContentView(sheet);
        dialog.show();
    }

    private void setPillStyle(TextView pill, String text, int bgColorRes, int fgColorRes) {
        pill.setText(text);
        pill.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes)));
        pill.setTextColor(ContextCompat.getColor(this, fgColorRes));
    }

    private static boolean hasModelFiles(java.io.File dir) {
        String[] children = dir.list();
        return children != null && children.length > 0;
    }

    private void openAutofillPicker() {
        Intent intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);
        intent.setData(Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }
}
