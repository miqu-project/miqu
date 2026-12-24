package com.miqu.android.thalamus.textprocessors.aiprocess;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.miqu.android.thalamus.assistant.command.AssistantTextRouter;

public class AiProcess extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        String text = AssistantTextRouter.extractText(intent);
        if (text.isEmpty()) {
            setResult(Activity.RESULT_CANCELED);
            finish();
            return;
        }

        AssistantTextRouter.forwardToAssistant(this, "", intent);
    }
}