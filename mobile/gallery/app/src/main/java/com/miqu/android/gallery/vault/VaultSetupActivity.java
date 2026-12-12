package com.miqu.android.gallery.vault;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.miqu.android.gallery.R;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;

public class VaultSetupActivity extends AppCompatActivity {
    private MaterialToolbar toolbar;

    private SwitchMaterial switchSystemAuth;
    private TextView tvDeviceStatus;
    private SharedPreferences sharedPreferences;
    private boolean suppressSwitchListener = false;

    private static final String PREFS_NAME = "vault_prefs";
    private static final String KEY_VAULT_PIN = "vault_pin";
    private static final String KEY_PIN_SETUP = "pin_setup";
    private static final String KEY_USE_SYSTEM_AUTH = "use_system_biometric_authentication";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_vault_setup);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if(getSupportActionBar()!=null){
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeButtonEnabled(true);
        }
        switchSystemAuth = findViewById(R.id.switch_system_auth);
        tvDeviceStatus = findViewById(R.id.tv_device_status);

        sharedPreferences = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

        checkDeviceAuthenticationStatus();
        loadSavedPreference();

        switchSystemAuth.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (suppressSwitchListener) {
                return;
            }
            if (!isChecked && isSystemAuthEnabled()) {
                // Require authentication before disabling biometrics so an attacker cannot
                // turn off biometrics and then set a new PIN without authenticating.
                authenticateWithBiometrics(
                        "Disable Biometric Authentication",
                        "Authenticate to disable vault biometrics",
                        () -> {
                            sharedPreferences.edit()
                                    .putBoolean(KEY_USE_SYSTEM_AUTH, false)
                                    .apply();
                            showStatus("Biometric authentication disabled", false);
                        },
                        () -> {
                            suppressSwitchListener = true;
                            switchSystemAuth.setChecked(true);
                            suppressSwitchListener = false;
                        }
                );
                return;
            }

            sharedPreferences.edit()
                    .putBoolean(KEY_USE_SYSTEM_AUTH, isChecked)
                    .apply();

            if (isChecked) {
                showStatus("Biometric authentication enabled", true);
            } else {
                showStatus("Biometric authentication disabled", false);
            }
        });

        LinearLayout setNewPin = findViewById(R.id.new_pin_setup_option);
        LinearLayout changePin = findViewById(R.id.change_pin_setup_option);
        LinearLayout forgotPin = findViewById(R.id.forgot_pin_option);
        LinearLayout clearVault = findViewById(R.id.clear_vault_option);
        setNewPin.setOnClickListener(v -> {
            if (isPinSet()) {
                showToast("PIN already exists. Use Change PIN.");
                return;
            }
            if (isSystemAuthEnabled()) {
                authenticateWithBiometrics(
                        "Set Vault PIN",
                        "Authenticate to set a new vault PIN",
                        () -> showSetNewPinDialog(false),
                        null
                );
                return;
            }
            showSetNewPinDialog(false);
        });

        changePin.setOnClickListener(v -> {
            if (!isPinSet()) {
                showToast("No PIN set. Create a PIN first.");
                return;
            }
            showChangePinDialog();
        });

        forgotPin.setOnClickListener(v -> {
            if (!isPinSet()) {
                showToast("No PIN exists to reset.");
                return;
            }
            startBiometricForReset();
        });
        clearVault.setOnClickListener(v -> showClearVaultDialog());
    }

    private boolean isPinSet() {
        return sharedPreferences.getBoolean(KEY_PIN_SETUP, false);
    }

    private boolean isSystemAuthEnabled() {
        return sharedPreferences.getBoolean(KEY_USE_SYSTEM_AUTH, false);
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void startBiometricForReset() {
        authenticateWithBiometrics(
                "Reset Vault PIN",
                "Authenticate to reset your PIN",
                () -> showSetNewPinDialog(true),
                null
        );
    }

    private void authenticateWithBiometrics(
            String title,
            String subtitle,
            Runnable onSuccess,
            Runnable onCancelOrError) {
        BiometricPrompt biometricPrompt =
                new BiometricPrompt(
                        this,
                        ContextCompat.getMainExecutor(this),
                        new BiometricPrompt.AuthenticationCallback() {
                            @Override
                            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                                runOnUiThread(onSuccess);
                            }

                            @Override
                            public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                                if (onCancelOrError != null) {
                                    runOnUiThread(onCancelOrError);
                                }
                            }
                        });

        BiometricPrompt.PromptInfo promptInfo =
                new BiometricPrompt.PromptInfo.Builder()
                        .setTitle(title)
                        .setSubtitle(subtitle)
                        .setAllowedAuthenticators(
                                BiometricManager.Authenticators.BIOMETRIC_WEAK |
                                        BiometricManager.Authenticators.DEVICE_CREDENTIAL
                        )
                        .build();

        biometricPrompt.authenticate(promptInfo);
    }

    private void showSetNewPinDialog(boolean resetMode) {

        if (isPinSet() && !resetMode) {
            showToast("PIN already exists. Use Change PIN.");
            return;
        }

        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.dialog_set_pin, null);

        dialog.setContentView(view);

        EditText pin = view.findViewById(R.id.text1);
        pin.requestFocus();
        EditText confirm = view.findViewById(R.id.text2);
        TextView   titleView = view.findViewById(R.id.titleTextView);
        View save = view.findViewById(R.id.btn_save);

        pin.setHint("Enter new PIN");
        confirm.setHint("Confirm PIN");
        titleView.setText("Set New PIN");
        save.setOnClickListener(v -> {

            String p1 = pin.getText().toString().trim();
            String p2 = confirm.getText().toString().trim();

            if (p1.length() < 4) {
                pin.setError("PIN must be at least 4 digits");
                return;
            }

            if (!p1.equals(p2)) {
                confirm.setError("PIN does not match");
                return;
            }

            sharedPreferences.edit()
                    .putString(KEY_VAULT_PIN, p1)
                    .putBoolean(KEY_PIN_SETUP, true)
                    .apply();

            showToast("Vault PIN saved");
            dialog.dismiss();
        });

        dialog.show();
    }

    private void showChangePinDialog() {

        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.dialog_set_pin, null);
        dialog.setContentView(view);

        EditText currentPin = view.findViewById(R.id.text1);
        currentPin.requestFocus();
        EditText newPin = view.findViewById(R.id.text2);
        TextView   titleView = view.findViewById(R.id.titleTextView);
        View save = view.findViewById(R.id.btn_save);

        currentPin.setHint("Current PIN");
        newPin.setHint("New PIN");
        titleView.setText("Change PIN");

        String savedPin = sharedPreferences.getString(KEY_VAULT_PIN, "");

        save.setOnClickListener(v -> {

            String enteredCurrent = currentPin.getText().toString().trim();
            String enteredNew = newPin.getText().toString().trim();

            if (!enteredCurrent.equals(savedPin)) {
                currentPin.setError("Incorrect PIN");
                return;
            }

            if (enteredNew.length() < 4) {
                newPin.setError("PIN must be at least 4 digits");
                return;
            }

            sharedPreferences.edit()
                    .putString(KEY_VAULT_PIN, enteredNew)
                    .apply();

            showToast("PIN changed successfully");
            dialog.dismiss();
        });

        dialog.show();
    }

    private void checkDeviceAuthenticationStatus() {

        BiometricManager biometricManager = BiometricManager.from(this);

        int result = biometricManager.canAuthenticate(
                BiometricManager.Authenticators.DEVICE_CREDENTIAL |
                        BiometricManager.Authenticators.BIOMETRIC_WEAK
        );

        StringBuilder status = new StringBuilder("Device authentication: ");

        switch (result) {

            case BiometricManager.BIOMETRIC_SUCCESS:
                status.append("Available");
                tvDeviceStatus.setTextColor(
                        ContextCompat.getColor(this, android.R.color.holo_green_dark));
                break;

            case BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED:
                status.append("Not configured");
                tvDeviceStatus.setTextColor(
                        ContextCompat.getColor(this, android.R.color.holo_orange_dark));
                break;

            default:
                status.append("Unavailable");
                tvDeviceStatus.setTextColor(
                        ContextCompat.getColor(this, android.R.color.holo_red_dark));
                switchSystemAuth.setEnabled(false);
                break;
        }

        tvDeviceStatus.setText(status.toString());
    }

    private void loadSavedPreference() {

        boolean useSystemAuth =
                sharedPreferences.getBoolean(KEY_USE_SYSTEM_AUTH, false);

        switchSystemAuth.setChecked(useSystemAuth);

        if (useSystemAuth) {
            showStatus("Biometric authentication enabled", true);
        }
    }

    private void showStatus(String message, boolean enabled) {

        if (enabled) {

            tvDeviceStatus.setText("✓ " + message);

            tvDeviceStatus.setTextColor(
                    ContextCompat.getColor(this, android.R.color.holo_green_dark));

        } else {

            tvDeviceStatus.setText("○ " + message);

            tvDeviceStatus.setTextColor(
                    ContextCompat.getColor(this, android.R.color.darker_gray));
        }
    }
    private void showClearVaultDialog() {

        new MaterialAlertDialogBuilder(this)
                .setTitle("Clear Vault")
                .setMessage("This will remove your PIN and delete all vault data. Continue?")
                .setPositiveButton("Clear", (dialog, which) -> {

                    sharedPreferences.edit()
                            .remove(KEY_VAULT_PIN)
                            .putBoolean(KEY_PIN_SETUP, false)
                            .apply();

                    showToast("Vault data cleared");

                })
                .setNegativeButton("Cancel", null)
                .show();
    }
    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        }
        if(item.getItemId() == R.id.action_info){
            showInfoDialog();
        }
        return super.onOptionsItemSelected(item);
    }

    private void showInfoDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Vault Information")
                .setMessage(R.string.vault_info_message)
                .setPositiveButton("OK", null)
                .show();

    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_vault_setup_activity, menu);
        return  true;
    }
}