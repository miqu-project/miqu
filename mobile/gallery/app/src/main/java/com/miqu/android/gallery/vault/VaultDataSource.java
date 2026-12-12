package com.miqu.android.gallery.vault;

import android.content.Context;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;

import java.io.File;
import java.io.IOException;

/**
 * Media3 DataSource that decrypts AES-256-CTR vaulted videos on the fly with seeking support.
 */
@OptIn(markerClass = UnstableApi.class)
public class VaultDataSource extends BaseDataSource {

    private final Context appContext;
    @Nullable
    private VaultCrypto.RandomAccessDecryptor decryptor;
    @Nullable
    private Uri uri;
    private long position;
    private long bytesRemaining;
    private boolean opened;

    public VaultDataSource(Context context) {
        super(false);
        this.appContext = context.getApplicationContext();
    }

    @Override
    public long open(@NonNull DataSpec dataSpec) throws IOException {
        uri = dataSpec.uri;
        String path = uri.getPath();
        if (path == null) {
            throw new IOException("Empty vault URI path");
        }
        transferInitializing(dataSpec);
        try {
            decryptor = new VaultCrypto.RandomAccessDecryptor(appContext, new File(path));
        } catch (Exception e) {
            throw new IOException("Failed to open encrypted vault video", e);
        }

        long totalLength = decryptor.length();
        position = dataSpec.position;
        if (position > totalLength) {
            close();
            throw new IOException("Position past end of vault file");
        }
        bytesRemaining = dataSpec.length != C.LENGTH_UNSET
                ? Math.min(dataSpec.length, totalLength - position)
                : (totalLength - position);
        opened = true;
        transferStarted(dataSpec);
        return bytesRemaining;
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (bytesRemaining == 0) return C.RESULT_END_OF_INPUT;
        if (decryptor == null) return C.RESULT_END_OF_INPUT;

        int toRead = (int) Math.min(length, bytesRemaining);
        int read = decryptor.readAt(position, buffer, offset, toRead);
        if (read <= 0) {
            return C.RESULT_END_OF_INPUT;
        }
        position += read;
        bytesRemaining -= read;
        bytesTransferred(read);
        return read;
    }

    @Nullable
    @Override
    public Uri getUri() {
        return uri;
    }

    @Override
    public void close() throws IOException {
        uri = null;
        try {
            if (decryptor != null) {
                decryptor.close();
            }
        } finally {
            decryptor = null;
            if (opened) {
                opened = false;
                transferEnded();
            }
        }
    }

    public static final class Factory implements DataSource.Factory {
        private final Context appContext;

        public Factory(Context context) {
            this.appContext = context.getApplicationContext();
        }

        @NonNull
        @Override
        public DataSource createDataSource() {
            return new VaultDataSource(appContext);
        }
    }
}
