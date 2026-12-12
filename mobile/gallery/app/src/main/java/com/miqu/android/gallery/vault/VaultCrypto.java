package com.miqu.android.gallery.vault;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Envelope AES-256-CTR encryption for Vault files:
 * - A 256-bit Data Encryption Key (DEK) is generated randomly and wrapped using
 *   an AndroidKeyStore AES-256-GCM master key (hardware-backed).
 * - The unwrapped DEK is cached in memory so media encryption/decryption runs
 *   at full CPU speed with zero per-chunk Keystore Binder IPC overhead.
 * - File format: [4-byte magic "MQV2"][16-byte IV][AES-CTR ciphertext].
 */
public final class VaultCrypto {

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String MASTER_KEY_ALIAS = "miqu_vault_master_gcm_key";
    private static final String LEGACY_KEY_ALIAS = "miqu_vault_aes_key";
    private static final String PREFS_NAME = "vault_crypto_prefs";
    private static final String PREF_WRAPPED_DEK = "wrapped_dek_v1";
    private static final String PREF_WRAP_IV = "wrap_iv_v1";

    private static final String DATA_TRANSFORMATION = "AES/CTR/NoPadding";
    private static final String WRAP_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final byte[] MAGIC = new byte[]{'M', 'Q', 'V', '2'};
    private static final byte[] MAGIC_V1 = new byte[]{'M', 'Q', 'V', '1'};
    private static final int IV_LENGTH = 16;
    private static final int BUFFER_SIZE = 65536;
    public static final int HEADER_LENGTH = MAGIC.length + IV_LENGTH;

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static volatile SecretKey cachedDek;

    private VaultCrypto() {}

    private static synchronized SecretKey getOrCreateMasterKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
        keyStore.load(null);
        if (!keyStore.containsAlias(MASTER_KEY_ALIAS)) {
            KeyGenerator keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
            keyGenerator.init(new KeyGenParameterSpec.Builder(
                    MASTER_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            keyGenerator.generateKey();
        }
        return (SecretKey) keyStore.getKey(MASTER_KEY_ALIAS, null);
    }

    public static SecretKey getDataKey(Context context) throws Exception {
        SecretKey existing = cachedDek;
        if (existing != null) return existing;

        synchronized (VaultCrypto.class) {
            if (cachedDek != null) return cachedDek;

            Context appCtx = context.getApplicationContext();
            SharedPreferences prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String wrappedB64 = prefs.getString(PREF_WRAPPED_DEK, null);
            String ivB64 = prefs.getString(PREF_WRAP_IV, null);

            SecretKey masterKey = getOrCreateMasterKey();
            byte[] rawDek;
            if (wrappedB64 != null && ivB64 != null) {
                byte[] wrapped = Base64.decode(wrappedB64, Base64.NO_WRAP);
                byte[] wrapIv = Base64.decode(ivB64, Base64.NO_WRAP);
                Cipher unwrapCipher = Cipher.getInstance(WRAP_TRANSFORMATION);
                unwrapCipher.init(Cipher.DECRYPT_MODE, masterKey, new GCMParameterSpec(128, wrapIv));
                rawDek = unwrapCipher.doFinal(wrapped);
            } else {
                rawDek = new byte[32];
                SECURE_RANDOM.nextBytes(rawDek);
                Cipher wrapCipher = Cipher.getInstance(WRAP_TRANSFORMATION);
                wrapCipher.init(Cipher.ENCRYPT_MODE, masterKey);
                byte[] wrapped = wrapCipher.doFinal(rawDek);
                byte[] wrapIv = wrapCipher.getIV();
                prefs.edit()
                        .putString(PREF_WRAPPED_DEK, Base64.encodeToString(wrapped, Base64.NO_WRAP))
                        .putString(PREF_WRAP_IV, Base64.encodeToString(wrapIv, Base64.NO_WRAP))
                        .apply();
            }

            cachedDek = new SecretKeySpec(rawDek, "AES");
            return cachedDek;
        }
    }

    public static void encryptToFile(Context context, InputStream in, File destFile) throws Exception {
        SecretKey dek = getDataKey(context);
        byte[] iv = new byte[IV_LENGTH];
        SECURE_RANDOM.nextBytes(iv);

        Cipher cipher = Cipher.getInstance(DATA_TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, dek, new IvParameterSpec(iv));

        try (BufferedOutputStream fos = new BufferedOutputStream(new FileOutputStream(destFile), BUFFER_SIZE)) {
            fos.write(MAGIC);
            fos.write(iv);
            try (CipherOutputStream cos = new CipherOutputStream(fos, cipher)) {
                byte[] buf = new byte[BUFFER_SIZE];
                int len;
                while ((len = in.read(buf)) > 0) {
                    cos.write(buf, 0, len);
                }
                cos.flush();
            }
        }
    }

    private static SecretKey getLegacyV1Key() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
        keyStore.load(null);
        return (SecretKey) keyStore.getKey(LEGACY_KEY_ALIAS, null);
    }

