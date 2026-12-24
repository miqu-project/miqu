package com.miqu.android.thalamus.assistant;

import android.content.Intent;
import android.speech.RecognitionService;
import android.util.Log;

public class AssistRecognitionService extends RecognitionService {
//This is dummy just to get the assist structure
    @Override
    protected void onStartListening(Intent recognizerIntent, Callback listener) {
        Log.d("recog","started");
    }

    @Override
    protected void onCancel(Callback listener) {
    }

    @Override
    protected void onStopListening(Callback listener) {
    }
}
