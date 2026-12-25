package com.miqu.android.thalamus.assistant.service;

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

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Queue;

/**
 * Manages Text-to-Speech output for Thalamus responses, including configurable chunking
 * and hands-free continuation prompts via {@link VoiceInputService}.
 */
public final class AssistantTtsController {

    private static final String TAG = "AssistantTtsController";

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable private TextToSpeech textToSpeech;
    private boolean speakingRemainingText = false;
    private boolean streamMode = false;
    private boolean streamReady = false;
    private boolean streamFinished = false;
    private int pendingStreamUtterances = 0;
    private int streamUtteranceCounter = 0;
    private final Queue<String> pendingStreamSentences = new ArrayDeque<>();

    public AssistantTtsController(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
    }

    public void resetContinuationFlag() {
        speakingRemainingText = false;
    }

    public void speakRemainingTextIfConfirmed(@NonNull String userReply, @NonNull String questionToUser) {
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

    public void speak(@Nullable String text) {
        if (text == null || text.trim().isEmpty()) {
            return;
        }
        final int cutoff = resolveCutoffChars();
        mainHandler.post(() -> {
            try {
                shutdown();
                textToSpeech = new TextToSpeech(appContext, status -> {
                    if (status != TextToSpeech.SUCCESS || textToSpeech == null) {
                        Log.e(TAG, "TTS initialization failed");
                        return;
                    }
                    int langStatus = textToSpeech.setLanguage(Locale.getDefault());
                    if (langStatus == TextToSpeech.LANG_MISSING_DATA
                            || langStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                        return;
                    }
                    if (speakingRemainingText) {
                        speakingRemainingText = false;
                        textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "whole_text");
                    } else if (cutoff > 0 && text.length() > cutoff) {
                        saveRemaining(text.substring(cutoff));
                        textToSpeech.speak(text.substring(0, cutoff), TextToSpeech.QUEUE_FLUSH, null, "part1");
                    } else {
                        textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "whole_text");
                    }
                });
                textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        handleUtteranceDone(utteranceId);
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

    public void startStream() {
        mainHandler.post(() -> {
            try {
                shutdown();
                streamMode = true;
                streamReady = false;
                streamFinished = false;
                pendingStreamUtterances = 0;
                pendingStreamSentences.clear();
                textToSpeech = new TextToSpeech(appContext, status -> mainHandler.post(() -> {
                    if (!streamMode || textToSpeech == null) {
                        return;
                    }
                    if (status != TextToSpeech.SUCCESS) {
                        Log.e(TAG, "Stream TTS initialization failed");
                        shutdown();
                        return;
                    }
                    int langStatus = textToSpeech.setLanguage(Locale.getDefault());
                    if (langStatus == TextToSpeech.LANG_MISSING_DATA
                            || langStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                        shutdown();
                        return;
                    }
                    streamReady = true;
                    while (!pendingStreamSentences.isEmpty()) {
                        String sentence = pendingStreamSentences.poll();
                        if (sentence != null) {
                            queueStreamSentenceNow(sentence);
                        }
                    }
                    if (streamFinished && pendingStreamUtterances == 0) {
                        shutdown();
                    }
                }));
                textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override
                    public void onStart(String utteranceId) {
                    }

                    @Override
                    public void onDone(String utteranceId) {
                        handleUtteranceDone(utteranceId);
                    }

                    @Override
                    public void onError(String utteranceId) {
                        Log.e(TAG, "TTS error on utterance: " + utteranceId);
                        handleUtteranceDone(utteranceId);
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "Error initializing stream TTS", e);
                shutdown();
            }
        });
    }

    public void enqueueStreamSentence(@Nullable String sentence) {
        if (sentence == null) {
            return;
        }
        String trimmed = sentence.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        mainHandler.post(() -> {
            if (!streamMode) {
                return;
            }
            if (streamReady && textToSpeech != null) {
                queueStreamSentenceNow(trimmed);
            } else {
                pendingStreamSentences.add(trimmed);
            }
        });
    }

    public void finishStream() {
        mainHandler.post(() -> {
            if (!streamMode) {
                return;
            }
            streamFinished = true;
            if (streamReady && pendingStreamSentences.isEmpty() && pendingStreamUtterances == 0) {
                shutdown();
            }
        });
    }

    private void queueStreamSentenceNow(@NonNull String sentence) {
        if (textToSpeech == null) {
            return;
        }
        String utteranceId = "stream_" + (++streamUtteranceCounter);
        pendingStreamUtterances++;
        textToSpeech.speak(sentence, TextToSpeech.QUEUE_ADD, null, utteranceId);
    }

    public void stop() {
        if (textToSpeech != null) {
            try {
                textToSpeech.stop();
            } catch (Exception ignored) {
            }
        }
    }

    public void shutdown() {
        streamMode = false;
        streamReady = false;
        streamFinished = false;
        pendingStreamUtterances = 0;
        pendingStreamSentences.clear();
        if (textToSpeech != null) {
            try {
                textToSpeech.stop();
                textToSpeech.shutdown();
            } catch (Exception ignored) {
            }
            textToSpeech = null;
        }
    }

    private void handleUtteranceDone(String utteranceId) {
        if (utteranceId != null && utteranceId.startsWith("stream_")) {
            mainHandler.post(() -> {
                if (!streamMode) {
                    return;
                }
                if (pendingStreamUtterances > 0) {
                    pendingStreamUtterances--;
                }
                if (streamFinished && pendingStreamSentences.isEmpty() && pendingStreamUtterances == 0) {
                    shutdown();
                }
            });
            return;
        }
        if ("part1".equals(utteranceId)) {
            if (textToSpeech != null) {
                textToSpeech.speak(
                        "Do you want to continue?",
                        TextToSpeech.QUEUE_FLUSH,
                        null,
                        "user_question");
            }
        } else if ("whole_text".equals(utteranceId)) {
            shutdown();
        } else if ("user_question".equals(utteranceId)) {
            shutdown();
            try {
                Intent getVoiceIntent = new Intent(appContext, VoiceInputService.class);
                getVoiceIntent.putExtra("INTERACTION_MODE", true);
                getVoiceIntent.putExtra(
                        ThalamusContract.EXTRA_QUESTION_TO_USER,
                        ThalamusContract.QUESTION_CONTINUE_SPEAKING);
                appContext.startService(getVoiceIntent);
            } catch (IllegalStateException e) {
                Log.e(TAG, "Unable to start VoiceInputService for continuation", e);
            }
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
