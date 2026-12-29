package com.miqu.android.miqupass;

import android.content.Intent;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.miqupass.R;

import java.security.SecureRandom;

public class NewPasswordActivity extends AppCompatActivity {
    private static final String PASS_CHARS =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*-_";
    private static final int GENERATED_LENGTH = 20;

    private TextInputEditText editName, editUrl, editUsername, editPassword;
    private TextInputLayout layoutUrl, layoutUsername;
    private long editId = -1L;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_new_password);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        MaterialButtonToggleGroup typeToggle = findViewById(R.id.toggle_target_type);
        editName = findViewById(R.id.edit_name);
        editUrl = findViewById(R.id.edit_url);
        editUsername = findViewById(R.id.edit_username);
        editPassword = findViewById(R.id.edit_password);
        layoutUrl = findViewById(R.id.layout_url);
        layoutUsername = findViewById(R.id.layout_username);
        MaterialButton buttonSave = findViewById(R.id.button_save);
        MaterialButton buttonGenerate = findViewById(R.id.btn_generate_password);

        typeToggle.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.btn_type_web) {
                layoutUrl.setHint("Website domain (e.g. github.com)");
                layoutUrl.setStartIconDrawable(R.drawable.ic_globe_24);
            } else {
                layoutUrl.setHint("App package (e.g. com.example.app)");
                layoutUrl.setStartIconDrawable(R.drawable.ic_apps_24);
            }
        });

        Intent incoming = getIntent();
        if (incoming != null && incoming.hasExtra("edit_id")) {
            editId = incoming.getLongExtra("edit_id", -1L);
            if (editId >= 0) {
                toolbar.setTitle(R.string.editor_title_edit);
                buttonSave.setText("Save Changes");
                String name = incoming.getStringExtra("name");
                String url = incoming.getStringExtra("url");
                String username = incoming.getStringExtra("username");
                String password = incoming.getStringExtra("password");
                editName.setText(name == null ? "" : name);
                editUrl.setText(url == null ? "" : url);
                editUsername.setText(username == null ? "" : username);
                editPassword.setText(password == null ? "" : password);

                boolean looksApp = PasswordActivity.looksLikePackageName(url)
                        && url != null && !url.endsWith(".com") && !url.endsWith(".org")
                        && !url.endsWith(".net") && !url.endsWith(".io") && !url.endsWith(".in");
                typeToggle.check(looksApp ? R.id.btn_type_app : R.id.btn_type_web);
            }
        }

        buttonGenerate.setOnClickListener(v -> {
            String generated = generatePassword();
            editPassword.setText(generated);
            Toast.makeText(this, "Strong password generated", Toast.LENGTH_SHORT).show();
        });

        buttonSave.setOnClickListener(v -> {
            layoutUrl.setError(null);
            layoutUsername.setError(null);

            String name = editName.getText() != null ? editName.getText().toString().trim() : "";
            String url = editUrl.getText() != null ? editUrl.getText().toString().trim() : "";
            String username = editUsername.getText() != null ? editUsername.getText().toString().trim() : "";
            String password = editPassword.getText() != null ? editPassword.getText().toString() : "";

            if (url.isEmpty()) {
                layoutUrl.setError("Enter a package name or domain");
                return;
            }
            if (username.isEmpty() && password.isEmpty()) {
                layoutUsername.setError("Enter an email/username or password");
                return;
            }

            Intent resultIntent = new Intent();
            if (editId >= 0) {
                resultIntent.putExtra("edit_id", editId);
            }
            resultIntent.putExtra("name", name);
            resultIntent.putExtra("url", url);
            resultIntent.putExtra("username", username);
            resultIntent.putExtra("password", password);
            setResult(RESULT_OK, resultIntent);
            finish();
        });
    }

    private static String generatePassword() {
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder(GENERATED_LENGTH);
        for (int i = 0; i < GENERATED_LENGTH; i++) {
            sb.append(PASS_CHARS.charAt(random.nextInt(PASS_CHARS.length())));
        }
        return sb.toString();
    }
}
