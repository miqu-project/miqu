package com.miqu.android.search.textprocessors.define;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.miqu.android.search.assistant.AssistantTextRouter;

/**
 * Routes PROCESS_TEXT synonym lookups directly into the Assistant UI.
 */
public class SynonymProcess extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AssistantTextRouter.forwardToAssistant(this, "synonym of", getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        AssistantTextRouter.forwardToAssistant(this, "synonym of", intent);
    }
}
