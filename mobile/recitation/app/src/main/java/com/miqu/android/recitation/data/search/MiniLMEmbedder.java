package com.miqu.android.recitation.data.search;

import android.content.Context;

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
 * On-device fine-tuned MiniLM embedder using ONNX Runtime (INT8) and a pure-Java WordPiece tokenizer.
 */
public class MiniLMEmbedder implements AutoCloseable {

    private static final String MODEL_ASSET = "model/model_int8.onnx";
    private static final String VOCAB_ASSET = "model/vocab.txt";
    private static final int MAX_LEN = 128;

    private static final int CLS_ID = 101;
    private static final int SEP_ID = 102;
    private static final int UNK_ID = 100;

    private final OrtEnvironment env;
    private final OrtSession session;
    private final Map<String, Integer> vocab;

    public MiniLMEmbedder(Context context) throws Exception {
        this.vocab = loadVocab(context, VOCAB_ASSET);
        this.env = OrtEnvironment.getEnvironment();
        byte[] modelBytes = readAllBytes(context, MODEL_ASSET);
        OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        options.setIntraOpNumThreads(4);
        this.session = env.createSession(modelBytes, options);
        options.close();
    }

    private static Map<String, Integer> loadVocab(Context context, String assetPath) throws IOException {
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

    private static byte[] readAllBytes(Context context, String assetPath) throws IOException {
        try (InputStream is = context.getAssets().open(assetPath)) {
            return is.readAllBytes();
        }
    }

    public synchronized float[] embedQuery(String query) throws Exception {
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
    }

    /**
     * Pure-Java BERT uncased WordPiece tokenizer matching HuggingFace AutoTokenizer.
     */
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

            // Greedy longest-match WordPiece
            int start = 0;
            int len = basic.length();
            boolean isBad = false;
            List<Integer> subIds = new ArrayList<>();
            while (start < len) {
                int end = len;
                Integer curId = null;
                while (start < end) {
                    String substr = basic.substring(start, end);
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
                tokens.add(UNK_ID);
            } else {
                for (Integer id : subIds) {
                    if (tokens.size() >= MAX_LEN - 1) break;
                    tokens.add(id);
                }
            }
        }

        tokens.add(SEP_ID);
        int[] out = new int[tokens.size()];
        for (int i = 0; i < tokens.size(); i++) {
            out[i] = tokens.get(i);
        }
        return out;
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

    @Override
    public void close() {
        try {
            session.close();
        } catch (Exception ignored) {
        }
    }
}
