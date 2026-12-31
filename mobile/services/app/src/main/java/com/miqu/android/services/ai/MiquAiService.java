package com.miqu.android.services.ai;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.miqu.android.services.aidl.IMiquAiCallback;
import com.miqu.android.services.aidl.IMiquAiService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Signature-protected bound service hosting OpenAI-compatible SSE streaming
 * (cloud providers or local Ollama / llama-server / LM Studio) for all Miqu Android apps.
 */
public class MiquAiService extends Service {

    private static final String TAG = "MiquAiService";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_CLOUD_MS = 60_000;
    private static final int READ_TIMEOUT_LOCAL_MS = 120_000;
    private static final long CHUNK_FLUSH_INTERVAL_MS = 45L;

    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Map<String, ActiveRequest> activeRequests = new ConcurrentHashMap<>();

    private static final class ActiveRequest {
        final AtomicBoolean canceled = new AtomicBoolean(false);
        volatile HttpURLConnection conn;
        final IBinder callbackBinder;
        final IBinder.DeathRecipient deathRecipient;

        ActiveRequest(IBinder callbackBinder, IBinder.DeathRecipient deathRecipient) {
            this.callbackBinder = callbackBinder;
            this.deathRecipient = deathRecipient;
        }

        void cancel() {
            if (canceled.compareAndSet(false, true)) {
                HttpURLConnection c = conn;
                if (c != null) {
                    try {
                        c.disconnect();
                    } catch (Exception ignored) {}
                }
            }
        }

        void unlink() {
            try {
                callbackBinder.unlinkToDeath(deathRecipient, 0);
            } catch (Exception ignored) {}
        }
    }

    private final IMiquAiService.Stub binder = new IMiquAiService.Stub() {
        @Override
        public String getStatusJson() {
            return AiProviderPrefs.buildStatusJson(MiquAiService.this);
        }

        @Override
        public void chatStream(String requestId, String messagesJson, String systemPrompt, IMiquAiCallback callback) {
            if (callback == null) return;
            final String reqId = (requestId == null || requestId.trim().isEmpty())
                    ? String.valueOf(System.nanoTime())
                    : requestId.trim();

            cancelRequest(reqId);

            IBinder cbBinder = callback.asBinder();
            IBinder.DeathRecipient death = () -> cancelRequest(reqId);
            ActiveRequest req = new ActiveRequest(cbBinder, death);
            try {
                cbBinder.linkToDeath(death, 0);
            } catch (RemoteException dead) {
                return;
            }
            activeRequests.put(reqId, req);

            executor.execute(() -> runStream(reqId, messagesJson, systemPrompt, callback, req));
        }

        @Override
        public void cancel(String requestId) {
            if (requestId != null) {
                cancelRequest(requestId.trim());
            }
        }
    };

    private void cancelRequest(@NonNull String reqId) {
        ActiveRequest prev = activeRequests.remove(reqId);
        if (prev != null) {
            prev.cancel();
            prev.unlink();
        }
    }

