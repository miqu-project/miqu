package com.miqu.android.services.autofill;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.autofill.AutofillManager;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.services.R;

public class MyAutofillSettingsActivity extends AppCompatActivity {
    private DatabaseHelper databaseHelper;
    private MaterialCardView statusCard;
    private ImageView statusIcon;
    private TextView statusTitle;
    private TextView statusSubtitle;
    private MaterialButton enableButton;
    private TextView savedCountText;

    private final ActivityResultLauncher<Intent> newPasswordLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    String name = data.getStringExtra("name");
                    String url = data.getStringExtra("url");
                    String username = data.getStringExtra("username");
                    String password = data.getStringExtra("password");
                    databaseHelper.addNewPassword(name, url, username, password);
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

        statusCard = findViewById(R.id.card_autofill_status);
        statusIcon = findViewById(R.id.icon_autofill_status);
        statusTitle = findViewById(R.id.text_autofill_status_title);
        statusSubtitle = findViewById(R.id.text_autofill_status_subtitle);
        enableButton = findViewById(R.id.btn_enable_autofill);
        savedCountText = findViewById(R.id.text_saved_count);

        View passwordsCard = findViewById(R.id.passwords);
        View addNewCard = findViewById(R.id.add_new_password_ll);
        View voiceModelsCard = findViewById(R.id.card_voice_models);

        passwordsCard.setOnClickListener(v ->
                startActivity(new Intent(this, PasswordActivity.class)));

        addNewCard.setOnClickListener(v ->
                newPasswordLauncher.launch(new Intent(this, NewPasswordActivity.class)));

        voiceModelsCard.setOnClickListener(v ->
                startActivity(new Intent(this, com.miqu.android.services.voice.ModelManagerActivity.class)));

        enableButton.setOnClickListener(v -> openAutofillPicker());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUiState();
    }

    private void refreshUiState() {
        int count = databaseHelper.getCredentialCount();
        savedCountText.setText(count == 1 ? "1 saved entry" : count + " saved entries");

        AutofillManager afm = getSystemService(AutofillManager.class);
        boolean active = afm != null && afm.hasEnabledAutofillServices();
        if (active) {
            int bg = MaterialColors.getColor(statusCard, com.google.android.material.R.attr.colorPrimaryContainer);
            int fg = MaterialColors.getColor(statusCard, com.google.android.material.R.attr.colorOnPrimaryContainer);
            statusCard.setCardBackgroundColor(bg);
            statusIcon.setColorFilter(fg);
            statusTitle.setTextColor(fg);
            statusSubtitle.setTextColor(fg);
            statusTitle.setText("Miqu Autofill Active");
            statusSubtitle.setText("Ready to fill & save logins across apps");
            enableButton.setVisibility(View.GONE);
        } else {
            int bg = MaterialColors.getColor(statusCard, com.google.android.material.R.attr.colorErrorContainer);
            int fg = MaterialColors.getColor(statusCard, com.google.android.material.R.attr.colorOnErrorContainer);
            statusCard.setCardBackgroundColor(bg);
            statusIcon.setColorFilter(fg);
            statusTitle.setTextColor(fg);
            statusSubtitle.setTextColor(fg);
            statusTitle.setText("Autofill Disabled");
            statusSubtitle.setText("Enable Miqu Autofill as your system provider");
            enableButton.setVisibility(View.VISIBLE);
        }
    }

    private void openAutofillPicker() {
        Intent intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);
        intent.setData(Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }
}
