package com.miqu.android.gallery.vault;

import android.content.Context;
import android.media.MediaDataSource;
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

/**
 * Glide ModelLoader that provides random-access decrypted MediaDataSource for vaulted video thumbnails.
 */
public class VaultVideoModelLoader implements ModelLoader<Uri, MediaDataSource> {

    private final Context appContext;

    public VaultVideoModelLoader(Context context) {
        this.appContext = context.getApplicationContext();
    }

    @Nullable
    @Override
    public LoadData<MediaDataSource> buildLoadData(
            @NonNull Uri uri, int width, int height, @NonNull Options options) {
        return new LoadData<>(new ObjectKey(uri), new VaultMediaDataSourceFetcher(appContext, uri));
    }

    @Override
    public boolean handles(@NonNull Uri uri) {
        return VaultManager.isVaultVideoUri(uri);
    }

    public static class Factory implements ModelLoaderFactory<Uri, MediaDataSource> {
        private final Context appContext;

        public Factory(Context context) {
            this.appContext = context.getApplicationContext();
        }

        @NonNull
        @Override
        public ModelLoader<Uri, MediaDataSource> build(@NonNull MultiModelLoaderFactory multiFactory) {
            return new VaultVideoModelLoader(appContext);
        }

        @Override
        public void teardown() {}
    }

    private static final class VaultMediaDataSourceFetcher implements DataFetcher<MediaDataSource> {
        private final Context appContext;
        private final Uri uri;
        private VaultCrypto.RandomAccessDecryptor decryptor;

        VaultMediaDataSourceFetcher(Context appContext, Uri uri) {
            this.appContext = appContext;
            this.uri = uri;
        }

        @Override
        public void loadData(@NonNull Priority priority, @NonNull DataCallback<? super MediaDataSource> callback) {
            String path = uri.getPath();
            if (path == null) {
                callback.onLoadFailed(new IllegalArgumentException("Empty vault video URI path"));
                return;
            }
            try {
                decryptor = new VaultCrypto.RandomAccessDecryptor(appContext, new File(path));
                final VaultCrypto.RandomAccessDecryptor ref = decryptor;
                MediaDataSource dataSource = new MediaDataSource() {
                    @Override
                    public int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
                        return ref.readAt(position, buffer, offset, size);
                    }

                    @Override
                    public long getSize() {
                        return ref.length();
                    }

                    @Override
                    public void close() throws IOException {
                        ref.close();
                    }
                };
                callback.onDataReady(dataSource);
            } catch (Exception e) {
                callback.onLoadFailed(e);
            }
        }

        @Override
        public void cleanup() {
            if (decryptor != null) {
                try { decryptor.close(); } catch (IOException ignored) {}
                decryptor = null;
            }
        }

        @Override
        public void cancel() {}

        @NonNull
        @Override
        public Class<MediaDataSource> getDataClass() {
            return MediaDataSource.class;
        }

        @NonNull
        @Override
        public DataSource getDataSource() {
            return DataSource.LOCAL;
        }
    }
}
