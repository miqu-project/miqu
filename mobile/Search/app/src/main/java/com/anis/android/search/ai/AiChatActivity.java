package com.anis.android.search.ai;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;

import com.anis.android.search.R;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;

public class AiChatActivity extends AppCompatActivity {

    private TextInputEditText inputET;
    private MaterialTextView responseTV;

    // Text to be translated
    private CharSequence text;
    private LinearProgressIndicator progressIndicator;
    private String response;
    private ShapeableImageView settingsIcon;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_ai_chat);
        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        settingsIcon = findViewById(R.id.ai_chat_settings_icon);
        settingsIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAiSettingsActivity();
            }
        });
        inputET = findViewById(R.id.inputET);
        responseTV = findViewById(R.id.response_tv);
        responseTV.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                String myText = responseTV.getText().toString();
                copyToClipboard(myText);
                return true;
            }
        });

        progressIndicator = findViewById(R.id.progress_bar);
        inputET.setOnEditorActionListener((TextView v, int actionId, KeyEvent event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO) {
                progressIndicator.setVisibility(View.VISIBLE);
                if (inputET.getText()!= null){
                    performChat(inputET.getText().toString());
                    inputET.setText("");
                }

            }
            return true;
        });

        text = getIntent().getStringExtra("INPUT");
        if (text != null && !text.toString().isEmpty()) {
                inputET.setText(text.toString());
                progressIndicator.setVisibility(View.VISIBLE);
                performChat(text.toString());
        }

    }


    private void copyToClipboard(String message) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            ClipData clip = ClipData.newPlainText("Message", message);
            clipboard.setPrimaryClip(clip);
        }
    }






    private void performChat(String text) {
        AiApiClient client = new AiApiClient(this);
        client.askAI(text, new AiApiClient.AiChatCallback() {
            @Override
            public void onSuccess(String response) {
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    responseTV.setText(response);
                });


            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    progressIndicator.setVisibility(View.GONE);
                    responseTV.setText(error);
                });


            }
        });

    }


    private void openAiSettingsActivity() {
        Intent settingsIntent = new Intent(AiChatActivity.this, AiSettings.class);
        startActivity(settingsIntent);
    }
}
