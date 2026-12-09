package com.miqu.android.recitation.data.search;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;

public class OnnxHelper implements AutoCloseable {

    private final OrtEnvironment env;
    private final OrtSession session;

    public OnnxHelper(Context context) throws Exception {
        env = OrtEnvironment.getEnvironment();
        byte[] modelBytes = loadModelFromAssets(context, "model/minilm.onnx");
        session = env.createSession(modelBytes, new OrtSession.SessionOptions());
    }

    private byte[] loadModelFromAssets(Context context, String filename) throws Exception {
        try (InputStream is = context.getAssets().open(filename);
             ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] data = new byte[8192];
            int nRead;
            while ((nRead = is.read(data, 0, data.length)) != -1) {
                buffer.write(data, 0, nRead);
            }
            return buffer.toByteArray();
        }
    }

    public float[] getSentenceEmbedding(int[] inputIds) throws OrtException {
        long[] shape = new long[]{1, inputIds.length};
        long[] inputIdsLong = new long[inputIds.length];
        long[] attentionMask = new long[inputIds.length];
        for (int i = 0; i < inputIds.length; i++) {
            inputIdsLong[i] = inputIds[i];
            attentionMask[i] = inputIds[i] > 0 ? 1L : 0L;
        }

        try (OnnxTensor inputTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(inputIdsLong), shape);
             OnnxTensor maskTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(attentionMask), shape)) {
            Map<String, OnnxTensor> inputs = new HashMap<>();
            inputs.put("input_ids", inputTensor);
            inputs.put("attention_mask", maskTensor);

            try (OrtSession.Result result = session.run(inputs)) {
                float[][][] output = (float[][][]) result.get(0).getValue();
                return output[0][0];
            }
        }
    }

    public static float cosineSimilarity(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return 0f;
        float dot = 0f;
        float normA = 0f;
        float normB = 0f;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        double denom = Math.sqrt(normA) * Math.sqrt(normB);
        return denom > 0.0 ? (float) (dot / denom) : 0f;
    }

    @Override
    public void close() {
        try {
            session.close();
        } catch (Exception ignored) {
        }
    }
}
