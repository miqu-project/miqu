package com.miqu.android.thalamus.assistant.service;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.services.client.MiquServicesClient;
import com.miqu.android.thalamus.ThalamusContract;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Queue;

/**
 * Manages Text-to-Speech output for Thalamus responses via Miqu Services,
 * preserving configurable chunking, sentence streaming, and hands-free continuation prompts.
 */
public final class AssistantTtsController {

    private static final String TAG = "AssistantTtsController";

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable private MiquServicesClient.VoiceConnection voiceConn;
    private boolean speakingRemainingText = false;
    private boolean streamMode = false;
    private boolean streamReady = false;
    private boolean streamFinished = false;
    private int pendingStreamUtterances = 0;
    private int streamUtteranceCounter = 0;
    private final Queue<String> pendingStreamSentences = new ArrayDeque<>();
    @Nullable private String pendingSpeakText;
    private int pendingCutoff = 0;
    @Nullable private Runnable onSpeakFinishedCallback;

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
        speak(text, null);
    }

    public void speak(@Nullable String text, @Nullable Runnable onFinished) {
        if (text == null || text.trim().isEmpty()) {
            if (onFinished != null) mainHandler.post(onFinished);
            return;
        }
        final int cutoff = resolveCutoffChars();
        mainHandler.post(() -> {
            if (!MiquServicesClient.isInstalled(appContext)) {
                MiquServicesClient.toastInstallRequired(appContext);
                if (onFinished != null) onFinished.run();
                return;
            }
            shutdown();
            pendingSpeakText = text;
            pendingCutoff = cutoff;
            onSpeakFinishedCallback = onFinished;
            ensureConnectionAndBind();
        });
    }

    public void startStream() {
        mainHandler.post(() -> {
            if (!MiquServicesClient.isInstalled(appContext)) {
                MiquServicesClient.toastInstallRequired(appContext);
                return;
            }
            shutdown();
            streamMode = true;
            streamReady = false;
            streamFinished = false;
            pendingStreamUtterances = 0;
            pendingStreamSentences.clear();
            ensureConnectionAndBind();
        });
    }

    public void enqueueStreamSentence(@Nullable String sentence) {
        if (sentence == null) return;
        String trimmed = sentence.trim();
        if (trimmed.isEmpty()) return;
        mainHandler.post(() -> {
            if (!streamMode) return;
            if (streamReady && voiceConn != null && voiceConn.isConnected()) {
                queueStreamSentenceNow(trimmed);
            } else {
                pendingStreamSentences.add(trimmed);
            }
        });
    }

    public void finishStream() {
        mainHandler.post(() -> {
            if (!streamMode) return;
            streamFinished = true;
            if (streamReady && pendingStreamSentences.isEmpty() && pendingStreamUtterances == 0) {
                shutdown();
            }
        });
    }

    public void stop() {
        onSpeakFinishedCallback = null;
        if (voiceConn != null) {
            voiceConn.stopSpeaking();
        }
        broadcastTtsState(false);
    }

    public void shutdown() {
        streamMode = false;
        streamReady = false;
        streamFinished = false;
        pendingStreamUtterances = 0;
        pendingStreamSentences.clear();
        pendingSpeakText = null;
        onSpeakFinishedCallback = null;
        if (voiceConn != null) {
            voiceConn.stopSpeaking();
            voiceConn.close();
            voiceConn = null;
        }
        broadcastTtsState(false);
    }

    private void broadcastTtsState(boolean speaking) {
        Intent i = new Intent(ThalamusContract.ACTION_RESPONSE_TO_ASSIST);
        i.putExtra(ThalamusContract.EXTRA_COMMAND,
                speaking ? ThalamusContract.CMD_TTS_STARTED : ThalamusContract.CMD_TTS_STOPPED);
        i.setPackage(ThalamusContract.PACKAGE_NAME);
        appContext.sendBroadcast(i);
    }

    private void ensureConnectionAndBind() {
        voiceConn = new MiquServicesClient.VoiceConnection(appContext, new MiquServicesClient.VoiceListener() {
            @Override
            public void onConnected() {
                if (streamMode) {
                    streamReady = true;
                    while (!pendingStreamSentences.isEmpty()) {
                        String s = pendingStreamSentences.poll();
                        if (s != null) queueStreamSentenceNow(s);
                    }
                    if (streamFinished && pendingStreamUtterances == 0) {
                        shutdown();
                    }
                    return;
                }
                if (pendingSpeakText != null && voiceConn != null) {
                    String t = pendingSpeakText;
                    int cut = pendingCutoff;
                    pendingSpeakText = null;
                    if (speakingRemainingText) {
                        speakingRemainingText = false;
                        voiceConn.speak("whole_text", t, "", true);
                    } else if (cut > 0 && t.length() > cut) {
                        saveRemaining(t.substring(cut));
                        voiceConn.speak("part1", t.substring(0, cut), "", true);
                    } else {
                        voiceConn.speak("whole_text", t, "", true);
                    }
                }
            }

            @Override
            public void onServiceMissing() {
                MiquServicesClient.toastInstallRequired(appContext);
                shutdown();
            }

            @Override
            public void onSpeakStart(String utteranceId) {
                broadcastTtsState(true);
            }

            @Override
            public void onSpeakDone(String utteranceId) {
                handleUtteranceDone(utteranceId);
            }

            @Override
            public void onSpeakError(String utteranceId, String message) {
                Log.e(TAG, "TTS error on utterance " + utteranceId + ": " + message);
                handleUtteranceDone(utteranceId);
            }
        });
        voiceConn.bind();
    }

    private void queueStreamSentenceNow(@NonNull String sentence) {
        if (voiceConn == null) return;
        String utteranceId = "stream_" + (++streamUtteranceCounter);
        pendingStreamUtterances++;
        voiceConn.speak(utteranceId, sentence, "", false);
    }

    private void handleUtteranceDone(String utteranceId) {
        if (utteranceId != null && utteranceId.startsWith("stream_")) {
            mainHandler.post(() -> {
                if (!streamMode) return;
                if (pendingStreamUtterances > 0) pendingStreamUtterances--;
                if (streamFinished && pendingStreamSentences.isEmpty() && pendingStreamUtterances == 0) {
                    shutdown();
                }
            });
            return;
        }
        if ("part1".equals(utteranceId)) {
            if (voiceConn != null) {
                voiceConn.speak("user_question", "Do you want to continue?", "", true);
            }
        } else if ("whole_text".equals(utteranceId)) {
            Runnable doneCb = onSpeakFinishedCallback;
            shutdown();
            if (doneCb != null) {
                mainHandler.post(doneCb);
            }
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
