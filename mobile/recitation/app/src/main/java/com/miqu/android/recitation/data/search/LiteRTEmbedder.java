package com.miqu.android.recitation.data.search;

import android.content.Context;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.TensorBuffer;
import com.sentencepiece.SentencePieceProcessor;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * On-device EmbeddingGemma-300M embedder using Google AI Edge LiteRT and SentencePiece4J.
 */
public class LiteRTEmbedder implements AutoCloseable {

    public static final int SEQ_LEN = 256;
    public static final int MRL_DIM = 256;
    private static final String SIGNATURE_NAME = "embed_256";
    private static final String MODEL_ASSET = "model/embeddinggemma-300M_seq256_mixed-precision.tflite";
    private static final String SP_ASSET = "model/sentencepiece.model";
    private static final int BOS_ID = 2;
    private static final int EOS_ID = 1;
    private static final int PAD_ID = 0;

    private final CompiledModel model;
    private final List<TensorBuffer> inputBuffers;
    private final List<TensorBuffer> outputBuffers;
    private final SentencePieceProcessor sp;

    public LiteRTEmbedder(Context context) throws Exception {
        CompiledModel.Options options = new CompiledModel.Options(Accelerator.CPU);
        options.setCpuOptions(new CompiledModel.CpuOptions(4, null, null));
        model = CompiledModel.Companion.create(context.getAssets(), MODEL_ASSET, options);
        inputBuffers = model.createInputBuffers(SIGNATURE_NAME);
        outputBuffers = model.createOutputBuffers(SIGNATURE_NAME);

        File spFile = ensureAssetCopied(context, SP_ASSET, "sentencepiece.model");
        sp = new SentencePieceProcessor(spFile.toPath());
    }

    private File ensureAssetCopied(Context context, String assetPath, String destName) throws IOException {
        File outFile = new File(context.getFilesDir(), destName);
        if (outFile.exists() && outFile.length() > 0) {
            return outFile;
        }
        try (InputStream is = context.getAssets().open(assetPath);
             FileOutputStream fos = new FileOutputStream(outFile)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) != -1) {
                fos.write(buf, 0, n);
            }
        }
        return outFile;
    }

    public float[] embedQuery(String query) throws Exception {
        return embed("task: search query | text: " + (query == null ? "" : query.trim()));
    }

    public float[] embedDocument(String text) throws Exception {
        return embed("task: search result | text: " + (text == null ? "" : text.trim()));
    }

    private synchronized float[] embed(String prefixedText) throws Exception {
        List<Integer> tokens = sp.encode(prefixedText);
        int[] inputIds = new int[SEQ_LEN];
        int pos = 0;
        inputIds[pos++] = BOS_ID;
        int limit = Math.min(tokens.size(), SEQ_LEN - 2);
        for (int i = 0; i < limit; i++) {
            inputIds[pos++] = tokens.get(i);
        }
        inputIds[pos++] = EOS_ID;
        while (pos < SEQ_LEN) {
            inputIds[pos++] = PAD_ID;
        }

        inputBuffers.get(0).writeInt(inputIds);
        model.run(inputBuffers, outputBuffers, SIGNATURE_NAME);
        float[] full = outputBuffers.get(0).readFloat();

        float[] out = new float[MRL_DIM];
        double sumSq = 0.0;
        for (int i = 0; i < MRL_DIM; i++) {
            float v = full[i];
            out[i] = v;
            sumSq += (double) v * v;
        }
        float invNorm = sumSq > 1e-12 ? (float) (1.0 / Math.sqrt(sumSq)) : 1f;
        for (int i = 0; i < MRL_DIM; i++) {
            out[i] *= invNorm;
        }
        return out;
    }

    @Override
    public void close() {
        try {
            for (TensorBuffer b : inputBuffers) b.close();
            for (TensorBuffer b : outputBuffers) b.close();
            model.close();
        } catch (Exception ignored) {
        }
    }
}
