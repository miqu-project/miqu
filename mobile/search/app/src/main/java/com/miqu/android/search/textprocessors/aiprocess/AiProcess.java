package com.miqu.android.search.textprocessors.aiprocess;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.miqu.android.search.R;
import com.miqu.android.search.ai.AiApiClient;
import com.miqu.android.search.ai.AiChatActivity;

public class AiProcess extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_process_ai);

        Intent intent = getIntent();
        CharSequence rawText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        if (rawText == null || rawText.length() == 0) {
            rawText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        }
        String text = rawText != null ? rawText.toString().trim() : "";
        if (text.isEmpty()) {
            setResult(Activity.RESULT_CANCELED);
            finish();
            return;
        }

        boolean isProcessText = Intent.ACTION_PROCESS_TEXT.equals(intent.getAction());
        boolean isReadOnly = intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false);
        if (!isProcessText || isReadOnly) {
            Intent chatIntent = new Intent(this, AiChatActivity.class);
            chatIntent.putExtra("INPUT", text);
            startActivity(chatIntent);
            setResult(Activity.RESULT_CANCELED);
            finish();
            return;
        }

        process(text);
    }

    private void process(String text) {
        AiApiClient client = new AiApiClient(this);
        client.askAI(text, new AiApiClient.AiChatCallback() {
            @Override
            public void onSuccess(String response) {
                runOnUiThread(() -> {
                    Intent resultIntent = new Intent();
                    resultIntent.putExtra(Intent.EXTRA_PROCESS_TEXT, response);
                    setResult(Activity.RESULT_OK, resultIntent);
                    finish();
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    Toast.makeText(AiProcess.this, error, Toast.LENGTH_SHORT).show();
                    setResult(Activity.RESULT_CANCELED);
                    finish();
                });
            }
        });
    }
}