package com.anis.android.search.textprocessors.aiprocess;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.anis.android.search.R;
import com.anis.android.search.ai.AiApiClient;

public class AiProcess extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_process_ai);
        String text = getIntent().getStringExtra(Intent.EXTRA_PROCESS_TEXT);
        if (text != null && !text.isEmpty()) {
            process(text);
        }
    }

    private void process(String text) {
        AiApiClient client= new AiApiClient(this);
        client.askAI(text, new AiApiClient.AiChatCallback() {
            @Override
            public void onSuccess(String response) {
                Intent resultIntent = new Intent();
                resultIntent.putExtra(Intent.EXTRA_PROCESS_TEXT, response);
                setResult(Activity.RESULT_OK, resultIntent);
                finish();
            }

            @Override
            public void onError(String error) {
                Intent resultIntent = new Intent();
                resultIntent.putExtra(Intent.EXTRA_PROCESS_TEXT, error);
                setResult(Activity.RESULT_OK, resultIntent);
                finish();
            }
        });
    }
}