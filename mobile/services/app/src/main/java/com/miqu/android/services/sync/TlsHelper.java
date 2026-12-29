package com.miqu.android.services.sync;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.Predicate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import javax.security.auth.x500.X500Principal;

final class TlsHelper {

    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String IDENTITY_ALIAS = "miqusync_device_identity_v1";

    final SSLContext serverContext;
    final String certFingerprintHex;

    private TlsHelper(SSLContext serverContext, String certFingerprintHex) {
        this.serverContext = serverContext;
        this.certFingerprintHex = certFingerprintHex;
    }

    static final class PersistentIdentity {
        final PrivateKey privateKey;
        final X509Certificate certificate;
        final String certFingerprintHex;
        final String certDerBase64;
        final String deviceId;
        final KeyManagerFactory keyManagerFactory;

        PersistentIdentity(PrivateKey privateKey, X509Certificate certificate,
                           String certFingerprintHex, String certDerBase64,
                           String deviceId, KeyManagerFactory keyManagerFactory) {
            this.privateKey = privateKey;
            this.certificate = certificate;
            this.certFingerprintHex = certFingerprintHex;
            this.certDerBase64 = certDerBase64;
            this.deviceId = deviceId;
            this.keyManagerFactory = keyManagerFactory;
        }

        String signTranscriptBase64(String transcript) throws Exception {
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initSign(privateKey);
            sig.update(transcript.getBytes(StandardCharsets.UTF_8));
            byte[] derSig = sig.sign();
            return Base64.encodeToString(derSig, Base64.NO_WRAP);
        }

