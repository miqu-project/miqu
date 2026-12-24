package com.miqu.android.thalamus.textprocessors.translate;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.miqu.android.thalamus.assistant.command.AssistantTextRouter;

/**
 * Routes incoming PROCESS_TEXT / TRANSLATE / VIEW translation intents directly into the Assistant UI.
 */
public class Translate extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AssistantTextRouter.forwardToAssistant(this, "translate", getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        AssistantTextRouter.forwardToAssistant(this, "translate", intent);
    }
}
