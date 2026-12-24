package com.miqu.android.thalamus.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.thalamus.ThalamusContract;

import java.util.Locale;

/**
 * Manages Text-to-Speech output for Thalamus responses, including configurable chunking
 * and hands-free continuation prompts via {@link GetVoice}.
 */
final class AssistantTtsController {

    private static final String TAG = "AssistantTtsController";

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable
    private TextToSpeech textToSpeech;
    private boolean speakingRemainingText = false;

    AssistantTtsController(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    void resetContinuationFlag() {
        speakingRemainingText = false;
    }

    void speakRemainingTextIfConfirmed(@NonNull String userReply, @NonNull String questionToUser) {
        if (!ThalamusContract.QUESTION_CONTINUE_SPEAKING.equals(questionToUser)) {
            return;
        }
        String normalized = userReply.toLowerCase(Locale.ROOT).trim();
        if (normalized.equals("yes") || normalized.equals("yes please") || normalized.equals("ok")) {
            SharedPreferences prefs = appContext.getSharedPreferences(
                    ThalamusContract.PREFS_ASSISTANT_SAVED, Context.MODE_PRIVATE);
            String remaining = prefs.getString(ThalamusContract.KEY_REMAINING_TEXT_TO_SPEAK, "No remaining");
            speakingRemainingText = true;
            speak(remaining);
        }
    }

    void speak(@Nullable String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        final int cutoff = resolveCutoffChars();
        mainHandler.post(() -> {
            try {
                shutdownInternal();
                textToSpeech = new TextToSpeech(appContext, status -> {
                    if (status == TextToSpeech.SUCCESS && textToSpeech != null) {
                        int langStatus = textToSpeech.setLanguage(Locale.getDefault());
                        if (langStatus != TextToSpeech.LANG_MISSING_DATA
                                && langStatus != TextToSpeech.LANG_NOT_SUPPORTED) {
                            if (speakingRemainingText) {
                                speakingRemainingText = false;
                                textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "whole_text");
                            } else if (cutoff > 0 && text.length() > cutoff) {
                                String part1 = text.substring(0, cutoff);
                                String part2 = text.substring(cutoff);
                                saveRemaining(part2);
                                textToSpeech.speak(part1, TextToSpeech.QUEUE_FLUSH, null, "part1");
                            } else {
                                textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "whole_text");
                            }
                        }
                    } else {
                        Log.e(TAG, "TTS initialization failed");
                    }
                });
                textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        if ("part1".equals(utteranceId)) {
                            if (textToSpeech != null) {
                                textToSpeech.speak(
                                        "Do you want to continue?",
                                        TextToSpeech.QUEUE_FLUSH,
                                        null,
                                        "user_question");
                            }
                        } else if ("whole_text".equals(utteranceId)) {
                            shutdownInternal();
                        } else if ("user_question".equals(utteranceId)) {
                            shutdownInternal();
                            try {
                                Intent getVoiceIntent = new Intent(appContext, GetVoice.class);
                                getVoiceIntent.putExtra("INTERACTION_MODE", true);
                                getVoiceIntent.putExtra(
                                        ThalamusContract.EXTRA_QUESTION_TO_USER,
                                        ThalamusContract.QUESTION_CONTINUE_SPEAKING);
                                appContext.startService(getVoiceIntent);
                            } catch (IllegalStateException e) {
                                Log.e(TAG, "Unable to start GetVoice for continuation", e);
                            }
                        }
                    }

                    @Override
                    public void onError(String utteranceId) {
                        Log.e(TAG, "TTS error on utterance: " + utteranceId);
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "Error initializing TTS", e);
            }
        });
    }

    void stop() {
        if (textToSpeech != null) {
            try {
                textToSpeech.stop();
            } catch (Exception ignored) {
            }
        }
    }

    void shutdown() {
        shutdownInternal();
    }

    private void shutdownInternal() {
        if (textToSpeech != null) {
            try {
                textToSpeech.stop();
                textToSpeech.shutdown();
            } catch (Exception ignored) {
            }
            textToSpeech = null;
        }
    }

    private int resolveCutoffChars() {
        SharedPreferences prefs = appContext.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        return prefs.getInt(
                ThalamusContract.KEY_TTS_CUTOFF_CHARS,
                ThalamusContract.DEFAULT_TTS_CUTOFF_CHARS);
    }

    private void saveRemaining(@NonNull String value) {
        SharedPreferences prefs = appContext.getSharedPreferences(
                ThalamusContract.PREFS_ASSISTANT_SAVED, Context.MODE_PRIVATE);
        prefs.edit().putString(ThalamusContract.KEY_REMAINING_TEXT_TO_SPEAK, value).apply();
    }
}
