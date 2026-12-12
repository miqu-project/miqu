package com.miqu.android.gallery.vault;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.bumptech.glide.signature.ObjectKey;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/**
 * Glide ModelLoader that decrypts vaulted image files on the fly in memory.
 */
public class VaultStreamModelLoader implements ModelLoader<Uri, InputStream> {

    private final Context appContext;

    public VaultStreamModelLoader(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @Nullable
    @Override
    public LoadData<InputStream> buildLoadData(
            @NonNull Uri uri, int width, int height, @NonNull Options options) {
        return new LoadData<>(new ObjectKey(uri), new VaultStreamFetcher(appContext, uri));
    }

    @Override
    public boolean handles(@NonNull Uri uri) {
        return VaultManager.isVaultUri(uri) && !VaultManager.isVaultVideoUri(uri);
    }

    public static class Factory implements ModelLoaderFactory<Uri, InputStream> {
        private final Context appContext;

        public Factory(Context context) {
            this.appContext = context.getApplicationContext();
        }

        @NonNull
        @Override
        public ModelLoader<Uri, InputStream> build(@NonNull MultiModelLoaderFactory multiFactory) {
            return new VaultStreamModelLoader(appContext);
        }

        @Override
        public void teardown() {}
    }

    private static final class VaultStreamFetcher implements DataFetcher<InputStream> {
        private final Context appContext;
        private final Uri uri;
        private InputStream stream;

        VaultStreamFetcher(Context appContext, Uri uri) {
            this.appContext = appContext;
            this.uri = uri;
        }

        @Override
        public void loadData(@NonNull Priority priority, @NonNull DataCallback<? super InputStream> callback) {
            String path = uri.getPath();
            if (path == null) {
                callback.onLoadFailed(new IllegalArgumentException("Empty vault URI path"));
                return;
            }
            try {
                stream = VaultCrypto.openDecryptedStream(appContext, new File(path));
                callback.onDataReady(stream);
            } catch (Exception e) {
                callback.onLoadFailed(e);
            }
        }

        @Override
        public void cleanup() {
            if (stream != null) {
                try { stream.close(); } catch (IOException ignored) {}
                stream = null;
            }
        }

        @Override
        public void cancel() {}

        @NonNull
        @Override
        public Class<InputStream> getDataClass() {
            return InputStream.class;
        }

        @NonNull
        @Override
        public DataSource getDataSource() {
            return DataSource.LOCAL;
        }
    }
}