    private static boolean matchesMagic(byte[] header, byte[] magic) {
        for (int i = 0; i < magic.length; i++) {
            if (header[i] != magic[i]) return false;
        }
        return true;
    }

    public static InputStream openDecryptedStream(Context context, File srcFile) throws Exception {
        BufferedInputStream fis = new BufferedInputStream(new FileInputStream(srcFile), BUFFER_SIZE);
        try {
            byte[] header = new byte[HEADER_LENGTH];
            int totalRead = 0;
            while (totalRead < HEADER_LENGTH) {
                int r = fis.read(header, totalRead, HEADER_LENGTH - totalRead);
                if (r == -1) throw new EOFException("Truncated vault file: " + srcFile.getName());
                totalRead += r;
            }
            SecretKey key;
            if (matchesMagic(header, MAGIC)) {
                key = getDataKey(context);
            } else if (matchesMagic(header, MAGIC_V1)) {
                key = getLegacyV1Key();
            } else {
                throw new IOException("Invalid vault file header");
            }
            byte[] iv = Arrays.copyOfRange(header, MAGIC.length, HEADER_LENGTH);
            Cipher cipher = Cipher.getInstance(DATA_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(iv));
            return new BufferedInputStream(new CipherInputStream(fis, cipher), BUFFER_SIZE);
        } catch (Exception e) {
            try { fis.close(); } catch (IOException ignored) {}
            throw e;
        }
    }

    /**
     * Random-access AES-256-CTR decryptor for ExoPlayer and MediaDataSource.
     */
    public static final class RandomAccessDecryptor implements Closeable {
        private final RandomAccessFile raf;
        private final SecretKey dek;
        private final byte[] baseIv;
        private final long plaintextLength;
        private Cipher cipher;
        private long currentPos = -1L;

        public RandomAccessDecryptor(Context context, File file) throws Exception {
            this.raf = new RandomAccessFile(file, "r");
            try {
                byte[] header = new byte[HEADER_LENGTH];
                raf.readFully(header);
                SecretKey key;
                if (matchesMagic(header, MAGIC)) {
                    key = getDataKey(context);
                } else if (matchesMagic(header, MAGIC_V1)) {
                    key = getLegacyV1Key();
                } else {
                    throw new IOException("Invalid vault file header");
                }
                this.baseIv = Arrays.copyOfRange(header, MAGIC.length, HEADER_LENGTH);
                this.plaintextLength = Math.max(0L, raf.length() - HEADER_LENGTH);
                this.dek = key;
            } catch (Exception e) {
                try { raf.close(); } catch (IOException ignored) {}
                throw e;
            }
        }

        public long length() {
            return plaintextLength;
        }

        public synchronized int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
            if (position < 0) return -1;
            if (position >= plaintextLength) return -1;
            if (length <= 0) return 0;

            int toRead = (int) Math.min(length, plaintextLength - position);
            try {
                if (cipher == null || currentPos != position) {
                    seekInternal(position);
                }
                byte[] encBuf = new byte[toRead];
                raf.readFully(encBuf);
                byte[] dec = cipher.update(encBuf);
                if (dec == null || dec.length == 0) return 0;
                int copied = Math.min(toRead, dec.length);
                System.arraycopy(dec, 0, buffer, offset, copied);
                currentPos = position + copied;
                return copied;
            } catch (Exception e) {
                throw new IOException("Vault decrypt error", e);
            }
        }

        private void seekInternal(long position) throws Exception {
            long blockIndex = position / 16L;
            int blockOffset = (int) (position % 16L);
            byte[] seekIv = addCounter(baseIv, blockIndex);

            cipher = Cipher.getInstance(DATA_TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, dek, new IvParameterSpec(seekIv));
            raf.seek(HEADER_LENGTH + blockIndex * 16L);

            if (blockOffset > 0) {
                byte[] skipEnc = new byte[blockOffset];
                raf.readFully(skipEnc);
                cipher.update(skipEnc);
            }
            currentPos = position;
        }

        private static byte[] addCounter(byte[] iv, long blocks) {
            byte[] result = Arrays.copyOf(iv, iv.length);
            long carry = blocks;
            for (int i = result.length - 1; i >= 0 && carry > 0; i--) {
                long sum = (result[i] & 0xFFL) + (carry & 0xFFL);
                result[i] = (byte) (sum & 0xFFL);
                carry = (carry >>> 8) + (sum >>> 8);
            }
            return result;
        }

        @Override
        public synchronized void close() throws IOException {
            raf.close();
        }
    }
}
