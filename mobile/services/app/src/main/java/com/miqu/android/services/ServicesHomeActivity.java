package com.miqu.android.services;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.services.ai.AiProviderPrefs;
import com.miqu.android.services.ai.AiSettingsActivity;
import com.miqu.android.services.ocr.OcrManagerActivity;
import com.miqu.android.services.ocr.TessDataManager;
import com.miqu.android.services.onnx.MiquOnnxService;
import com.miqu.android.services.sync.SyncForegroundService;
import com.miqu.android.services.voice.ModelDownloadManager;
import com.miqu.android.services.voice.ModelManagerActivity;

import java.io.File;

public class ServicesHomeActivity extends AppCompatActivity {
    private ModelDownloadManager modelDownloader;

    private TextView overallStatusPill;
    private TextView tileVoiceState;
    private TextView tileOnnxState;
    private TextView tileOcrState;

    private TextView voiceSummaryText;
    private TextView voiceStatusPill;
    private TextView onnxSessionsPill;
    private TextView ocrSummaryText;
    private TextView ocrStatusPill;
    private TextView aiSummaryText;
    private TextView aiStatusPill;
    private TextView syncStatusPill;
    private TextView syncSummaryText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_services_home);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        modelDownloader = new ModelDownloadManager(this);

        overallStatusPill = findViewById(R.id.pill_overall_status);
        tileVoiceState = findViewById(R.id.tile_voice_state);
        tileOnnxState = findViewById(R.id.tile_onnx_state);
        tileOcrState = findViewById(R.id.tile_ocr_state);

        voiceSummaryText = findViewById(R.id.text_voice_summary);
        voiceStatusPill = findViewById(R.id.pill_voice_status);
        onnxSessionsPill = findViewById(R.id.pill_onnx_sessions);
        ocrSummaryText = findViewById(R.id.text_ocr_summary);
        ocrStatusPill = findViewById(R.id.pill_ocr_status);
        aiSummaryText = findViewById(R.id.text_ai_summary);
        aiStatusPill = findViewById(R.id.pill_ai_status);
        syncStatusPill = findViewById(R.id.pill_sync_status);
        syncSummaryText = findViewById(R.id.text_sync_summary);

        View.OnClickListener openVoice = v -> startActivity(new Intent(this, ModelManagerActivity.class));
        View.OnClickListener openOnnx = v -> showOnnxInfoSheet();
        View.OnClickListener openOcr = v -> startActivity(new Intent(this, OcrManagerActivity.class));

        findViewById(R.id.card_voice_models).setOnClickListener(openVoice);
        findViewById(R.id.tile_voice).setOnClickListener(openVoice);

        findViewById(R.id.card_onnx_host).setOnClickListener(openOnnx);
        findViewById(R.id.tile_onnx).setOnClickListener(openOnnx);

        findViewById(R.id.card_ocr_engine).setOnClickListener(openOcr);
        findViewById(R.id.tile_ocr).setOnClickListener(openOcr);

        findViewById(R.id.card_ai_provider).setOnClickListener(v ->
                startActivity(new Intent(this, AiSettingsActivity.class)));

        findViewById(R.id.card_sync_daemon).setOnClickListener(v -> {
            Intent launch = getPackageManager().getLaunchIntentForPackage(SyncForegroundService.FRONTEND_PACKAGE);
            if (launch != null) {
                startActivity(launch);
            }
        });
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
            setPillStyle(overallStatusPill, "All ready",
                    R.color.status_success_container, R.color.status_on_success_container);
        } else if (packsReady > 0) {
            setPillStyle(voiceStatusPill, packsReady + "/2 packs",
                    R.color.status_purple_container, R.color.status_on_purple_container);
            tileVoiceState.setText(packsReady + "/2 ready");
            tileVoiceState.setTextColor(ContextCompat.getColor(this, R.color.status_on_purple_container));
            voiceSummaryText.setText((hasKitten ? "KittenTTS ready" : "TTS fallback")
                    + " · " + (hasMoonshine ? "Moonshine ready" : "STT fallback"));
            setPillStyle(overallStatusPill, "Ready",
                    R.color.status_info_container, R.color.status_on_info_container);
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
            setPillStyle(overallStatusPill, "System ready",
                    R.color.status_info_container, R.color.status_on_info_container);
        }

        int activeSessions = MiquOnnxService.getActiveSessionCount();
        int maxSessions = MiquOnnxService.MAX_CACHED_SESSIONS;
        String sessionsLabel = activeSessions + "/" + maxSessions;
        onnxSessionsPill.setText(sessionsLabel);
        tileOnnxState.setText("Ready · " + sessionsLabel);

        boolean ocrInstalled = TessDataManager.isInstalled(this);
        if (ocrInstalled) {
            String size = TessDataManager.getInstalledSizeLabel(this);
            setPillStyle(ocrStatusPill, "Ready",
                    R.color.status_success_container, R.color.status_on_success_container);
            tileOcrState.setText("Ready");
            tileOcrState.setTextColor(ContextCompat.getColor(this, R.color.status_on_success_container));
            ocrSummaryText.setText("eng.traineddata · " + size);
        } else {
            int neutralBg = MaterialColors.getColor(ocrStatusPill, com.google.android.material.R.attr.colorSurfaceContainerHigh);
            int neutralFg = MaterialColors.getColor(ocrStatusPill, com.google.android.material.R.attr.colorOnSurfaceVariant);
            ocrStatusPill.setText("Setup");
            ocrStatusPill.setBackgroundTintList(ColorStateList.valueOf(neutralBg));
            ocrStatusPill.setTextColor(neutralFg);
            tileOcrState.setText("No data");
            tileOcrState.setTextColor(ContextCompat.getColor(this, R.color.status_on_warning_container));
            ocrSummaryText.setText("Tap to download eng.traineddata (~4 MB)");
        }

        AiProviderPrefs.ProviderConfig aiCfg = AiProviderPrefs.resolve(this);
        if (aiCfg != null && aiCfg.isReady()) {
            setPillStyle(aiStatusPill, aiCfg.isLocal ? "Local" : "Cloud",
                    R.color.status_purple_container, R.color.status_on_purple_container);
            String label = aiCfg.displayName + (aiCfg.model.isEmpty() ? "" : " · " + aiCfg.model);
            aiSummaryText.setText(label);
        } else {
            int neutralBg = MaterialColors.getColor(aiStatusPill, com.google.android.material.R.attr.colorSurfaceContainerHigh);
            int neutralFg = MaterialColors.getColor(aiStatusPill, com.google.android.material.R.attr.colorOnSurfaceVariant);
            aiStatusPill.setText("Setup");
            aiStatusPill.setBackgroundTintList(ColorStateList.valueOf(neutralBg));
            aiStatusPill.setTextColor(neutralFg);
            aiSummaryText.setText("Tap to configure cloud or local LLM");
        }

        if (SyncForegroundService.isRunning()) {
            setPillStyle(syncStatusPill, "Active",
                    R.color.status_success_container, R.color.status_on_success_container);
            syncSummaryText.setText("Running mTLS & Nearby sync · Tap to open MiquSync");
        } else {
            int neutralBg = MaterialColors.getColor(syncStatusPill, com.google.android.material.R.attr.colorSurfaceContainerHigh);
            int neutralFg = MaterialColors.getColor(syncStatusPill, com.google.android.material.R.attr.colorOnSurfaceVariant);
            syncStatusPill.setText("Idle");
            syncStatusPill.setBackgroundTintList(ColorStateList.valueOf(neutralBg));
            syncStatusPill.setTextColor(neutralFg);
            syncSummaryText.setText("Starts on demand when MiquSync opens");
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

    private static boolean hasModelFiles(File dir) {
        String[] children = dir.list();
        return children != null && children.length > 0;
    }
}
