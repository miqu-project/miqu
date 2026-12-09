package com.miqu.android.recitation.data.search;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Compact flat int8 QEMB v1 vector index loaded from assets/embeddings/*.bin.
 */
public class VectorIndex {

    public static class Match {
        public final int verseId;
        public final float score;

        public Match(int verseId, float score) {
            this.verseId = verseId;
            this.score = score;
        }
    }

    private final int count;
    private final int dim;
    private final int[] ids;
    private final float[] scales;
    private final byte[] vectors;

    private VectorIndex(int count, int dim, int[] ids, float[] scales, byte[] vectors) {
        this.count = count;
        this.dim = dim;
        this.ids = ids;
        this.scales = scales;
        this.vectors = vectors;
    }

    public static VectorIndex loadFromAsset(Context context, String assetPath) throws IOException {
        try (InputStream raw = context.getAssets().open(assetPath);
             BufferedInputStream bis = new BufferedInputStream(raw, 32768)) {
            byte[] headerBytes = readExact(bis, 16);
            ByteBuffer hb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN);
            if (hb.get() != 'Q' || hb.get() != 'E' || hb.get() != 'M' || hb.get() != 'B') {
                throw new IOException("Invalid QEMB magic in " + assetPath);
            }
            int version = hb.getInt();
            if (version != 1) {
                throw new IOException("Unsupported QEMB version " + version);
            }
            int count = hb.getInt();
            int dim = hb.getInt();

            int[] ids = new int[count];
            ByteBuffer idBuf = ByteBuffer.wrap(readExact(bis, count * 4)).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < count; i++) {
                ids[i] = idBuf.getInt();
            }

            float[] scales = new float[count];
            ByteBuffer scaleBuf = ByteBuffer.wrap(readExact(bis, count * 4)).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < count; i++) {
                scales[i] = scaleBuf.getFloat();
            }

            byte[] vectors = readExact(bis, count * dim);
            return new VectorIndex(count, dim, ids, scales, vectors);
        }
    }

    private static byte[] readExact(InputStream is, int len) throws IOException {
        byte[] buf = new byte[len];
        int off = 0;
        while (off < len) {
            int n = is.read(buf, off, len - off);
            if (n < 0) {
                throw new IOException("Unexpected EOF reading QEMB index (" + off + "/" + len + ")");
            }
            off += n;
        }
        return buf;
    }

    public List<Match> search(float[] queryVec, int topK, float minScore) {
        if (queryVec == null || queryVec.length < dim) return Collections.emptyList();
        PriorityQueue<Match> heap = new PriorityQueue<>(topK + 1, Comparator.comparingDouble(m -> m.score));

        for (int i = 0; i < count; i++) {
            int off = i * dim;
            float dot = 0f;
            for (int d = 0; d < dim; d++) {
                dot += queryVec[d] * vectors[off + d];
            }
            float sim = dot * scales[i];
            if (sim < minScore) continue;
            if (heap.size() < topK) {
                heap.add(new Match(ids[i], sim));
            } else if (sim > heap.peek().score) {
                heap.poll();
                heap.add(new Match(ids[i], sim));
            }
        }

        List<Match> out = new ArrayList<>(heap);
        out.sort((a, b) -> Float.compare(b.score, a.score));
        return out;
    }
}
