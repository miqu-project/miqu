package com.miqu.android.thalamus.assistant.service;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.services.client.MiquServicesClient;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.ai.AiApiClient;
import com.miqu.android.thalamus.assistant.EcosystemFeedbackReceiver;
import com.miqu.android.thalamus.assistant.command.InputCommandRouter;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;

/**
 * Orchestrates incoming voice/text queries, Termux results, and Miqu ecosystem feedback.
 * Delegates classification and execution to {@link InputCommandRouter}, {@link AiApiClient},
 * and {@link AssistantTtsController}.
 */
public class ProcessInputService extends Service {

    private static final String TAG = "ProcessInputService";

    private PowerManager powerManager;
    private InputCommandRouter commandRouter;
    private AssistantTtsController ttsController;
    private final Object ocrLock = new Object();
    private final ExecutorService ocrExecutor = Executors.newSingleThreadExecutor();
    private MiquServicesClient.OcrConnection ocrConn;
    private MiquServicesClient.AiConnection aiConn;
    @Nullable private String activeAiRequestId;
    @Nullable private String activeOcrRequestId;
    @Nullable private Future<?> activeOcrFuture;
    private volatile boolean serviceDestroyed = false;
    private Call activeCall;
    private volatile long activeRequestToken = 0L;

    @Override
    public void onCreate() {
        super.onCreate();
        powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        commandRouter = new InputCommandRouter(this);
        ttsController = new AssistantTtsController(this);
        ocrConn = new MiquServicesClient.OcrConnection(this);
        ocrConn.bind();
        aiConn = new MiquServicesClient.AiConnection(this);
        aiConn.bind();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (powerManager == null) {
            powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        }
        if (intent == null) {
            return START_NOT_STICKY;
        }

        String action = intent.getAction();
        if (ThalamusContract.ACTION_CANCEL_REQUEST.equals(action)) {
            cancelActiveCall();
            ttsController.stop();
            sendBroadcastToVoicePlate(ThalamusContract.CMD_REQUEST_CANCELLED, true);
            return START_NOT_STICKY;
        }

        if (ThalamusContract.ACTION_STOP_SPEAKING.equals(action)) {
            ttsController.shutdown();
            return START_NOT_STICKY;
        }

        if (ThalamusContract.ACTION_DELIVER_FEEDBACK.equals(action)) {
            handleEcosystemFeedback(intent);
            return START_NOT_STICKY;
        }

        handleTermuxResultIfPresent(intent);

        String userReply = intent.getStringExtra(ThalamusContract.EXTRA_USER_REPLY);
        String questionToUser = intent.getStringExtra(ThalamusContract.EXTRA_QUESTION_TO_USER);
        if (userReply != null && !userReply.isEmpty() && questionToUser != null) {
            ttsController.speakRemainingTextIfConfirmed(userReply, questionToUser);
        }

        String query = intent.getStringExtra(ThalamusContract.EXTRA_MAIN_QUERY);
        String imageUriStr = intent.getStringExtra(ThalamusContract.EXTRA_IMAGE_URI);
        Uri imageUri = (imageUriStr != null && !imageUriStr.trim().isEmpty())
                ? Uri.parse(imageUriStr)
                : null;
        if (query != null && !query.isEmpty()) {
            processQuery(query, imageUri);
        }

        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        serviceDestroyed = true;
        cancelActiveCall();
        ocrExecutor.shutdownNow();
        if (ocrConn != null) {
            ocrConn.close();
        }
        if (aiConn != null) {
            aiConn.close();
        }
        if (ttsController != null) {
            ttsController.shutdown();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public void processQuery(@NonNull String encodedQuery) {
        processQuery(encodedQuery, null);
    }

    public void processQuery(@NonNull String encodedQuery, @Nullable Uri imageUri) {
        cancelActiveCall();
        final long requestToken = activeRequestToken;
        ttsController.resetContinuationFlag();

        String query = decodeQuery(encodedQuery);
        Log.d(TAG, "Query received: " + query);

        commandRouter.route(query, imageUri, requestToken, new InputCommandRouter.Delegate() {
            @Override
            public void onOutputText(@NonNull String text) {
                if (requestToken != activeRequestToken) return;
                processOutputText(text, false, null);
            }

            @Override
            public void onAwaitingExternalFeedback(@NonNull String message) {
                if (requestToken != activeRequestToken) return;
                processOutputText(message, true, null);
            }

            @Override
            public void onCommand(@NonNull String command) {
                if (requestToken != activeRequestToken) return;
                sendBroadcastToVoicePlate(command, true);
            }

            @Override
            public void onRunOcr(@NonNull Uri uri, long token) {
                runOcr(uri, token);
            }

            @Override
            public void onRunAi(@NonNull String prompt, long token) {
                runAi(prompt, token);
            }

            @Override
            public void onTrackActiveCall(@Nullable Call call) {
                if (requestToken == activeRequestToken) {
                    activeCall = call;
                } else if (call != null) {
                    call.cancel();
                }
            }
        });
    }

    private void handleEcosystemFeedback(@NonNull Intent intent) {
        String source = intent.getStringExtra(EcosystemFeedbackReceiver.EXTRA_SOURCE);
        String message = intent.getStringExtra(EcosystemFeedbackReceiver.EXTRA_MESSAGE);
        boolean closeAssistant = intent.getBooleanExtra(EcosystemFeedbackReceiver.EXTRA_CLOSE_ASSISTANT, false);
        if (message != null && !message.trim().isEmpty()) {
            processOutputText(EcosystemFeedbackReceiver.formatFeedbackMessage(source, message), false, null);
        }
        if (closeAssistant) {
            sendBroadcastToVoicePlate(ThalamusContract.CMD_CLOSE_VOICE_PLATE, true);
        }
    }

    private void handleTermuxResultIfPresent(@NonNull Intent intent) {
        Bundle extras = intent.getExtras();
        if (extras == null || !extras.containsKey("result")) {
            return;
        }
        Bundle resultBundle = extras.getBundle("result");
        if (resultBundle == null) {
            return;
        }
        String stdout = resultBundle.getString("stdout");
        String stderr = resultBundle.getString("stderr");
        if (stdout != null && !stdout.trim().isEmpty()) {
            processOutputText(stdout, false, null);
        } else if (stderr != null && !stderr.trim().isEmpty()) {
            processOutputText(stderr, false, null);
        } else {
            processOutputText("Termux command finished with no output.", false, null);
        }
    }

    private void runOcr(@NonNull Uri imageUri, long requestToken) {
        if (!MiquServicesClient.isInstalled(this)) {
            if (requestToken == activeRequestToken) {
                processOutputText(MiquServicesClient.MSG_INSTALL_REQUIRED, false, null);
            }
            return;
        }
        processOutputText("Extracting text...", true, null);
        synchronized (ocrLock) {
            if (serviceDestroyed || requestToken != activeRequestToken) {
                return;
            }
            try {
                activeOcrFuture = ocrExecutor.submit(() -> executeOcrTask(imageUri, requestToken));
            } catch (Exception ignored) {
            }
        }
    }

    private void executeOcrTask(@NonNull Uri imageUri, long requestToken) {
        if (serviceDestroyed || requestToken != activeRequestToken || Thread.currentThread().isInterrupted()) {
            return;
        }
        String reqId = "proc-" + requestToken;
        synchronized (ocrLock) {
            if (serviceDestroyed || requestToken != activeRequestToken) {
                return;
            }
            activeOcrRequestId = reqId;
        }
        try {
            if (!ocrConn.isReady(5_000L)) {
                if (!serviceDestroyed && requestToken == activeRequestToken) {
                    processOutputText("Please set up OCR language data in Miqu Services first.", false, null);
                }
                return;
            }
            String extractedText = ocrConn.recognizeUri(reqId, imageUri, "eng", 15_000L);
            if (serviceDestroyed || requestToken != activeRequestToken) {
                return;
            }
            String cleaned = extractedText.trim();
            processOutputText(cleaned.isEmpty() ? "No text found in the image." : cleaned, false, null);
        } catch (Exception e) {
            Log.e(TAG, "Miqu Services OCR error", e);
            if (!serviceDestroyed && requestToken == activeRequestToken) {
                String msg = e.getMessage() != null ? e.getMessage() : "OCR failed";
                if (msg.contains(MiquServicesClient.OCR_ERR_DATA_MISSING)) {
                    processOutputText("Please set up OCR language data in Miqu Services first.", false, null);
                } else {
                    processOutputText("Could not extract text: " + msg, false, null);
                }
            }
        } finally {
            synchronized (ocrLock) {
                if (reqId.equals(activeOcrRequestId)) {
                    activeOcrRequestId = null;
                }
                if (requestToken == activeRequestToken) {
                    activeOcrFuture = null;
                }
            }
        }
    }

    private void runAi(@NonNull String rawPrompt, long requestToken) {
        if (!MiquServicesClient.isInstalled(this)) {
            if (requestToken != activeRequestToken) {
                return;
            }
            processOutputText(MiquServicesClient.MSG_INSTALL_REQUIRED, false, null);
            return;
        }
        if (aiConn == null) {
            aiConn = new MiquServicesClient.AiConnection(this);
            aiConn.bind();
        }

        final String reqId = "ai_" + requestToken + "_" + System.nanoTime();
        activeAiRequestId = reqId;
        activeCall = null;

        final boolean speakLive = !isScreenInteractive()
                || VoiceModePreferences.getVoiceMode(getApplicationContext());
        if (speakLive) {
            ttsController.startStream();
        }
        final AtomicReference<AiApiClient.ModelInfo> modelInfoRef =
                new AtomicReference<>(new AiApiClient.ModelInfo("Miqu Services", "", false));
        if (isScreenInteractive()) {
            sendStreamBroadcast("", modelInfoRef.get(), true, false, true);
        }

        final StringBuilder fullReply = new StringBuilder();
        final StringBuilder sentenceBuffer = new StringBuilder();

        ocrExecutor.execute(() -> {
            if (requestToken != activeRequestToken || serviceDestroyed) {
                return;
            }
            String messagesJson;
            boolean briefAnswers = true;
            try {
                org.json.JSONObject status = new org.json.JSONObject(aiConn.getStatusJson(8_000L));
                boolean configured = status.optBoolean("configured", false);
                briefAnswers = status.optBoolean("briefAnswers", true);
                if (!configured) {
                    if (requestToken != activeRequestToken) return;
                    activeAiRequestId = null;
                    processOutputText(
                            "No LLM is configured in Miqu Services. Open Miqu Services → AI Provider to choose a cloud provider or Local / Custom — or use \"search <query>\" to search the web.",
                            false,
                            null);
                    return;
                }
                String src = status.optString("source", "AI");
                String mdl = status.optString("model", "");
                boolean loc = status.optBoolean("isLocal", false);
                modelInfoRef.set(new AiApiClient.ModelInfo(src, mdl, loc));

                String prompt = briefAnswers ? rawPrompt + ". Please answer briefly." : rawPrompt;
                messagesJson = new org.json.JSONArray()
                        .put(new org.json.JSONObject().put("role", "user").put("content", prompt))
                        .toString();
            } catch (Exception e) {
                if (requestToken != activeRequestToken) return;
                activeAiRequestId = null;
                if (speakLive) {
                    ttsController.shutdown();
                }
                String err = e.getMessage() != null ? e.getMessage() : "Unable to connect to Miqu Services AI";
                if (isScreenInteractive()) {
                    sendStreamBroadcast(err, modelInfoRef.get(), false, true, false);
                } else {
                    ttsController.speak(err);
                }
                return;
            }

            if (requestToken != activeRequestToken || serviceDestroyed) {
                return;
            }

            aiConn.chatStream(reqId, messagesJson, "", 8_000L, new MiquServicesClient.AiStreamListener() {
                @Override
                public void onModelResolved(String source, String model, boolean isLocal) {
                    if (requestToken != activeRequestToken) return;
                    modelInfoRef.set(new AiApiClient.ModelInfo(source, model, isLocal));
                }

                @Override
                public void onChunk(String delta) {
                    if (requestToken != activeRequestToken) return;
                    fullReply.append(delta);
                    if (isScreenInteractive()) {
                        sendStreamBroadcast(fullReply.toString(), modelInfoRef.get(), false, false, true);
                    }
                    if (speakLive) {
                        sentenceBuffer.append(delta);
                        flushCompletedSentences(sentenceBuffer, false);
                    }
                }

                @Override
                public void onDone() {
                    if (requestToken != activeRequestToken) return;
                    activeAiRequestId = null;
                    String finalText = fullReply.toString().trim();
                    if (isScreenInteractive()) {
                        sendStreamBroadcast(
                                finalText.isEmpty() ? "(No response)" : finalText,
                                modelInfoRef.get(),
                                false,
                                true,
                                false);
                    }
                    if (speakLive) {
                        flushCompletedSentences(sentenceBuffer, true);
                        ttsController.finishStream();
                    }
                }

                @Override
                public void onError(String error) {
                    if (requestToken != activeRequestToken) return;
                    activeAiRequestId = null;
                    if (speakLive) {
                        ttsController.shutdown();
                    }
                    String bodyText = fullReply.length() > 0 ? fullReply + "\n\n" + error : error;
                    if (isScreenInteractive()) {
                        sendStreamBroadcast(bodyText, modelInfoRef.get(), false, true, false);
                    } else {
                        ttsController.speak(error);
                    }
                }
            });
        });
    }

    private void flushCompletedSentences(@NonNull StringBuilder buffer, boolean flushRemainder) {
        while (true) {
            int splitIdx = findSentenceBoundary(buffer);
            if (splitIdx < 0) {
                break;
            }
            String sentence = buffer.substring(0, splitIdx + 1).trim();
            buffer.delete(0, splitIdx + 1);
            if (!sentence.isEmpty()) {
                ttsController.enqueueStreamSentence(sentence);
            }
        }
        if (flushRemainder) {
            String remainder = buffer.toString().trim();
            buffer.setLength(0);
            if (!remainder.isEmpty()) {
                ttsController.enqueueStreamSentence(remainder);
            }
        }
    }

    private static int findSentenceBoundary(@NonNull CharSequence text) {
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                return i;
            }
            if ((c == '.' || c == '?' || c == '!') && i + 1 < len) {
                char next = text.charAt(i + 1);
                if (Character.isWhitespace(next)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private void sendStreamBroadcast(
            @NonNull String responseText,
            @NonNull AiApiClient.ModelInfo modelInfo,
            boolean streamStart,
            boolean streamDone,
            boolean keepLoading) {
        Intent broadcastIntent = new Intent(ThalamusContract.ACTION_RESPONSE_TO_ASSIST);
        broadcastIntent.putExtra(ThalamusContract.EXTRA_RESPONSE, responseText);
        broadcastIntent.putExtra(ThalamusContract.EXTRA_RESPONSE_SOURCE, modelInfo.source);
        broadcastIntent.putExtra(ThalamusContract.EXTRA_RESPONSE_MODEL, modelInfo.model);
        broadcastIntent.putExtra(ThalamusContract.EXTRA_RESPONSE_IS_LOCAL, modelInfo.isLocal);
        if (streamStart) {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_STREAM_START, true);
        }
        if (streamDone) {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_STREAM_DONE, true);
        }
        if (keepLoading) {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_KEEP_LOADING, true);
        }
        broadcastIntent.setPackage(ThalamusContract.PACKAGE_NAME);
        sendBroadcast(broadcastIntent);
    }

    private void processOutputText(
            @Nullable String outputText,
            boolean keepLoading,
            @Nullable String messageAction) {
        if (outputText == null) {
            return;
        }
        if (!isScreenInteractive()) {
            ttsController.speak(outputText);
            return;
        }
        sendResponseToVoicePlate(outputText, keepLoading, messageAction);
        if (VoiceModePreferences.getVoiceMode(getApplicationContext())) {
            ttsController.speak(outputText);
        }
    }

    private void cancelActiveCall() {
        activeRequestToken++;
        if (activeCall != null) {
            activeCall.cancel();
            activeCall = null;
        }
        String aiToCancel = activeAiRequestId;
        activeAiRequestId = null;
        if (aiToCancel != null && aiConn != null) {
            aiConn.cancel(aiToCancel);
        }
        final String reqToCancel;
        synchronized (ocrLock) {
            if (activeOcrFuture != null) {
                activeOcrFuture.cancel(true);
                activeOcrFuture = null;
            }
            reqToCancel = activeOcrRequestId;
            activeOcrRequestId = null;
        }
        if (reqToCancel != null && ocrConn != null) {
            ocrConn.cancel(reqToCancel);
        }
    }

    private boolean isScreenInteractive() {
        return powerManager != null && powerManager.isInteractive();
    }

    private void sendBroadcastToVoicePlate(@NonNull String payload, boolean isCommand) {
        Intent broadcastIntent = new Intent(ThalamusContract.ACTION_RESPONSE_TO_ASSIST);
        if (isCommand) {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_COMMAND, payload);
        } else {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_RESPONSE, payload);
        }
        broadcastIntent.setPackage(ThalamusContract.PACKAGE_NAME);
        sendBroadcast(broadcastIntent);
    }

    private void sendResponseToVoicePlate(
            @NonNull String responseText,
            boolean keepLoading,
            @Nullable String messageAction) {
        Intent broadcastIntent = new Intent(ThalamusContract.ACTION_RESPONSE_TO_ASSIST);
        broadcastIntent.putExtra(ThalamusContract.EXTRA_RESPONSE, responseText);
        if (keepLoading) {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_KEEP_LOADING, true);
        }
        if (messageAction != null) {
            broadcastIntent.putExtra(ThalamusContract.EXTRA_MESSAGE_ACTION, messageAction);
        }
        broadcastIntent.setPackage(ThalamusContract.PACKAGE_NAME);
        sendBroadcast(broadcastIntent);
    }

    @NonNull
    private static String decodeQuery(@NonNull String encodedQuery) {
        try {
            byte[] decoded = Base64.decode(encodedQuery, Base64.DEFAULT);
            return new String(decoded, StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException e) {
            return encodedQuery.trim();
        }
    }
}
