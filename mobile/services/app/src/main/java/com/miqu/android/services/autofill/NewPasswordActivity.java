package com.miqu.android.services.autofill;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.services.R;

public class NewPasswordActivity extends AppCompatActivity {
    private TextInputEditText editName, editUrl, editUsername, editPassword;
    private TextInputLayout layoutUrl, layoutUsername;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_new_password);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        editName = findViewById(R.id.edit_name);
        editUrl = findViewById(R.id.edit_url);
        editUsername = findViewById(R.id.edit_username);
        editPassword = findViewById(R.id.edit_password);
        layoutUrl = findViewById(R.id.layout_url);
        layoutUsername = findViewById(R.id.layout_username);
        Button buttonSave = findViewById(R.id.button_save);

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
            resultIntent.putExtra("name", name);
            resultIntent.putExtra("url", url);
            resultIntent.putExtra("username", username);
            resultIntent.putExtra("password", password);
            setResult(RESULT_OK, resultIntent);
            finish();
        });
    }
}
