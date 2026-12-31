package com.miqu.android.miqupass;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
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

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

public class MainActivity extends AppCompatActivity {
    private DatabaseHelper databaseHelper;

    private TextView overallStatusPill;
    private ImageView tileAutofillIcon;
    private TextView tileAutofillState;
    private TextView tileVaultCount;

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
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        databaseHelper = new DatabaseHelper(this);

        overallStatusPill = findViewById(R.id.pill_overall_status);
        tileAutofillIcon = findViewById(R.id.tile_autofill_icon);
        tileAutofillState = findViewById(R.id.tile_autofill_state);
        tileVaultCount = findViewById(R.id.tile_vault_count);

        statusCard = findViewById(R.id.card_autofill_status);
        statusIcon = findViewById(R.id.icon_autofill_status);
        statusTitle = findViewById(R.id.text_autofill_status_title);
        statusSubtitle = findViewById(R.id.text_autofill_status_subtitle);
        enableButton = findViewById(R.id.btn_enable_autofill);
        savedCountText = findViewById(R.id.text_saved_count);
        savedCountPill = findViewById(R.id.pill_saved_count);

        View.OnClickListener openVault = v -> startActivity(new Intent(this, PasswordActivity.class));
        findViewById(R.id.passwords).setOnClickListener(openVault);
        findViewById(R.id.tile_vault).setOnClickListener(openVault);
        findViewById(R.id.tile_autofill).setOnClickListener(v -> openAutofillPicker());
        findViewById(R.id.add_new_password_ll).setOnClickListener(v ->
                newPasswordLauncher.launch(new Intent(this, NewPasswordActivity.class)));

        enableButton.setOnClickListener(v -> openAutofillPicker());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUiState();
    }

    private void refreshUiState() {
        int count = databaseHelper.getCredentialCount();
        savedCountText.setText(count == 0
                ? "No saved logins yet"
                : (count == 1 ? "1 saved login" : count + " saved logins"));
        savedCountPill.setText(String.valueOf(count));
        tileVaultCount.setText(count == 1 ? "1 login" : count + " logins");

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
            statusTitle.setText("Miqu Pass Active");
            statusSubtitle.setText("Filling & saving logins across apps");
            enableButton.setVisibility(View.GONE);

            tileAutofillIcon.setImageResource(R.drawable.ic_shield_24);
            tileAutofillIcon.setBackgroundTintList(ColorStateList.valueOf(bg));
            tileAutofillIcon.setColorFilter(fg);
            tileAutofillState.setText("Active");
            tileAutofillState.setTextColor(fg);

            setPillStyle(overallStatusPill, "Active",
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
            statusSubtitle.setText("Enable Miqu Pass as your system provider");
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

    private void setPillStyle(TextView pill, String text, int bgColorRes, int fgColorRes) {
        pill.setText(text);
        pill.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes)));
        pill.setTextColor(ContextCompat.getColor(this, fgColorRes));
    }

    private void openAutofillPicker() {
        Intent intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);
        intent.setData(Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }
}
