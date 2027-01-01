package com.miqu.android.miqupass;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.WindowManager;
import android.view.autofill.AutofillManager;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.color.MaterialColors;

public class MainActivity extends AppCompatActivity {
    private DatabaseHelper databaseHelper;

    private ImageButton autofillStatusButton;
    private TextView savedCountText;
    private TextView savedCountPill;
    private boolean autofillActive = false;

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

        autofillStatusButton = findViewById(R.id.btn_autofill_status);
        savedCountText = findViewById(R.id.text_saved_count);
        savedCountPill = findViewById(R.id.pill_saved_count);

        autofillStatusButton.setOnClickListener(v -> {
            if (autofillActive) {
                Toast.makeText(this, "Autofill enabled", Toast.LENGTH_SHORT).show();
            } else {
                openAutofillPicker();
            }
        });

        findViewById(R.id.passwords).setOnClickListener(v ->
                startActivity(new Intent(this, PasswordActivity.class)));
        findViewById(R.id.add_new_password_ll).setOnClickListener(v ->
                newPasswordLauncher.launch(new Intent(this, NewPasswordActivity.class)));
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

        AutofillManager afm = getSystemService(AutofillManager.class);
        autofillActive = afm != null && afm.hasEnabledAutofillServices();
        if (autofillActive) {
            int tint = MaterialColors.getColor(autofillStatusButton, androidx.appcompat.R.attr.colorPrimary);
            autofillStatusButton.setImageResource(R.drawable.ic_shield_24);
            autofillStatusButton.setImageTintList(ColorStateList.valueOf(tint));
            autofillStatusButton.setContentDescription("Autofill enabled");
        } else {
            int tint = MaterialColors.getColor(autofillStatusButton, androidx.appcompat.R.attr.colorError);
            autofillStatusButton.setImageResource(R.drawable.ic_shield_alert_24);
            autofillStatusButton.setImageTintList(ColorStateList.valueOf(tint));
            autofillStatusButton.setContentDescription("Autofill disabled — tap to enable");
        }
    }

    private void openAutofillPicker() {
        Intent intent = new Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE);
        intent.setData(Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }
}
