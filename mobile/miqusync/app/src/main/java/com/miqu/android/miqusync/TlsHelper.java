package com.miqu.android.miqusync;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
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

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

final class TlsHelper {

    final SSLContext serverContext;
    final String certFingerprintHex;

    private TlsHelper(SSLContext serverContext, String certFingerprintHex) {
        this.serverContext = serverContext;
        this.certFingerprintHex = certFingerprintHex;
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

    static SSLSocket connectTls(String ip, int port, int connectTimeoutMs, int soTimeoutMs, String expectedCertFp)
            throws Exception {
        TrustManager[] tm = new TrustManager[]{
                new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {}

                    @Override
                    public void checkServerTrusted(X509Certificate[] chain, String authType)
                            throws CertificateException {
                        if (expectedCertFp == null || expectedCertFp.isEmpty()) {
                            return;
                        }
                        if (chain == null || chain.length == 0) {
                            throw new CertificateException("Empty peer certificate chain");
                        }
                        try {
                            String actual = sha256Hex(chain[0].getEncoded());
                            if (!expectedCertFp.equalsIgnoreCase(actual)) {
                                throw new CertificateException("TLS certificate fingerprint mismatch");
                            }
                        } catch (CertificateException e) {
                            throw e;
                        } catch (Exception e) {
                            throw new CertificateException("Failed to verify certificate fingerprint", e);
                        }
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

    static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    private static byte[] buildSelfSignedX509(KeyPair kp) throws Exception {
        // ecdsa-with-SHA256 OID: 1.2.840.10045.4.3.2
        byte[] algId = derTag(0x30, new byte[]{
                0x06, 0x08, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x04, 0x03, 0x02
        });

        // CN=MiquSync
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
        byte[] version = new byte[]{(byte) 0xA0, 0x03, 0x02, 0x01, 0x02}; // [0] EXPLICIT INTEGER 2 (v3)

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