    private void runStream(
            @NonNull String reqId,
            @Nullable String messagesJson,
            @Nullable String systemPrompt,
            @NonNull IMiquAiCallback callback,
            @NonNull ActiveRequest req) {
        HttpURLConnection conn = null;
        try {
            AiProviderPrefs.ProviderConfig cfg = AiProviderPrefs.resolve(this);
            if (cfg == null) {
                safeError(callback, reqId,
                        "No LLM is configured in Miqu Services. Open Miqu Services → AI Provider to choose a cloud provider or Local / Custom.");
                return;
            }
            if (cfg.url.isEmpty() || !(cfg.url.startsWith("http://") || cfg.url.startsWith("https://"))) {
                safeError(callback, reqId, cfg.displayName + " endpoint URL must start with http:// or https://.");
                return;
            }
            if (cfg.requiresApiKey && cfg.apiKey.isEmpty()) {
                safeError(callback, reqId, cfg.displayName + " API key is missing in Miqu Services.");
                return;
            }

            JSONArray messages = new JSONArray();
            if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
                messages.put(new JSONObject().put("role", "system").put("content", systemPrompt.trim()));
            }
            if (messagesJson != null && !messagesJson.trim().isEmpty()) {
                JSONArray incoming = new JSONArray(messagesJson);
                for (int i = 0; i < incoming.length(); i++) {
                    messages.put(incoming.get(i));
                }
            }
            if (messages.length() == 0) {
                safeError(callback, reqId, "Empty AI request.");
                return;
            }

            JSONObject bodyObj = new JSONObject();
            bodyObj.put("messages", messages);
            bodyObj.put("stream", true);
            if (!cfg.model.isEmpty()) {
                bodyObj.put("model", cfg.model);
            }
            byte[] payload = bodyObj.toString().getBytes(StandardCharsets.UTF_8);

            if (req.canceled.get()) return;
            conn = (HttpURLConnection) new URL(cfg.url).openConnection();
            req.conn = conn;
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(cfg.isLocal ? READ_TIMEOUT_LOCAL_MS : READ_TIMEOUT_CLOUD_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "text/event-stream, application/json");
            if (!cfg.apiKey.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + cfg.apiKey);
            }

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
                os.flush();
            }

            if (req.canceled.get()) return;
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String rawErr = readAll(conn.getErrorStream());
                String detail = extractErrorMessage(rawErr);
                String modelSuffix = cfg.model.isEmpty() ? "" : ", model: " + cfg.model;
                String msg = (detail != null && !detail.isEmpty())
                        ? "Request failed (" + code + modelSuffix + "): " + detail
                        : "Request failed with code: " + code
                                + (cfg.model.isEmpty() ? "" : " (model: " + cfg.model + ")");
                safeError(callback, reqId, msg);
                return;
            }

            boolean modelReported = false;
            boolean doneSent = false;
            StringBuilder batch = new StringBuilder();
            long lastFlushMs = System.currentTimeMillis();

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while (!req.canceled.get() && (line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith(":")) {
                        continue;
                    }
                    if (trimmed.startsWith("data:")) {
                        String data = trimmed.substring(5).trim();
                        if ("[DONE]".equals(data)) {
                            flushBatch(callback, reqId, batch, req);
                            doneSent = true;
                            if (!req.canceled.get()) {
                                safeDone(callback, reqId);
                            }
                            break;
                        }
                        if (data.isEmpty()) continue;
                        try {
                            JSONObject obj = new JSONObject(data);
                            if (!modelReported) {
                                String srvModel = obj.optString("model", "").trim();
                                if (!srvModel.isEmpty() && !req.canceled.get()) {
                                    modelReported = true;
                                    String src = cfg.isLocal ? "Local" : cfg.displayName;
                                    safeModelResolved(callback, reqId, src, srvModel, cfg.isLocal);
                                }
                            }
                            JSONArray choices = obj.optJSONArray("choices");
                            if (choices != null && choices.length() > 0) {
                                JSONObject delta = choices.getJSONObject(0).optJSONObject("delta");
                                if (delta != null && delta.has("content") && !delta.isNull("content")) {
                                    String content = delta.optString("content", "");
                                    if (!content.isEmpty()) {
                                        batch.append(content);
                                        long now = System.currentTimeMillis();
                                        if (now - lastFlushMs >= CHUNK_FLUSH_INTERVAL_MS) {
                                            flushBatch(callback, reqId, batch, req);
                                            lastFlushMs = now;
                                        }
                                    }
                                }
                            }
                        } catch (Exception e) {
                            Log.w(TAG, "Skipping malformed SSE chunk: " + e.getMessage());
                        }
                    } else if (trimmed.startsWith("{")) {
                        try {
                            JSONObject obj = new JSONObject(trimmed);
                            if (!modelReported) {
                                String srvModel = obj.optString("model", "").trim();
                                if (!srvModel.isEmpty() && !req.canceled.get()) {
                                    modelReported = true;
                                    String src = cfg.isLocal ? "Local" : cfg.displayName;
                                    safeModelResolved(callback, reqId, src, srvModel, cfg.isLocal);
                                }
                            }
                            JSONArray choices = obj.optJSONArray("choices");
                            if (choices != null && choices.length() > 0) {
                                JSONObject message = choices.getJSONObject(0).optJSONObject("message");
                                if (message != null) {
                                    String content = message.optString("content", "");
                                    if (!content.isEmpty()) {
                                        batch.append(content);
                                    }
                                }
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }

            flushBatch(callback, reqId, batch, req);
            if (!doneSent && !req.canceled.get()) {
                safeDone(callback, reqId);
            }
        } catch (IOException ioe) {
            if (!req.canceled.get()) {
                safeError(callback, reqId, "Request failed: " + ioe.getMessage());
            }
        } catch (Exception e) {
            if (!req.canceled.get()) {
                safeError(callback, reqId, "AI error: " + e.getMessage());
            }
        } finally {
            activeRequests.remove(reqId, req);
            req.unlink();
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {}
            }
        }
    }

    private void flushBatch(
            @NonNull IMiquAiCallback callback,
            @NonNull String reqId,
            @NonNull StringBuilder batch,
            @NonNull ActiveRequest req) {
        if (batch.length() == 0 || req.canceled.get()) return;
        String chunk = batch.toString();
        batch.setLength(0);
        try {
            callback.onChunk(reqId, chunk);
        } catch (RemoteException e) {
            req.cancel();
        }
    }

    private static void safeModelResolved(IMiquAiCallback cb, String id, String src, String model, boolean isLocal) {
        try { cb.onModelResolved(id, src, model, isLocal); } catch (RemoteException ignored) {}
    }

    private static void safeDone(IMiquAiCallback cb, String id) {
        try { cb.onDone(id); } catch (RemoteException ignored) {}
    }

    private static void safeError(IMiquAiCallback cb, String id, String err) {
        try { cb.onError(id, err); } catch (RemoteException ignored) {}
    }

    @NonNull
    private static String readAll(@Nullable InputStream is) {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
                if (sb.length() > 4096) break;
            }
        } catch (IOException ignored) {}
        return sb.toString();
    }

    @Nullable
    private static String extractErrorMessage(@Nullable String rawBody) {
        if (rawBody == null || rawBody.trim().isEmpty()) return null;
        String trimmed = rawBody.trim();
        try {
            JSONObject obj = trimmed.startsWith("[")
                    ? new JSONArray(trimmed).optJSONObject(0)
                    : new JSONObject(trimmed);
            if (obj != null) {
                JSONObject err = obj.optJSONObject("error");
                if (err != null && !err.optString("message").isEmpty()) {
                    return err.optString("message");
                }
                if (!obj.optString("message").isEmpty()) {
                    return obj.optString("message");
                }
            }
        } catch (Exception ignored) {}
        return trimmed.length() > 200 ? trimmed.substring(0, 200) + "..." : trimmed;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        for (ActiveRequest req : activeRequests.values()) {
            req.cancel();
            req.unlink();
        }
        activeRequests.clear();
        executor.shutdownNow();
        super.onDestroy();
    }
}
