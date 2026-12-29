package com.miqu.android.services.onnx;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import androidx.annotation.Nullable;

import com.miqu.android.services.aidl.IMiquEmbeddingService;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * Shared ONNX Runtime embedding service hosted once inside Miqu Services.
 * Allows apps like Recitation to drop the heavy onnxruntime-android dependency
 * and MiniLM model assets.
 */
public class MiquEmbeddingService extends Service {
    private static final String TAG = "MiquEmbeddingService";
    private static final String MODEL_ASSET = "model/model_int8.onnx";
    private static final String VOCAB_ASSET = "model/vocab.txt";
    private static final int MAX_LEN = 128;
    private static final int CLS_ID = 101;
    private static final int SEP_ID = 102;
    private static final int UNK_ID = 100;
    private static final long IDLE_UNLOAD_MS = 3L * 60L * 1000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object lock = new Object();

    private OrtEnvironment env;
    private OrtSession session;
    private Map<String, Integer> vocab;

    private final Runnable idleUnloadRunnable = () -> {
        synchronized (lock) {
            if (session != null) {
                try {
                    session.close();
                } catch (Exception ignored) {}
                session = null;
                Log.i(TAG, "Unloaded idle MiniLM ONNX session");
            }
        }
    };

    private final IMiquEmbeddingService.Stub binder = new IMiquEmbeddingService.Stub() {
        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public float[] embedText(String query) throws RemoteException {
            touchIdleTimer();
            synchronized (lock) {
                try {
                    ensureLoadedLocked();
                    int[] ids = tokenize(query == null ? "" : query.trim());
                    int seqLen = ids.length;
                    long[] inputIds = new long[seqLen];
                    long[] attentionMask = new long[seqLen];
                    for (int i = 0; i < seqLen; i++) {
                        inputIds[i] = ids[i];
                        attentionMask[i] = 1L;
                    }
                    long[] shape = new long[]{1, seqLen};
                    try (OnnxTensor idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIds), shape);
                         OnnxTensor maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attentionMask), shape)) {
                        Map<String, OnnxTensor> inputs = new HashMap<>(2);
                        inputs.put("input_ids", idsTensor);
                        inputs.put("attention_mask", maskTensor);
                        try (OrtSession.Result result = session.run(inputs)) {
                            float[][] out = (float[][]) result.get(0).getValue();
                            return out[0];
                        }
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Embedding inference failed", e);
                    throw new RemoteException("Embedding failed: " + e.getMessage());
                }
            }
        }
    };

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(idleUnloadRunnable);
        synchronized (lock) {
            if (session != null) {
                try {
                    session.close();
                } catch (Exception ignored) {}
                session = null;
            }
        }
    }

    private void touchIdleTimer() {
        mainHandler.removeCallbacks(idleUnloadRunnable);
        mainHandler.postDelayed(idleUnloadRunnable, IDLE_UNLOAD_MS);
    }

    private void ensureLoadedLocked() throws Exception {
        if (vocab == null) {
            vocab = loadVocab();
        }
        if (session == null) {
            env = OrtEnvironment.getEnvironment();
            byte[] modelBytes;
            try (InputStream is = getAssets().open(MODEL_ASSET)) {
                modelBytes = is.readAllBytes();
            }
            OrtSession.SessionOptions options = new OrtSession.SessionOptions();
            options.setIntraOpNumThreads(4);
            session = env.createSession(modelBytes, options);
            options.close();
        }
    }

    private Map<String, Integer> loadVocab() throws IOException {
        Map<String, Integer> map = new HashMap<>(32768);
        try (InputStream is = getAssets().open(VOCAB_ASSET);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            int id = 0;
            while ((line = br.readLine()) != null) {
                map.put(line, id++);
            }
        }
        return map;
    }

    private int[] tokenize(String text) {
        List<Integer> tokens = new ArrayList<>();
        tokens.add(CLS_ID);
        String normalized = text.toLowerCase(Locale.ROOT);
        for (String basic : basicSplit(normalized)) {
            if (tokens.size() >= MAX_LEN - 1) break;
            if (basic.isEmpty()) continue;
            if (vocab.containsKey(basic)) {
                tokens.add(vocab.get(basic));
                continue;
            }
            int start = 0;
            int len = basic.length();
            boolean isBad = false;
            List<Integer> subIds = new ArrayList<>();
            while (start < len) {
                int end = len;
                Integer curId = null;
                while (start < end) {
                    String substr = basic.substring(start, end);
                    if (start > 0) substr = "##" + substr;
                    Integer id = vocab.get(substr);
                    if (id != null) {
                        curId = id;
                        break;
                    }
                    end--;
                }
                if (curId == null) {
                    isBad = true;
                    break;
                }
                subIds.add(curId);
                start = end;
            }
            if (isBad) {
                tokens.add(UNK_ID);
            } else {
                for (int id : subIds) {
                    if (tokens.size() >= MAX_LEN - 1) break;
                    tokens.add(id);
                }
            }
        }
        tokens.add(SEP_ID);
        int[] out = new int[tokens.size()];
        for (int i = 0; i < tokens.size(); i++) out[i] = tokens.get(i);
        return out;
    }

    private static List<String> basicSplit(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
            } else if (isPunctuation(c)) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
                out.add(String.valueOf(c));
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    private static boolean isPunctuation(char c) {
        int type = Character.getType(c);
        return type == Character.CONNECTOR_PUNCTUATION
                || type == Character.DASH_PUNCTUATION
                || type == Character.START_PUNCTUATION
                || type == Character.END_PUNCTUATION
                || type == Character.INITIAL_QUOTE_PUNCTUATION
                || type == Character.FINAL_QUOTE_PUNCTUATION
                || type == Character.OTHER_PUNCTUATION;
    }
}