        SSLContext createTrustedServerContext(Predicate<String> isTrustedFp) throws Exception {
            TrustManager[] tm = new TrustManager[]{
                    new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(X509Certificate[] chain, String authType)
                                throws CertificateException {
                            verifyPeerChain(chain, isTrustedFp);
                        }

                        @Override
                        public void checkServerTrusted(X509Certificate[] chain, String authType)
                                throws CertificateException {
                            verifyPeerChain(chain, isTrustedFp);
                        }

                        @Override
                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }
                    }
            };
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(keyManagerFactory.getKeyManagers(), tm, new SecureRandom());
            return ctx;
        }

        SSLServerSocket createTrustedServerSocket(int port, Predicate<String> isTrustedFp) throws Exception {
            SSLContext ctx = createTrustedServerContext(isTrustedFp);
            SSLServerSocketFactory ssf = ctx.getServerSocketFactory();
            SSLServerSocket server = (SSLServerSocket) ssf.createServerSocket(port);
            server.setNeedClientAuth(true); // Strict mTLS: reject unpaired peers during TLS handshake
            return server;
        }

        SSLSocket connectTrusted(String ip, int port, int connectTimeoutMs, int soTimeoutMs,
                                 String expectedFp, Predicate<String> isTrustedFp) throws Exception {
            String normalizedExpected = expectedFp != null ? expectedFp.toLowerCase(Locale.ROOT) : "";
            Predicate<String> checker = !normalizedExpected.isEmpty()
                    ? fp -> normalizedExpected.equalsIgnoreCase(fp)
                    : isTrustedFp;

            TrustManager[] tm = new TrustManager[]{
                    new X509TrustManager() {
                        @Override
                        public void checkClientTrusted(X509Certificate[] chain, String authType)
                                throws CertificateException {
                            verifyPeerChain(chain, checker);
                        }

                        @Override
                        public void checkServerTrusted(X509Certificate[] chain, String authType)
                                throws CertificateException {
                            verifyPeerChain(chain, checker);
                        }

                        @Override
                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }
                    }
            };

            SSLContext clientCtx = SSLContext.getInstance("TLS");
            clientCtx.init(keyManagerFactory.getKeyManagers(), tm, new SecureRandom());

            SSLSocket sock = (SSLSocket) clientCtx.getSocketFactory().createSocket();
            try {
                sock.connect(new InetSocketAddress(ip, port), connectTimeoutMs);
                sock.setSoTimeout(soTimeoutMs);
                sock.startHandshake();
                return sock;
            } catch (Exception e) {
                try { sock.close(); } catch (Exception ignored) {}
                throw e;
            }
        }
    }

    static PersistentIdentity loadOrCreatePersistentIdentity() throws Exception {
        KeyStore ks = KeyStore.getInstance(ANDROID_KEYSTORE);
        ks.load(null);

        if (!ks.containsAlias(IDENTITY_ALIAS)) {
            long now = System.currentTimeMillis();
            Date notBefore = new Date(now - 86400_000L);
            Date notAfter = new Date(now + 10L * 365L * 86400_000L);
            BigInteger serial = new BigInteger(63, new SecureRandom()).add(BigInteger.ONE);

            KeyPairGenerator kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE);
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    IDENTITY_ALIAS,
                    KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384,
                            KeyProperties.DIGEST_SHA512, KeyProperties.DIGEST_NONE)
                    .setCertificateSubject(new X500Principal("CN=MiquSync"))
                    .setCertificateSerialNumber(serial)
                    .setCertificateNotBefore(notBefore)
                    .setCertificateNotAfter(notAfter)
                    .build();
            kpg.initialize(spec);
            kpg.generateKeyPair();
        }

        PrivateKey priv = (PrivateKey) ks.getKey(IDENTITY_ALIAS, null);
        X509Certificate cert = (X509Certificate) ks.getCertificate(IDENTITY_ALIAS);
        if (priv == null || cert == null) {
            throw new IllegalStateException("Failed to load AndroidKeyStore identity");
        }

        byte[] der = cert.getEncoded();
        String fp = sha256Hex(der);
        String b64 = Base64.encodeToString(der, Base64.NO_WRAP);
        String devId = "dev_" + (fp.length() >= 12 ? fp.substring(0, 12) : fp);

        // KeyManagerFactory initialized directly with AndroidKeyStore (no raw key extraction)
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, null);

        return new PersistentIdentity(priv, cert, fp, b64, devId, kmf);
    }

    static TlsHelper createEphemeral() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"), new SecureRandom());
        KeyPair kp = kpg.generateKeyPair();

        byte[] certDer = buildSelfSignedX509(kp);
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certDer));
        String fp = sha256Hex(cert.getEncoded());

        char[] pass = "miqusync".toCharArray();
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        ks.setKeyEntry("miqusync", kp.getPrivate(), pass, new Certificate[]{cert});

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pass);

        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, new SecureRandom());
        return new TlsHelper(ctx, fp);
    }

    SSLServerSocket createServerSocket(int port) throws Exception {
        SSLServerSocketFactory ssf = serverContext.getServerSocketFactory();
        return (SSLServerSocket) ssf.createServerSocket(port);
    }

    static SSLSocket connectTlsNearby(String ip, int port, int connectTimeoutMs, int soTimeoutMs, String expectedCertFp)
            throws Exception {
        // Fail closed on missing cert fingerprint!
        if (expectedCertFp == null || expectedCertFp.isEmpty()) {
            throw new CertificateException("Missing expected peer certificate fingerprint");
        }
        String normExpected = expectedCertFp.toLowerCase(Locale.ROOT);
        TrustManager[] tm = new TrustManager[]{
                new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {}

                    @Override
                    public void checkServerTrusted(X509Certificate[] chain, String authType)
                            throws CertificateException {
                        verifyPeerChain(chain, fp -> normExpected.equalsIgnoreCase(fp));
                    }

                    @Override
                    public X509Certificate[] getAcceptedIssuers() {
                        return new X509Certificate[0];
                    }
                }
        };

        SSLContext clientCtx = SSLContext.getInstance("TLS");
        clientCtx.init(null, tm, new SecureRandom());

        SSLSocket sock = (SSLSocket) clientCtx.getSocketFactory().createSocket();
        try {
            sock.connect(new InetSocketAddress(ip, port), connectTimeoutMs);
            sock.setSoTimeout(soTimeoutMs);
            sock.startHandshake();
            return sock;
        } catch (Exception e) {
            try { sock.close(); } catch (Exception ignored) {}
            throw e;
        }
    }

    static String verifyCertAndSignature(String certDerB64, String transcript, String sigB64) throws Exception {
        byte[] certDer = Base64.decode(certDerB64, Base64.DEFAULT);
        byte[] sigBytes = Base64.decode(sigB64, Base64.DEFAULT);
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certDer));
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initVerify(cert.getPublicKey());
        sig.update(transcript.getBytes(StandardCharsets.UTF_8));
        if (!sig.verify(sigBytes)) {
            throw new SecurityException("Peer signature verification failed");
        }
        return sha256Hex(cert.getEncoded());
    }

    static String parseCertFingerprintHex(String certDerB64) throws Exception {
        byte[] certDer = Base64.decode(certDerB64, Base64.DEFAULT);
        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(certDer));
        return sha256Hex(cert.getEncoded());
    }

    static String extractPeerCertFingerprint(SSLSocket sock) throws Exception {
        Certificate[] certs = sock.getSession().getPeerCertificates();
        if (certs == null || certs.length == 0) {
            throw new CertificateException("No peer certificate");
        }
        return sha256Hex(certs[0].getEncoded());
    }

    private static void verifyPeerChain(X509Certificate[] chain, Predicate<String> checker)
            throws CertificateException {
        if (chain == null || chain.length == 0) {
            throw new CertificateException("Empty peer certificate chain");
        }
        try {
            String actual = sha256Hex(chain[0].getEncoded());
            if (checker == null || !checker.test(actual)) {
                throw new CertificateException("TLS peer certificate not trusted");
            }
        } catch (CertificateException e) {
            throw e;
        } catch (Exception e) {
            throw new CertificateException("Failed to verify certificate fingerprint", e);
        }
    }

    static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        return toHex(digest);
    }

    static String toHex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static byte[] buildSelfSignedX509(KeyPair kp) throws Exception {
        byte[] algId = derTag(0x30, new byte[]{
                0x06, 0x08, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x04, 0x03, 0x02
        });

        byte[] cnBytes = "MiquSync".getBytes(StandardCharsets.UTF_8);
        byte[] attrTypeAndValue = derTag(0x30, concat(
                new byte[]{0x06, 0x03, 0x55, 0x04, 0x03},
                derTag(0x0C, cnBytes)
        ));
        byte[] rdn = derTag(0x31, attrTypeAndValue);
        byte[] name = derTag(0x30, rdn);

        long now = System.currentTimeMillis();
        byte[] validity = derTag(0x30, concat(
                derUtcTime(new Date(now - 86400_000L)),
                derUtcTime(new Date(now + 30L * 86400_000L))
        ));

        byte[] serialBytes = BigInteger.valueOf(Math.abs(new SecureRandom().nextLong()) | 1L).toByteArray();
        byte[] version = new byte[]{(byte) 0xA0, 0x03, 0x02, 0x01, 0x02};

        byte[] tbs = derTag(0x30, concat(
                version,
                derTag(0x02, serialBytes),
                algId,
                name,
                validity,
                name,
                kp.getPublic().getEncoded()
        ));

        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initSign(kp.getPrivate());
        sig.update(tbs);
        byte[] sigBytes = sig.sign();

        byte[] bitString = new byte[1 + sigBytes.length];
        bitString[0] = 0x00;
        System.arraycopy(sigBytes, 0, bitString, 1, sigBytes.length);

        return derTag(0x30, concat(tbs, algId, derTag(0x03, bitString)));
    }

    private static byte[] derUtcTime(Date date) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return derTag(0x17, fmt.format(date).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] derTag(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = content.length;
        if (len < 128) {
            out.write(len);
        } else {
            byte[] lenBytes = BigInteger.valueOf(len).toByteArray();
            int start = (lenBytes[0] == 0) ? 1 : 0;
            int count = lenBytes.length - start;
            out.write(0x80 | count);
            out.write(lenBytes, start, count);
        }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.write(p, 0, p.length);
        }
        return out.toByteArray();
    }
}
