package com.miqu.android.thalamus.assistant.command;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * On-device dual-head ELECTRA intent classification + BIO slot tagging runner (INT8 ONNX).
 *
 * <p>Expects the exported bundle from {@code mobile/ml/intent_extractor/export_for_android.py}
 * inside {@code app/src/main/assets/model/}:
 * <ul>
 *   <li>{@code model_int8.onnx}</li>
 *   <li>{@code vocab.txt}</li>
 *   <li>{@code schema.json}</li>
 * </ul>
 *
 * <p>Uses a pure-Java uncased WordPiece tokenizer matching Recitation's {@code MiniLMEmbedder}
 * and Hugging Face {@code AutoTokenizer}, aligned with {@code train.py} and {@code test_model.py}.
 */
public final class IntentExtractor implements AutoCloseable {

    private static final String TAG = "IntentExtractor";
    private static final String MODEL_ASSET = "model/model_int8.onnx";
    private static final String VOCAB_ASSET = "model/vocab.txt";
    private static final String SCHEMA_ASSET = "model/schema.json";

    private static final int CLS_ID = 101;
    private static final int SEP_ID = 102;
    private static final int UNK_ID = 100;

    public static final String INTENT_CLOUD_AI = "CLOUD_AI";

    public static final class Prediction {
        @NonNull public final String intent;
        @NonNull public final String effectiveIntent;
        public final float confidence;
        @NonNull public final Map<String, String> slots;
        public final boolean fellBack;

        Prediction(
                @NonNull String intent,
                @NonNull String effectiveIntent,
                float confidence,
                @NonNull Map<String, String> slots,
                boolean fellBack) {
            this.intent = intent;
            this.effectiveIntent = effectiveIntent;
            this.confidence = confidence;
            this.slots = slots;
            this.fellBack = fellBack;
        }

        @NonNull
        public String slot(@NonNull String name) {
            String value = slots.get(name);
            return value != null ? value.trim() : "";
        }
    }

    private final Context context;
    private volatile boolean initialized;
    private volatile boolean available;

    @Nullable private OrtEnvironment env;
    @Nullable private OrtSession session;
    @Nullable private Map<String, Integer> vocab;
    private String[] intents = new String[0];
    private String[] bioLabels = new String[0];
    private final Map<String, List<String>> requiredSlots = new HashMap<>();
    private int maxLen = 64;
    private float confidenceThreshold = 0.70f;

