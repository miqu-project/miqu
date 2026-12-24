package com.miqu.android.thalamus.textprocessors.define;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.miqu.android.thalamus.assistant.command.AssistantTextRouter;

/**
 * Routes incoming PROCESS_TEXT / VIEW definition intents directly into the Assistant UI.
 */
public class Define extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AssistantTextRouter.forwardToAssistant(this, "define", getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        AssistantTextRouter.forwardToAssistant(this, "define", intent);
    }
}
