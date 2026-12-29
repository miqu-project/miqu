package com.miqu.android.recitation.data.search;

import android.content.Context;

import com.miqu.android.services.client.MiquServicesClient;

/**
 * Delegates MiniLM semantic embeddings to the shared ONNX Runtime service hosted in Miqu Services.
 */
public class MiniLMEmbedder implements AutoCloseable {
    private static final long EMBED_TIMEOUT_MS = 10_000L;
    private final MiquServicesClient.EmbeddingConnection conn;

    public MiniLMEmbedder(Context context) {
        if (!MiquServicesClient.isInstalled(context)) {
            throw new IllegalStateException(MiquServicesClient.MSG_INSTALL_REQUIRED);
        }
        this.conn = new MiquServicesClient.EmbeddingConnection(context);
        this.conn.bind();
    }

    public synchronized float[] embedQuery(String query) throws Exception {
        float[] vec = conn.embedBlocking(query == null ? "" : query.trim(), EMBED_TIMEOUT_MS);
        if (vec == null || vec.length == 0) {
            throw new IllegalStateException("Miqu Services returned empty embedding");
        }
        return vec;
    }

    @Override
    public void close() {
        conn.close();
    }
}