    public IntentExtractor(@NonNull Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean isAvailable() {
        ensureLoaded();
        return available;
    }

    private synchronized void ensureLoaded() {
        if (initialized) {
            return;
        }
        initialized = true;
        try {
            loadSchema(SCHEMA_ASSET);
            vocab = loadVocab(VOCAB_ASSET);
            env = OrtEnvironment.getEnvironment();
            byte[] modelBytes = readAllBytes(MODEL_ASSET);
            OrtSession.SessionOptions options = new OrtSession.SessionOptions();
            options.setIntraOpNumThreads(4);
            session = env.createSession(modelBytes, options);
            options.close();
            available = true;
            Log.i(TAG, "Loaded ONNX intent model (" + intents.length + " intents, "
                    + bioLabels.length + " BIO tags, threshold=" + confidenceThreshold + ")");
        } catch (Exception e) {
            available = false;
            Log.w(TAG, "Intent model not ready in assets/model/ (" + e.getMessage()
                    + "); falling back to CLOUD_AI until exported model files are added.");
        }
    }

    @NonNull
    public synchronized Prediction predict(@NonNull String rawText) {
        ensureLoaded();
        String trimmed = rawText.trim();
        if (!available || session == null || env == null || vocab == null || trimmed.isEmpty()) {
            return new Prediction(INTENT_CLOUD_AI, INTENT_CLOUD_AI, 0f, new HashMap<>(), true);
        }

        String[] words = trimmed.split("\\s+");
        Tokenized tokenized = tokenizeWords(words);
        int seqLen = tokenized.inputIds.length;
        long[] inputIds = new long[seqLen];
        long[] attentionMask = new long[seqLen];
        for (int i = 0; i < seqLen; i++) {
            inputIds[i] = tokenized.inputIds[i];
            attentionMask[i] = 1L;
        }

        long[] shape = new long[]{1, seqLen};
        try (OnnxTensor idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIds), shape);
             OnnxTensor maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attentionMask), shape)) {
            Map<String, OnnxTensor> inputs = new HashMap<>(2);
            inputs.put("input_ids", idsTensor);
            inputs.put("attention_mask", maskTensor);
            try (OrtSession.Result result = session.run(inputs)) {
                float[][] intentLogits = (float[][]) result.get("intent_logits").orElseThrow().getValue();
                float[][][] slotLogits = (float[][][]) result.get("slot_logits").orElseThrow().getValue();

                float[] probs = softmax(intentLogits[0]);
                int bestIntentIdx = argmax(probs);
                String intent = intents[bestIntentIdx];
                float confidence = probs[bestIntentIdx];

                int[] slotPredIds = new int[seqLen];
                for (int i = 0; i < seqLen; i++) {
                    slotPredIds[i] = argmax(slotLogits[0][i]);
                }
                Map<String, String> slots = decodeSlots(words, tokenized.wordIds, slotPredIds);

                boolean missingRequired = false;
                List<String> req = requiredSlots.get(intent);
                if (req != null) {
                    for (String slotName : req) {
                        String val = slots.get(slotName);
                        if (val == null || val.trim().isEmpty()) {
                            missingRequired = true;
                            break;
                        }
                    }
                }

                boolean fellBack = confidence < confidenceThreshold || missingRequired;
                String effective = fellBack ? INTENT_CLOUD_AI : intent;
                return new Prediction(intent, effective, confidence, slots, fellBack);
            }
        } catch (Exception e) {
            Log.e(TAG, "Inference failed for query: " + trimmed, e);
            return new Prediction(INTENT_CLOUD_AI, INTENT_CLOUD_AI, 0f, new HashMap<>(), true);
        }
    }

    private Map<String, String> decodeSlots(String[] words, int[] wordIds, int[] slotPredIds) {
        String[] wordTags = new String[words.length];
        boolean[] seen = new boolean[words.length];
        for (int i = 0; i < words.length; i++) {
            wordTags[i] = "O";
        }
        for (int tokIdx = 0; tokIdx < wordIds.length; tokIdx++) {
            int wid = wordIds[tokIdx];
            if (wid < 0 || wid >= words.length || seen[wid]) {
                continue;
            }
            seen[wid] = true;
            int predId = slotPredIds[tokIdx];
            if (predId >= 0 && predId < bioLabels.length) {
                wordTags[wid] = bioLabels[predId];
            }
        }

        Map<String, StringBuilder> slots = new HashMap<>();
        String currentType = null;
        StringBuilder currentSpan = new StringBuilder();

        for (int i = 0; i < words.length; i++) {
            String tag = wordTags[i];
            if (tag.startsWith("B-")) {
                flushSpan(slots, currentType, currentSpan);
                currentType = tag.substring(2);
                currentSpan.setLength(0);
                currentSpan.append(words[i]);
            } else if (tag.startsWith("I-")) {
                String tagType = tag.substring(2);
                if (currentType != null && currentType.equals(tagType)) {
                    if (currentSpan.length() > 0) {
                        currentSpan.append(' ');
                    }
                    currentSpan.append(words[i]);
                } else {
                    // Treat orphan I-<TYPE> as starting a new span (standard BIO hardening).
                    flushSpan(slots, currentType, currentSpan);
                    currentType = tagType;
                    currentSpan.setLength(0);
                    currentSpan.append(words[i]);
                }
            } else {
                flushSpan(slots, currentType, currentSpan);
                currentType = null;
                currentSpan.setLength(0);
            }
        }
        flushSpan(slots, currentType, currentSpan);

        Map<String, String> out = new HashMap<>(slots.size());
        for (Map.Entry<String, StringBuilder> entry : slots.entrySet()) {
            out.put(entry.getKey(), entry.getValue().toString().trim());
        }
        return out;
    }

    private static void flushSpan(
            Map<String, StringBuilder> slots,
            @Nullable String type,
            StringBuilder span) {
        if (type == null || span.length() == 0) {
            return;
        }
        StringBuilder existing = slots.get(type);
        if (existing == null) {
            slots.put(type, new StringBuilder(span));
        } else {
            existing.append(' ').append(span);
        }
    }

    private static final class Tokenized {
        final int[] inputIds;
        final int[] wordIds;

        Tokenized(int[] inputIds, int[] wordIds) {
            this.inputIds = inputIds;
            this.wordIds = wordIds;
        }
    }

    /**
     * Pure-Java BERT/ELECTRA uncased WordPiece tokenizer with per-subword word index tracking.
     */
    private Tokenized tokenizeWords(String[] words) {
        List<Integer> ids = new ArrayList<>();
        List<Integer> wids = new ArrayList<>();
        ids.add(CLS_ID);
        wids.add(-1);

        for (int wordIdx = 0; wordIdx < words.length; wordIdx++) {
            if (ids.size() >= maxLen - 1) {
                break;
            }
            String normalized = words[wordIdx].toLowerCase(Locale.ROOT);
            for (String piece : basicSplit(normalized)) {
                if (ids.size() >= maxLen - 1) {
                    break;
                }
                if (piece.isEmpty()) {
                    continue;
                }
                Integer direct = vocab.get(piece);
                if (direct != null) {
                    ids.add(direct);
                    wids.add(wordIdx);
                    continue;
                }
                // Greedy longest-match WordPiece
                int start = 0;
                int len = piece.length();
                boolean isBad = false;
                List<Integer> subIds = new ArrayList<>();
                while (start < len) {
                    int end = len;
                    Integer curId = null;
                    while (start < end) {
                        String substr = piece.substring(start, end);
                        if (start > 0) {
                            substr = "##" + substr;
                        }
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
                    ids.add(UNK_ID);
                    wids.add(wordIdx);
                } else {
                    for (Integer subId : subIds) {
                        if (ids.size() >= maxLen - 1) {
                            break;
                        }
                        ids.add(subId);
                        wids.add(wordIdx);
                    }
                }
            }
        }

        ids.add(SEP_ID);
        wids.add(-1);

        int[] idArr = new int[ids.size()];
        int[] widArr = new int[wids.size()];
        for (int i = 0; i < ids.size(); i++) {
            idArr[i] = ids.get(i);
            widArr[i] = wids.get(i);
        }
        return new Tokenized(idArr, widArr);
    }

    private static List<String> basicSplit(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                if (sb.length() > 0) {
                    out.add(sb.toString());
                    sb.setLength(0);
                }
            } else if (isPunctuation(c)) {
                if (sb.length() > 0) {
                    out.add(sb.toString());
                    sb.setLength(0);
                }
                out.add(String.valueOf(c));
            } else {
                sb.append(c);
            }
        }
        if (sb.length() > 0) {
            out.add(sb.toString());
        }
        return out;
    }

    private static boolean isPunctuation(char c) {
        if ((c >= 33 && c <= 47) || (c >= 58 && c <= 64)
                || (c >= 91 && c <= 96) || (c >= 123 && c <= 126)) {
            return true;
        }
        int type = Character.getType(c);
        return type == Character.CONNECTOR_PUNCTUATION
                || type == Character.DASH_PUNCTUATION
                || type == Character.END_PUNCTUATION
                || type == Character.FINAL_QUOTE_PUNCTUATION
                || type == Character.INITIAL_QUOTE_PUNCTUATION
                || type == Character.OTHER_PUNCTUATION
                || type == Character.START_PUNCTUATION;
    }

    private void loadSchema(String assetPath) throws Exception {
        String jsonStr = new String(readAllBytes(assetPath), StandardCharsets.UTF_8);
        JSONObject obj = new JSONObject(jsonStr);
        maxLen = obj.optInt("max_len", 64);
        confidenceThreshold = (float) obj.optDouble("confidence_threshold", 0.70);

        JSONArray intentArr = obj.getJSONArray("intents");
        intents = new String[intentArr.length()];
        for (int i = 0; i < intentArr.length(); i++) {
            intents[i] = intentArr.getString(i);
        }

        JSONArray bioArr = obj.getJSONArray("bio_labels");
        bioLabels = new String[bioArr.length()];
        for (int i = 0; i < bioArr.length(); i++) {
            bioLabels[i] = bioArr.getString(i);
        }

        requiredSlots.clear();
        JSONObject reqObj = obj.optJSONObject("required_slots");
        if (reqObj != null) {
            Iterator<String> keys = reqObj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONArray arr = reqObj.getJSONArray(k);
                List<String> list = new ArrayList<>(arr.length());
                for (int i = 0; i < arr.length(); i++) {
                    list.add(arr.getString(i));
                }
                requiredSlots.put(k, list);
            }
        }
    }

    private Map<String, Integer> loadVocab(String assetPath) throws IOException {
        Map<String, Integer> map = new HashMap<>(32768);
        try (InputStream is = context.getAssets().open(assetPath);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            int id = 0;
            while ((line = br.readLine()) != null) {
                map.put(line, id++);
            }
        }
        return map;
    }

    private byte[] readAllBytes(String assetPath) throws IOException {
        try (InputStream is = context.getAssets().open(assetPath);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }

    private static float[] softmax(float[] logits) {
        float max = Float.NEGATIVE_INFINITY;
        for (float v : logits) {
            if (v > max) max = v;
        }
        float sum = 0f;
        float[] exps = new float[logits.length];
        for (int i = 0; i < logits.length; i++) {
            exps[i] = (float) Math.exp(logits[i] - max);
            sum += exps[i];
        }
        if (sum > 0f) {
            for (int i = 0; i < exps.length; i++) {
                exps[i] /= sum;
            }
        }
        return exps;
    }

    private static int argmax(float[] arr) {
        int best = 0;
        float bestVal = arr[0];
        for (int i = 1; i < arr.length; i++) {
            if (arr[i] > bestVal) {
                bestVal = arr[i];
                best = i;
            }
        }
        return best;
    }

    @Override
    public void close() {
        try {
            if (session != null) {
                session.close();
            }
        } catch (Exception ignored) {
        }
    }
}
