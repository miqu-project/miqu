package com.miqu.android.services.sync;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SSLSocket;

public class SyncProtocol {

    public static final int UDP_PORT = 53318;
    public static final int DEFAULT_TCP_PORT = 53319;
    public static final int DEFAULT_TRUSTED_PORT = 53320;
    private static final String MULTICAST_ADDR = "239.255.77.77";
    private static final byte FRAME_JSON = 0x01;
    private static final long PEER_TTL_MS = 15000;
    private static final long TRUSTED_ONLINE_TTL_MS = 30000;
    private static final long ANNOUNCE_INTERVAL_MS = 3000;
    private static final long PROBE_COOLDOWN_MS = 10000;
    private static final String TRUSTED_PEERS_FILE = "trusted_peers.json";
    private static final String PREFS_NAME = "miqusync_prefs";
    private static final String PREF_DISCOVERABLE = "nearby_discoverable";

    public static class PeerInfo {
        public String sessionId;
        public String alias;
        public String platform;
        public String ip;
        public int tcpPort = DEFAULT_TCP_PORT;
        public int trustedPort = DEFAULT_TRUSTED_PORT;
        public String certFp = "";
        public String deviceId = "";
        public String identityFp = "";
        public boolean isTrusted = false;
        public boolean online = true;
        public long lastSeenMs = 0;
    }

    public static class TrustedPeer {
        public String deviceId;
        public String name;
        public String platform;
        public String certFp;
        public String lastIp;
        public int trustedPort = DEFAULT_TRUSTED_PORT;
        public long pairedAtMs;
    }

    public static class RemoteAppInfo {
        public String id;
        public String name;
    }

    public interface Listener {
        void onPeersChanged(List<PeerInfo> allPeers);
        void onChatReceived(String peerAlias, String scope, String text, boolean isTrusted);
        void onClipboardReceived(String peerAlias, String originId, String hash, String text);
        void onFileProgress(String filename, String peerAlias, String scope, long doneBytes, long totalBytes,
                            boolean isUpload, boolean finished, boolean ok, boolean isTrusted);
        boolean onConfirmIncomingFile(String peerAlias, String filename, long sizeBytes);
        boolean onConfirmPair(String peerName, String platform, String sasCode, String peerFp);
        void onLog(String message);
    }

    public interface ActionCallback {
        void onResult(boolean ok, String error);
    }

    public interface AppsCallback {
        void onResult(boolean ok, List<RemoteAppInfo> apps, String error);
    }

    private final Context appContext;
    private final SharedPreferences prefs;
    private final String sessionId;
    private final String deviceName;
    private final String alias;
    private final ConcurrentHashMap<String, PeerInfo> nearbyPeers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TrustedPeer> trustedMap = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, PeerInfo> onlineTrusted = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> lastProbeMs = new ConcurrentHashMap<>();
    private final Object pairPromptLock = new Object();
    private final Object filePromptLock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean nearbyDiscoverable = new AtomicBoolean(true);
    private final AtomicLong clipSeq = new AtomicLong(0);
    private final ExecutorService workers = Executors.newCachedThreadPool();

    private Listener listener;
    private WifiManager.MulticastLock multicastLock;
    private MulticastSocket udpSocket;
    private ServerSocket tcpServer;
    private ServerSocket trustedServer;
    private TlsHelper tlsHelper;
    private TlsHelper.PersistentIdentity persistentIdentity;
    private int actualTcpPort = DEFAULT_TCP_PORT;
    private int actualTrustedPort = DEFAULT_TRUSTED_PORT;
    private Thread udpThread;
    private Thread tcpThread;
    private Thread trustedThread;
    private Thread announceThread;

    public SyncProtocol(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.nearbyDiscoverable.set(prefs.getBoolean(PREF_DISCOVERABLE, true));

        Random rng = new Random();
        StringBuilder sb = new StringBuilder("ms_");
        for (int i = 0; i < 12; i++) {
            sb.append(Integer.toHexString(rng.nextInt(16)));
        }
        this.sessionId = sb.toString();

        String[] adjs = {"Amber", "Azure", "Brisk", "Calm", "Cobalt", "Coral", "Crisp",
                "Ember", "Frost", "Golden", "Jade", "Lunar", "Nova", "Silver", "Swift"};
        String[] nouns = {"Falcon", "Fox", "Hawk", "Lynx", "Otter", "Owl", "Panda",
                "Puma", "Raven", "Robin", "Tiger", "Wolf", "Comet", "Spark", "Star"};
        String model = Build.MODEL != null && !Build.MODEL.isEmpty() ? Build.MODEL : "Android";
        this.deviceName = model;
        this.alias = model + " · " + adjs[rng.nextInt(adjs.length)] + " " + nouns[rng.nextInt(nouns.length)];

        loadTrustedPeers();
    }

    public String getSessionId() { return sessionId; }
    public String getDeviceName() { return deviceName; }
    public String getDeviceId() { return persistentIdentity != null ? persistentIdentity.deviceId : ""; }
    public String getIdentityFp() { return persistentIdentity != null ? persistentIdentity.certFingerprintHex : ""; }
    public String getAlias() { return alias; }
    public int getTcpPort() { return actualTcpPort; }
    public int getTrustedPort() { return actualTrustedPort; }
    public boolean isNearbyDiscoverable() { return nearbyDiscoverable.get(); }

    public void setNearbyDiscoverable(boolean discoverable) {
        boolean prev = nearbyDiscoverable.getAndSet(discoverable);
        prefs.edit().putBoolean(PREF_DISCOVERABLE, discoverable).apply();
        if (running.get()) {
            if (prev && !discoverable) {
                workers.execute(() -> sendUdpAnnounce("BYE", null));
            } else if (!prev && discoverable) {
                workers.execute(() -> sendUdpAnnounce("ANNOUNCE", null));
            }
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public List<PeerInfo> getTrustedPeersSnapshot() {
        List<PeerInfo> list = new ArrayList<>();
        for (Map.Entry<String, TrustedPeer> e : trustedMap.entrySet()) {
            String fp = e.getKey();
            TrustedPeer tp = e.getValue();
            PeerInfo online = onlineTrusted.get(fp);
            if (online != null && online.online) {
                list.add(online);
            } else {
                PeerInfo off = new PeerInfo();
                off.sessionId = "trusted_" + tp.deviceId;
                off.deviceId = tp.deviceId;
                off.identityFp = fp;
                off.alias = tp.name;
                off.platform = tp.platform;
                off.ip = tp.lastIp;
                off.trustedPort = tp.trustedPort;
                off.isTrusted = true;
                off.online = false;
                list.add(off);
            }
        }
        Collections.sort(list, (a, b) -> {
            if (a.online != b.online) return a.online ? -1 : 1;
            return a.alias.compareToIgnoreCase(b.alias);
        });
        return list;
    }

    public List<PeerInfo> getNearbyPeersSnapshot() {
        Set<String> trustedEndpoints = new HashSet<>();
        for (PeerInfo p : onlineTrusted.values()) {
            if (p.online && p.ip != null && !p.ip.isEmpty()) {
                trustedEndpoints.add(p.ip + ":" + p.trustedPort);
            }
        }
        List<PeerInfo> list = new ArrayList<>();
        for (PeerInfo p : nearbyPeers.values()) {
            if (trustedEndpoints.contains(p.ip + ":" + p.trustedPort)) continue;
            list.add(p);
        }
        Collections.sort(list, (a, b) -> a.alias.compareToIgnoreCase(b.alias));
        return list;
    }

    public List<PeerInfo> getPeersSnapshot() {
        List<PeerInfo> list = new ArrayList<>();
        for (PeerInfo p : getTrustedPeersSnapshot()) {
            if (p.online) list.add(p);
        }
        list.addAll(getNearbyPeersSnapshot());
        return list;
    }

    public boolean unpairDevice(String certFp) {
        if (certFp == null || certFp.isEmpty()) return false;
        String low = certFp.toLowerCase(Locale.ROOT);
        boolean removed = trustedMap.remove(low) != null;
        onlineTrusted.remove(low);
        if (removed) {
            saveTrustedPeers();
            notifyPeersChanged();
        }
        return removed;
    }

    public void start() {
        if (running.getAndSet(true)) return;

        try {
            WifiManager wm = (WifiManager) appContext.getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("MiquSyncLock");
                multicastLock.setReferenceCounted(true);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {}

        try {
            persistentIdentity = TlsHelper.loadOrCreatePersistentIdentity();
            tlsHelper = TlsHelper.createEphemeral();
        } catch (Exception e) {
            emitLog("TLS / Keystore init failed: " + e.getMessage());
            running.set(false);
            return;
        }

        try {
            try {
                tcpServer = tlsHelper.createServerSocket(DEFAULT_TCP_PORT);
            } catch (Exception e) {
                tcpServer = tlsHelper.createServerSocket(0);
            }
            actualTcpPort = tcpServer.getLocalPort();

            try {
                trustedServer = persistentIdentity.createTrustedServerSocket(DEFAULT_TRUSTED_PORT, this::isCertFpTrusted);
            } catch (Exception e) {
                trustedServer = persistentIdentity.createTrustedServerSocket(0, this::isCertFpTrusted);
            }
            actualTrustedPort = trustedServer.getLocalPort();
        } catch (Exception e) {
            emitLog("TCP bind failed: " + e.getMessage());
            running.set(false);
            return;
        }

        try {
            udpSocket = new MulticastSocket(UDP_PORT);
            udpSocket.setBroadcast(true);
            udpSocket.setSoTimeout(500);
            try {
                udpSocket.joinGroup(InetAddress.getByName(MULTICAST_ADDR));
            } catch (Exception ignored) {}
        } catch (Exception e) {
            emitLog("UDP bind failed: " + e.getMessage());
        }

        tcpThread = new Thread(this::tcpAcceptLoop, "MiquSync-TCP-Nearby");
        tcpThread.start();

        trustedThread = new Thread(this::trustedAcceptLoop, "MiquSync-TCP-Trusted");
        trustedThread.start();

        udpThread = new Thread(this::udpRecvLoop, "MiquSync-UDP-Recv");
        udpThread.start();

        announceThread = new Thread(this::announceLoop, "MiquSync-Announce");
        announceThread.start();

        probeAllKnownTrustedAsync();
        emitLog("Ready · Nearby :" + actualTcpPort + " · Trusted mTLS :" + actualTrustedPort);
    }

    public void stop() {
        if (!running.getAndSet(false)) return;
        if (nearbyDiscoverable.get()) {
            workers.execute(() -> sendUdpAnnounce("BYE", null));
        }
        try { if (udpSocket != null) udpSocket.close(); } catch (Exception ignored) {}
        try { if (tcpServer != null) tcpServer.close(); } catch (Exception ignored) {}
        try { if (trustedServer != null) trustedServer.close(); } catch (Exception ignored) {}
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {}
    }

    public void triggerAnnounce() {
        if (nearbyDiscoverable.get()) {
            workers.execute(() -> sendUdpAnnounce("ANNOUNCE", null));
        }
        probeAllKnownTrustedAsync();
    }

    private boolean isCertFpTrusted(String fp) {
        if (fp == null || fp.isEmpty()) return false;
        return trustedMap.containsKey(fp.toLowerCase(Locale.ROOT));
    }

    private void loadTrustedPeers() {
        File f = new File(appContext.getFilesDir(), TRUSTED_PEERS_FILE);
        if (!f.exists()) return;
        try (FileInputStream fis = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            JSONArray arr = new JSONArray(bos.toString("UTF-8"));
            trustedMap.clear();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                TrustedPeer tp = new TrustedPeer();
                tp.deviceId = o.optString("device_id", "");
                tp.name = o.optString("name", "Paired Device");
                tp.platform = o.optString("platform", "unknown");
                tp.certFp = o.optString("cert_fp", "").toLowerCase(Locale.ROOT);
                tp.lastIp = o.optString("last_ip", "");
                tp.trustedPort = o.optInt("trusted_port", DEFAULT_TRUSTED_PORT);
                tp.pairedAtMs = o.optLong("paired_at_ms", 0L);
                if (!tp.certFp.isEmpty()) trustedMap.put(tp.certFp, tp);
            }
        } catch (Exception ignored) {}
    }

    private void saveTrustedPeers() {
        try {
            JSONArray arr = new JSONArray();
            for (TrustedPeer tp : trustedMap.values()) {
                JSONObject o = new JSONObject();
                o.put("device_id", tp.deviceId);
                o.put("name", tp.name);
                o.put("platform", tp.platform);
                o.put("cert_fp", tp.certFp);
                o.put("last_ip", tp.lastIp != null ? tp.lastIp : "");
                o.put("trusted_port", tp.trustedPort);
                o.put("paired_at_ms", tp.pairedAtMs);
                arr.put(o);
            }
            File f = new File(appContext.getFilesDir(), TRUSTED_PEERS_FILE);
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }

    private void upsertTrustedPeer(TrustedPeer tp) {
        String low = tp.certFp.toLowerCase(Locale.ROOT);
        tp.certFp = low;
        trustedMap.put(low, tp);

        PeerInfo online = new PeerInfo();
        online.sessionId = "trusted_" + tp.deviceId;
        online.deviceId = tp.deviceId;
        online.identityFp = low;
        online.alias = tp.name;
        online.platform = tp.platform;
        online.ip = tp.lastIp;
        online.trustedPort = tp.trustedPort;
        online.isTrusted = true;
        online.online = true;
        online.lastSeenMs = System.currentTimeMillis();
        onlineTrusted.put(low, online);

        saveTrustedPeers();
        notifyPeersChanged();
    }

    private void updateTrustedEndpoint(String fp, String ip, int trustedPort) {
        String low = fp.toLowerCase(Locale.ROOT);
        TrustedPeer tp = trustedMap.get(low);
        if (tp == null) return;
        boolean changed = false;
        if (ip != null && !ip.isEmpty() && !ip.equals(tp.lastIp)) {
            tp.lastIp = ip;
            changed = true;
        }
        if (trustedPort > 0 && trustedPort != tp.trustedPort) {
            tp.trustedPort = trustedPort;
            changed = true;
        }
        PeerInfo prev = onlineTrusted.get(low);
        boolean newlyOnline = (prev == null || !prev.online || (ip != null && !ip.equals(prev.ip)));

        PeerInfo online = new PeerInfo();
        online.sessionId = "trusted_" + tp.deviceId;
        online.deviceId = tp.deviceId;
        online.identityFp = low;
        online.alias = tp.name;
        online.platform = tp.platform;
        online.ip = tp.lastIp;
        online.trustedPort = tp.trustedPort;
        online.isTrusted = true;
        online.online = true;
        online.lastSeenMs = System.currentTimeMillis();
        onlineTrusted.put(low, online);

        if (changed) saveTrustedPeers();
        if (newlyOnline) notifyPeersChanged();
    }

    private void probeAllKnownTrustedAsync() {
        if (persistentIdentity == null) return;
        for (TrustedPeer tp : trustedMap.values()) {
            if (tp.lastIp == null || tp.lastIp.isEmpty() || tp.trustedPort <= 0) continue;
            workers.execute(() -> {
                if (!running.get()) return;
                try (SSLSocket sock = persistentIdentity.connectTrusted(
                        tp.lastIp, tp.trustedPort, 2500, 2500, tp.certFp, this::isCertFpTrusted)) {
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    DataInputStream dis = new DataInputStream(sock.getInputStream());
                    sendJsonFrame(dos, new JSONObject().put("type", "PING").put("device_name", deviceName));
                    String resp = readJsonFrame(dis);
                    if (resp != null) {
                        updateTrustedEndpoint(tp.certFp, tp.lastIp, tp.trustedPort);
                    }
                } catch (Exception ignored) {}
            });
        }
    }

    private void probeTrustedEndpointAsync(String ip, int trustedPort) {
        if (persistentIdentity == null || trustedMap.isEmpty() || ip == null || ip.isEmpty() || trustedPort <= 0) {
            return;
        }
        String key = ip + ":" + trustedPort;
        long now = System.currentTimeMillis();
        Long prev = lastProbeMs.get(key);
        if (prev != null && now - prev < PROBE_COOLDOWN_MS) return;
        lastProbeMs.put(key, now);

        workers.execute(() -> {
            if (!running.get()) return;
            try (SSLSocket sock = persistentIdentity.connectTrusted(
                    ip, trustedPort, 2500, 2500, "", this::isCertFpTrusted)) {
                String peerFp = TlsHelper.extractPeerCertFingerprint(sock);
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                sendJsonFrame(dos, new JSONObject().put("type", "PING").put("device_name", deviceName));
                String resp = readJsonFrame(dis);
                if (resp != null) {
                    updateTrustedEndpoint(peerFp, ip, trustedPort);
                }
            } catch (Exception ignored) {}
        });
    }

    private void announceLoop() {
        long lastTrustedPing = 0;
        while (running.get()) {
            long now = System.currentTimeMillis();
            if (nearbyDiscoverable.get()) {
                sendUdpAnnounce("ANNOUNCE", null);
            }
            if (now - lastTrustedPing >= 10000) {
                probeAllKnownTrustedAsync();
                lastTrustedPing = now;
            }
            pruneExpiredPeers();
            try {
                Thread.sleep(ANNOUNCE_INTERVAL_MS);
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    private void pruneExpiredPeers() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        Iterator<Map.Entry<String, PeerInfo>> it = nearbyPeers.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, PeerInfo> entry = it.next();
            if (now - entry.getValue().lastSeenMs > PEER_TTL_MS) {
                it.remove();
                changed = true;
            }
        }
        for (PeerInfo tp : onlineTrusted.values()) {
            if (tp.online && now - tp.lastSeenMs > TRUSTED_ONLINE_TTL_MS) {
                tp.online = false;
                changed = true;
            }
        }
        if (changed) notifyPeersChanged();
    }

    private void sendUdpAnnounce(String type, String targetIp) {
        if (udpSocket == null || udpSocket.isClosed()) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("v", 2);
            obj.put("type", type);
            obj.put("session_id", sessionId);
            obj.put("alias", alias);
            obj.put("platform", "android");
            obj.put("tcp_port", actualTcpPort);
            obj.put("trusted_port", actualTrustedPort);
            obj.put("tls", true);
            obj.put("cert_fp", tlsHelper != null ? tlsHelper.certFingerprintHex : "");
            byte[] data = obj.toString().getBytes(StandardCharsets.UTF_8);

            if (targetIp != null && !targetIp.isEmpty()) {
                DatagramPacket pkt = new DatagramPacket(data, data.length, InetAddress.getByName(targetIp), UDP_PORT);
                udpSocket.send(pkt);
                return;
            }

            try {
                udpSocket.send(new DatagramPacket(data, data.length, InetAddress.getByName(MULTICAST_ADDR), UDP_PORT));
            } catch (Exception ignored) {}

            try {
                udpSocket.send(new DatagramPacket(data, data.length, InetAddress.getByName("255.255.255.255"), UDP_PORT));
            } catch (Exception ignored) {}

            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                for (InterfaceAddress ia : iface.getInterfaceAddresses()) {
                    InetAddress bcast = ia.getBroadcast();
                    if (bcast instanceof Inet4Address) {
                        try {
                            udpSocket.send(new DatagramPacket(data, data.length, bcast, UDP_PORT));
                        } catch (Exception ignored) {}
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void udpRecvLoop() {
        byte[] buf = new byte[4096];
        while (running.get() && udpSocket != null && !udpSocket.isClosed()) {
            try {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                udpSocket.receive(pkt);
                String raw = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                JSONObject obj = new JSONObject(raw);
                String sid = obj.optString("session_id", "");
                if (sid.isEmpty() || sid.equals(sessionId)) continue;

                String type = obj.optString("type", "");
                if ("BYE".equals(type)) {
                    if (nearbyPeers.remove(sid) != null) notifyPeersChanged();
                    continue;
                }
                if ("ANNOUNCE".equals(type)) {
                    String senderIp = pkt.getAddress().getHostAddress();
                    int port = obj.optInt("tcp_port", DEFAULT_TCP_PORT);
                    int tPort = obj.optInt("trusted_port", 0);
                    String fp = obj.optString("cert_fp", "").toLowerCase(Locale.ROOT);
                    // Fail closed on missing cert_fp
                    if (fp.isEmpty()) continue;

                    PeerInfo prev = nearbyPeers.get(sid);
                    boolean isNewOrChanged = (prev == null || !senderIp.equals(prev.ip)
                            || prev.tcpPort != port || prev.trustedPort != tPort || !fp.equals(prev.certFp));

                    PeerInfo info = new PeerInfo();
                    info.sessionId = sid;
                    info.alias = obj.optString("alias", senderIp);
                    info.platform = obj.optString("platform", "unknown");
                    info.ip = senderIp;
                    info.tcpPort = port;
                    info.trustedPort = tPort;
                    info.certFp = fp;
                    info.isTrusted = false;
                    info.online = true;
                    info.lastSeenMs = System.currentTimeMillis();
                    nearbyPeers.put(sid, info);

                    if (tPort > 0) probeTrustedEndpointAsync(senderIp, tPort);

                    if (isNewOrChanged) {
                        if (nearbyDiscoverable.get()) {
                            workers.execute(() -> sendUdpAnnounce("ANNOUNCE", senderIp));
                        }
                        notifyPeersChanged();
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private void tcpAcceptLoop() {
        while (running.get() && tcpServer != null && !tcpServer.isClosed()) {
            try {
                Socket client = tcpServer.accept();
                workers.execute(() -> handleNearbyClient(client));
            } catch (Exception ignored) {}
        }
    }

    private void trustedAcceptLoop() {
        while (running.get() && trustedServer != null && !trustedServer.isClosed()) {
            try {
                Socket client = trustedServer.accept();
                workers.execute(() -> handleTrustedClient(client));
            } catch (Exception ignored) {}
        }
    }

    private void handleNearbyClient(Socket client) {
        try (Socket sock = client) {
            sock.setSoTimeout(65000);
            if (sock instanceof SSLSocket) {
                ((SSLSocket) sock).startHandshake();
            }
            DataInputStream dis = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
            DataOutputStream dos = new DataOutputStream(sock.getOutputStream());

            String payload = readJsonFrame(dis);
            if (payload == null) return;

            JSONObject req = new JSONObject(payload);
            String type = req.optString("type", "");
            String peerIp = sock.getInetAddress().getHostAddress();
            String peerAlias = req.optString("alias", peerIp);

            if ("CHAT_MSG".equals(type)) {
                String text = req.optString("text", "");
                String scope = req.optString("scope", "public");
                if (listener != null && !text.isEmpty()) {
                    listener.onChatReceived(peerAlias, scope, text, false);
                }
                sendJsonFrame(dos, new JSONObject().put("type", "ACK").put("ok", true));
            } else if ("FILE_SEND".equals(type)) {
                handleIncomingFile(req, peerAlias, dis, dos, false);
            } else if ("PAIR_REQ".equals(type)) {
                handlePairReq(req, peerIp, dis, dos);
            } else if ("CLIPBOARD_SYNC".equals(type) || "APP_LIST_REQ".equals(type)
                    || "APP_LAUNCH".equals(type) || "REMOTE_TYPE".equals(type)) {
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "ERROR")
                        .put("ok", false)
                        .put("error", "Pairing required (use trusted mTLS channel)"));
                emitLog("Blocked unpaired " + type + " from " + peerAlias);
            }
        } catch (Exception e) {
            android.util.Log.e("MiquSync", "handleNearbyClient error", e);
        }
    }

    private void handleTrustedClient(Socket client) {
        try (Socket sock = client) {
            sock.setSoTimeout(30000);
            if (!(sock instanceof SSLSocket)) return;
            SSLSocket ssl = (SSLSocket) sock;
            ssl.startHandshake();

            String clientFp = TlsHelper.extractPeerCertFingerprint(ssl).toLowerCase(Locale.ROOT);
            TrustedPeer tp = trustedMap.get(clientFp);
            if (tp == null) return;

            String peerIp = sock.getInetAddress().getHostAddress();
            updateTrustedEndpoint(clientFp, peerIp, tp.trustedPort);

            DataInputStream dis = new DataInputStream(new BufferedInputStream(ssl.getInputStream()));
            DataOutputStream dos = new DataOutputStream(ssl.getOutputStream());

            String payload = readJsonFrame(dis);
            if (payload == null) return;

            JSONObject req = new JSONObject(payload);
            String type = req.optString("type", "");
            // Always identify by verified mTLS certificate registry name, never JSON alias
            String peerLabel = tp.name;

            if ("PING".equals(type)) {
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "PONG")
                        .put("ok", true)
                        .put("device_name", deviceName));
            } else if ("CHAT_MSG".equals(type)) {
                String text = req.optString("text", "");
                if (listener != null && !text.isEmpty()) {
                    listener.onChatReceived(peerLabel, "private", text, true);
                }
                sendJsonFrame(dos, new JSONObject().put("type", "ACK").put("ok", true));
            } else if ("CLIPBOARD_SYNC".equals(type)) {
                String originId = req.optString("origin_id", "");
                String hash = req.optString("hash", "");
                String text = req.optString("text", "");
                if (!getDeviceId().equals(originId) && listener != null) {
                    listener.onClipboardReceived(peerLabel, originId, hash, text);
                }
                sendJsonFrame(dos, new JSONObject().put("type", "ACK").put("ok", true));
            } else if ("APP_LIST_REQ".equals(type)) {
                JSONArray arr = queryLaunchableApps();
                JSONObject resp = new JSONObject();
                resp.put("type", "APP_LIST_RESP");
                resp.put("session_id", getDeviceId());
                resp.put("apps", arr);
                sendJsonFrame(dos, resp);
            } else if ("APP_LAUNCH".equals(type)) {
                String appId = req.optString("app_id", "");
                boolean launched = false;
                String err = "";
                try {
                    PackageManager pm = appContext.getPackageManager();
                    Intent launchIntent = pm.getLaunchIntentForPackage(appId);
                    if (launchIntent != null) {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        appContext.startActivity(launchIntent);
                        launched = true;
                    } else {
                        err = "No launch intent for " + appId;
                    }
                } catch (Exception e) {
                    err = e.getMessage() != null ? e.getMessage() : "Launch blocked";
                }
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "APP_LAUNCH_RESP")
                        .put("ok", launched)
                        .put("error", err));
                emitLog(launched ? ("Remote launch by " + peerLabel + ": " + appId)
                                 : ("Launch failed (" + appId + "): " + err));
            } else if ("REMOTE_TYPE".equals(type)) {
                String text = req.optString("text", "");
                String preview = text.length() > 48 ? text.substring(0, 48) + "..." : text;
                String[] errHolder = new String[]{""};
                boolean typed = RemoteTypeAccessibilityService.injectText(text, errHolder);
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "REMOTE_TYPE_RESP")
                        .put("ok", typed)
                        .put("error", errHolder[0]));
                emitLog(typed ? ("Remote type from " + peerLabel + ": " + preview)
                              : ("Remote type failed: " + errHolder[0]));
            } else if ("FILE_SEND".equals(type)) {
                handleIncomingFile(req, peerLabel, dis, dos, true);
            }
        } catch (Exception e) {
            android.util.Log.d("MiquSync", "handleTrustedClient rejected/closed: " + e.getMessage());
        }
    }

    private void handleIncomingFile(JSONObject req, String peerAlias, DataInputStream dis,
                                    DataOutputStream dos, boolean isTrusted) throws Exception {
        String tid = req.optString("transfer_id", "");
        String scope = isTrusted ? "private" : req.optString("scope", "public");
        String rawName = req.optString("filename", "received_file");
        String filename = new File(rawName).getName();
        if (filename.isEmpty()) filename = "received_file";
        long totalSize = Math.max(0L, req.optLong("size", 0L));

        // Require user approval for unpaired Nearby transfers
        if (!isTrusted && listener != null) {
            boolean accepted;
            synchronized (filePromptLock) {
                accepted = listener.onConfirmIncomingFile(peerAlias, filename, totalSize);
            }
            if (!accepted) {
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "FILE_REJECT")
                        .put("transfer_id", tid)
                        .put("error", "Declined by recipient"));
                emitLog("Declined " + filename + " from " + peerAlias);
                return;
            }
        }

        OutputStream out = null;
        Uri mediaUri = null;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, filename);
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MiquSync");
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                ContentResolver cr = appContext.getContentResolver();
                mediaUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (mediaUri != null) {
                    out = cr.openOutputStream(mediaUri);
                }
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "MiquSync");
                if (!dir.exists()) dir.mkdirs();
                File fallbackFile = new File(dir, filename);
                out = new FileOutputStream(fallbackFile);
            }
        } catch (Exception e) {
            sendJsonFrame(dos, new JSONObject().put("type", "FILE_REJECT").put("transfer_id", tid).put("error", e.getMessage()));
            return;
        }

        if (out == null) {
            sendJsonFrame(dos, new JSONObject().put("type", "FILE_REJECT").put("transfer_id", tid).put("error", "Cannot create file"));
            return;
        }

        sendJsonFrame(dos, new JSONObject().put("type", "FILE_ACCEPT").put("transfer_id", tid));

        byte[] buf = new byte[65536];
        long received = 0;
        boolean ok = true;
        try {
            while (received < totalSize) {
                int toRead = (int) Math.min(buf.length, totalSize - received);
                int n = dis.read(buf, 0, toRead);
                if (n <= 0) {
                    ok = false;
                    break;
                }
                out.write(buf, 0, n);
                received += n;
                if (listener != null) {
                    listener.onFileProgress(filename, peerAlias, scope, received, totalSize, false, false, true, isTrusted);
                }
            }
            out.flush();
        } catch (Exception e) {
            ok = false;
        } finally {
            try { out.close(); } catch (Exception ignored) {}
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaUri != null) {
            if (ok) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.IS_PENDING, 0);
                appContext.getContentResolver().update(mediaUri, cv, null, null);
            } else {
                appContext.getContentResolver().delete(mediaUri, null, null);
            }
        }

        sendJsonFrame(dos, new JSONObject().put("type", "FILE_DONE").put("transfer_id", tid).put("ok", ok));
        if (listener != null) {
            listener.onFileProgress(filename, peerAlias, scope, received, totalSize, false, true, ok, isTrusted);
        }
        emitLog(ok ? ("Saved " + filename + " from " + peerAlias + " to Downloads/MiquSync")
                   : ("Failed receiving " + filename));
    }

    // --- 6-Digit SAS Pairing ---

    private static String makePairTranscript(String fpA, String fpB, String nonceA, String nonceB) {
        String la = fpA.toLowerCase(Locale.ROOT);
        String lb = fpB.toLowerCase(Locale.ROOT);
        String lo = la.compareTo(lb) <= 0 ? la : lb;
        String hi = la.compareTo(lb) <= 0 ? lb : la;
        return "miqusync-pair-v2|" + lo + "|" + hi + "|"
                + nonceA.toLowerCase(Locale.ROOT) + "|" + nonceB.toLowerCase(Locale.ROOT);
    }

    private static String computeSasCode(String fpA, String fpB, String nonceA, String nonceB) throws Exception {
        String tr = makePairTranscript(fpA, fpB, nonceA, nonceB);
        byte[] md = MessageDigest.getInstance("SHA-256").digest(tr.getBytes(StandardCharsets.UTF_8));
        long val = ((md[0] & 0xFFL) << 24)
                | ((md[1] & 0xFFL) << 16)
                | ((md[2] & 0xFFL) << 8)
                | (md[3] & 0xFFL);
        return String.format(Locale.US, "%06d", val % 1_000_000L);
    }

    public static String formatSasCode(String code) {
        if (code != null && code.length() == 6) {
            return code.substring(0, 3) + " " + code.substring(3, 6);
        }
        return code != null ? code : "";
    }

    private static String randomHex(int numBytes) {
        byte[] buf = new byte[numBytes];
        new SecureRandom().nextBytes(buf);
        return TlsHelper.toHex(buf);
    }

    private void handlePairReq(JSONObject req, String peerIp, DataInputStream dis, DataOutputStream dos) throws Exception {
        if (persistentIdentity == null) {
            sendJsonFrame(dos, new JSONObject().put("type", "PAIR_RESULT").put("accepted", false).put("error", "Identity unavailable"));
            return;
        }
        String nonceA = req.optString("nonce_a", "").toLowerCase(Locale.ROOT);
        String certAB64 = req.optString("cert_a", "");
        String nameA = req.optString("name_a", peerIp);
        String platformA = req.optString("platform", "unknown");
        int trustedPortA = req.optInt("trusted_port", DEFAULT_TRUSTED_PORT);

        if (nonceA.length() < 32 || certAB64.isEmpty()) {
            sendJsonFrame(dos, new JSONObject().put("type", "PAIR_RESULT").put("accepted", false).put("error", "Invalid request"));
            return;
        }
        String fpA = TlsHelper.parseCertFingerprintHex(certAB64).toLowerCase(Locale.ROOT);
        if (fpA.isEmpty() || fpA.equalsIgnoreCase(persistentIdentity.certFingerprintHex)) {
            sendJsonFrame(dos, new JSONObject().put("type", "PAIR_RESULT").put("accepted", false).put("error", "Invalid peer identity"));
            return;
        }

        String nonceB = randomHex(32);
        String transcript = makePairTranscript(fpA, persistentIdentity.certFingerprintHex, nonceA, nonceB);
        String sigBB64 = persistentIdentity.signTranscriptBase64(transcript);

        sendJsonFrame(dos, new JSONObject()
                .put("type", "PAIR_CHALLENGE")
                .put("nonce_b", nonceB)
                .put("cert_b", persistentIdentity.certDerBase64)
                .put("name_b", deviceName)
                .put("platform", "android")
                .put("trusted_port", actualTrustedPort)
                .put("sig_b", sigBB64));

        String proveStr = readJsonFrame(dis);
        if (proveStr == null) return;
        JSONObject prove = new JSONObject(proveStr);
        if (!"PAIR_PROVE".equals(prove.optString("type", ""))) return;

        String sigAB64 = prove.optString("sig_a", "");
        String verifiedFp = TlsHelper.verifyCertAndSignature(certAB64, transcript, sigAB64).toLowerCase(Locale.ROOT);
        if (!verifiedFp.equals(fpA)) {
            sendJsonFrame(dos, new JSONObject().put("type", "PAIR_RESULT").put("accepted", false).put("error", "Signature mismatch"));
            return;
        }

        String sas = computeSasCode(fpA, persistentIdentity.certFingerprintHex, nonceA, nonceB);
        boolean userAccepted = false;
        if (listener != null) {
            synchronized (pairPromptLock) {
                userAccepted = listener.onConfirmPair(nameA, platformA, sas, fpA);
            }
        }

        boolean peerAccepted = false;
        String confStr = readJsonFrame(dis);
        if (confStr != null) {
            JSONObject conf = new JSONObject(confStr);
            if ("PAIR_CONFIRM".equals(conf.optString("type", ""))) {
                peerAccepted = conf.optBoolean("accepted", false);
            }
        }

        sendJsonFrame(dos, new JSONObject().put("type", "PAIR_RESULT").put("accepted", userAccepted));

        if (userAccepted && peerAccepted) {
            TrustedPeer tp = new TrustedPeer();
            tp.deviceId = "dev_" + fpA.substring(0, 12);
            tp.name = nameA;
            tp.platform = platformA;
            tp.certFp = fpA;
            tp.lastIp = peerIp;
            tp.trustedPort = trustedPortA;
            tp.pairedAtMs = System.currentTimeMillis();
            upsertTrustedPeer(tp);
            emitLog("Paired with " + nameA + " (mTLS enabled)");
        } else {
            emitLog("Pairing cancelled with " + nameA);
        }
    }

    public void pairWithPeer(PeerInfo peer, ActionCallback cb) {
        workers.execute(() -> {
            if (persistentIdentity == null) {
                cb.onResult(false, "Identity unavailable");
                return;
            }
            if (peer.certFp == null || peer.certFp.isEmpty()) {
                cb.onResult(false, "Missing peer certificate fingerprint");
                return;
            }
            try (SSLSocket sock = TlsHelper.connectTlsNearby(peer.ip, peer.tcpPort, 5000, 65000, peer.certFp)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());

                String nonceA = randomHex(32);
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "PAIR_REQ")
                        .put("nonce_a", nonceA)
                        .put("cert_a", persistentIdentity.certDerBase64)
                        .put("name_a", deviceName)
                        .put("platform", "android")
                        .put("trusted_port", actualTrustedPort));

                String chalStr = readJsonFrame(dis);
                if (chalStr == null) {
                    cb.onResult(false, "No response from peer");
                    return;
                }
                JSONObject chal = new JSONObject(chalStr);
                if (!"PAIR_CHALLENGE".equals(chal.optString("type", ""))) {
                    cb.onResult(false, chal.optString("error", "Peer rejected pairing"));
                    return;
                }

                String nonceB = chal.optString("nonce_b", "").toLowerCase(Locale.ROOT);
                String certBB64 = chal.optString("cert_b", "");
                String nameB = chal.optString("name_b", peer.alias);
                String platformB = chal.optString("platform", peer.platform);
                int trustedPortB = chal.optInt("trusted_port", DEFAULT_TRUSTED_PORT);
                String sigBB64 = chal.optString("sig_b", "");

                String fpB = TlsHelper.parseCertFingerprintHex(certBB64).toLowerCase(Locale.ROOT);
                if (fpB.isEmpty() || fpB.equalsIgnoreCase(persistentIdentity.certFingerprintHex)) {
                    cb.onResult(false, "Invalid peer identity");
                    return;
                }

                String transcript = makePairTranscript(persistentIdentity.certFingerprintHex, fpB, nonceA, nonceB);
                String verifiedFp = TlsHelper.verifyCertAndSignature(certBB64, transcript, sigBB64).toLowerCase(Locale.ROOT);
                if (!verifiedFp.equals(fpB)) {
                    cb.onResult(false, "Peer signature mismatch");
                    return;
                }

                String sigAB64 = persistentIdentity.signTranscriptBase64(transcript);
                sendJsonFrame(dos, new JSONObject().put("type", "PAIR_PROVE").put("sig_a", sigAB64));

                String sas = computeSasCode(persistentIdentity.certFingerprintHex, fpB, nonceA, nonceB);
                boolean userAccepted = false;
                if (listener != null) {
                    synchronized (pairPromptLock) {
                        userAccepted = listener.onConfirmPair(nameB, platformB, sas, fpB);
                    }
                }

                sendJsonFrame(dos, new JSONObject().put("type", "PAIR_CONFIRM").put("accepted", userAccepted));

                boolean peerAccepted = false;
                String resStr = readJsonFrame(dis);
                if (resStr != null) {
                    JSONObject res = new JSONObject(resStr);
                    if ("PAIR_RESULT".equals(res.optString("type", ""))) {
                        peerAccepted = res.optBoolean("accepted", false);
                    }
                }

                if (userAccepted && peerAccepted) {
                    TrustedPeer tp = new TrustedPeer();
                    tp.deviceId = "dev_" + fpB.substring(0, 12);
                    tp.name = nameB;
                    tp.platform = platformB;
                    tp.certFp = fpB;
                    tp.lastIp = peer.ip;
                    tp.trustedPort = trustedPortB;
                    tp.pairedAtMs = System.currentTimeMillis();
                    upsertTrustedPeer(tp);
                    emitLog("Paired with " + nameB + " (mTLS enabled)");
                    cb.onResult(true, "");
                } else {
                    cb.onResult(false, userAccepted ? "Peer declined pairing" : "Pairing cancelled");
                }
            } catch (Exception e) {
                cb.onResult(false, e.getMessage() != null ? e.getMessage() : "Pairing failed");
            }
        });
    }

    private JSONArray queryLaunchableApps() {
        JSONArray arr = new JSONArray();
        try {
            PackageManager pm = appContext.getPackageManager();
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> list = pm.queryIntentActivities(intent, 0);
            for (ResolveInfo ri : list) {
                String pkg = ri.activityInfo.packageName;
                CharSequence label = ri.loadLabel(pm);
                JSONObject item = new JSONObject();
                item.put("id", pkg);
                item.put("name", label != null ? label.toString() : pkg);
                arr.put(item);
            }
        } catch (Exception ignored) {}
        return arr;
    }

    // --- Outgoing Client RPCs ---

    private SSLSocket openPeerSocket(PeerInfo peer, int connectMs, int readMs) throws Exception {
        if (peer.isTrusted) {
            return persistentIdentity.connectTrusted(
                    peer.ip, peer.trustedPort, connectMs, readMs, peer.identityFp, this::isCertFpTrusted);
        }
        return TlsHelper.connectTlsNearby(peer.ip, peer.tcpPort, connectMs, readMs, peer.certFp);
    }

    public void sendChat(PeerInfo peer, String text, String scope, Runnable onDoneOk, Runnable onFail) {
        workers.execute(() -> {
            try (SSLSocket sock = openPeerSocket(peer, 4000, 4000)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                JSONObject req = new JSONObject()
                        .put("type", "CHAT_MSG")
                        .put("session_id", peer.isTrusted ? getDeviceId() : sessionId)
                        .put("alias", peer.isTrusted ? deviceName : alias)
                        .put("scope", peer.isTrusted ? "private" : scope)
                        .put("text", text);
                sendJsonFrame(dos, req);
                readJsonFrame(dis);
                if (onDoneOk != null) onDoneOk.run();
            } catch (Exception e) {
                android.util.Log.e("MiquSync", "sendChat error", e);
                if (onFail != null) onFail.run();
            }
        });
    }

    public void broadcastChatNearby(String text, Runnable onAnySent, Runnable onAllFail) {
        List<PeerInfo> snapshot = getNearbyPeersSnapshot();
        if (snapshot.isEmpty()) {
            if (onAllFail != null) onAllFail.run();
            return;
        }
        workers.execute(() -> {
            int okCount = 0;
            for (PeerInfo peer : snapshot) {
                try (SSLSocket sock = openPeerSocket(peer, 4000, 4000)) {
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    DataInputStream dis = new DataInputStream(sock.getInputStream());
                    JSONObject req = new JSONObject()
                            .put("type", "CHAT_MSG")
                            .put("session_id", sessionId)
                            .put("alias", alias)
                            .put("scope", "public")
                            .put("text", text);
                    sendJsonFrame(dos, req);
                    readJsonFrame(dis);
                    okCount++;
                } catch (Exception ignored) {}
            }
            if (okCount > 0) {
                if (onAnySent != null) onAnySent.run();
            } else {
                if (onAllFail != null) onAllFail.run();
            }
        });
    }

    /** Sends clipboard strictly to online paired devices over mTLS. Returns count attempted. */
    public int broadcastClipboard(String text, String hash) {
        long seq = clipSeq.incrementAndGet();
        List<PeerInfo> trusted = getTrustedPeersSnapshot();
        int sent = 0;
        for (PeerInfo peer : trusted) {
            if (!peer.online) continue;
            sent++;
            workers.execute(() -> {
                try (SSLSocket sock = openPeerSocket(peer, 2500, 2500)) {
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    DataInputStream dis = new DataInputStream(sock.getInputStream());
                    JSONObject req = new JSONObject()
                            .put("type", "CLIPBOARD_SYNC")
                            .put("session_id", getDeviceId())
                            .put("alias", deviceName)
                            .put("origin_id", getDeviceId())
                            .put("seq", seq)
                            .put("hash", hash)
                            .put("text", text);
                    sendJsonFrame(dos, req);
                    readJsonFrame(dis);
                } catch (Exception e) {
                    android.util.Log.w("MiquSync", "Clipboard send failed to " + peer.alias + ": " + e.getMessage());
                }
            });
        }
        return sent;
    }

    public void fetchRemoteApps(PeerInfo peer, AppsCallback cb) {
        if (!peer.isTrusted) {
            cb.onResult(false, Collections.emptyList(), "Pair with " + peer.alias + " first");
            return;
        }
        workers.execute(() -> {
            try (SSLSocket sock = openPeerSocket(peer, 5000, 6000)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "APP_LIST_REQ")
                        .put("session_id", getDeviceId())
                        .put("alias", deviceName));
                String respStr = readJsonFrame(dis);
                if (respStr == null) {
                    cb.onResult(false, Collections.emptyList(), "Empty response");
                    return;
                }
                JSONObject resp = new JSONObject(respStr);
                if ("ERROR".equals(resp.optString("type", ""))) {
                    cb.onResult(false, Collections.emptyList(), resp.optString("error", "Pairing required"));
                    return;
                }
                JSONArray arr = resp.optJSONArray("apps");
                List<RemoteAppInfo> apps = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject item = arr.getJSONObject(i);
                        RemoteAppInfo info = new RemoteAppInfo();
                        info.id = item.optString("id", "");
                        info.name = item.optString("name", "");
                        if (!info.id.isEmpty() && !info.name.isEmpty()) apps.add(info);
                    }
                }
                Collections.sort(apps, (a, b) -> a.name.compareToIgnoreCase(b.name));
                cb.onResult(true, apps, "");
            } catch (Exception e) {
                cb.onResult(false, Collections.emptyList(), e.getMessage() != null ? e.getMessage() : "Connection failed");
            }
        });
    }

    public void launchRemoteApp(PeerInfo peer, String appId, ActionCallback cb) {
        if (!peer.isTrusted) {
            cb.onResult(false, "Pair with " + peer.alias + " first");
            return;
        }
        workers.execute(() -> {
            try (SSLSocket sock = openPeerSocket(peer, 4000, 4000)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "APP_LAUNCH")
                        .put("session_id", getDeviceId())
                        .put("alias", deviceName)
                        .put("app_id", appId));
                String respStr = readJsonFrame(dis);
                if (respStr == null) {
                    cb.onResult(false, "No response");
                    return;
                }
                JSONObject resp = new JSONObject(respStr);
                cb.onResult(resp.optBoolean("ok", false), resp.optString("error", ""));
            } catch (Exception e) {
                cb.onResult(false, e.getMessage() != null ? e.getMessage() : "Connection failed");
            }
        });
    }

    public void sendRemoteType(PeerInfo peer, String text, String scope, ActionCallback cb) {
        if (!peer.isTrusted) {
            cb.onResult(false, "Pair with " + peer.alias + " first");
            return;
        }
        workers.execute(() -> {
            try (SSLSocket sock = openPeerSocket(peer, 4000, 10000)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                sendJsonFrame(dos, new JSONObject()
                        .put("type", "REMOTE_TYPE")
                        .put("session_id", getDeviceId())
                        .put("alias", deviceName)
                        .put("scope", "private")
                        .put("text", text));
                String respStr = readJsonFrame(dis);
                if (respStr == null) {
                    cb.onResult(false, "No response");
                    return;
                }
                JSONObject resp = new JSONObject(respStr);
                cb.onResult(resp.optBoolean("ok", false), resp.optString("error", ""));
            } catch (Exception e) {
                cb.onResult(false, e.getMessage() != null ? e.getMessage() : "Connection failed");
            }
        });
    }

    public void sendFile(PeerInfo peer, Uri uri, String scope) {
        workers.execute(() -> sendFileBlocking(peer, uri, scope));
    }

    public void broadcastFileNearby(Uri uri) {
        List<PeerInfo> snapshot = getNearbyPeersSnapshot();
        for (PeerInfo peer : snapshot) {
            workers.execute(() -> sendFileBlocking(peer, uri, "public"));
        }
    }

    public void sendFileFd(PeerInfo peer, android.os.ParcelFileDescriptor pfd, String filename, long size, String scope) {
        workers.execute(() -> {
            String safeName = (filename != null && !filename.trim().isEmpty()) ? filename.trim() : "shared_file";
            try (InputStream is = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
                sendFileStreamBlocking(peer, is, safeName, size, scope);
            } catch (Exception e) {
                emitLog("Send failed: " + e.getMessage());
            }
        });
    }

    public void broadcastFileNearbyTemp(java.io.File tempFile, String filename, long size) {
        List<PeerInfo> snapshot = getNearbyPeersSnapshot();
        if (snapshot.isEmpty()) {
            //noinspection ResultOfMethodCallIgnored
            tempFile.delete();
            return;
        }
        java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(snapshot.size());
        String safeName = (filename != null && !filename.trim().isEmpty()) ? filename.trim() : "shared_file";
        for (PeerInfo peer : snapshot) {
            workers.execute(() -> {
                try (java.io.FileInputStream fis = new java.io.FileInputStream(tempFile)) {
                    sendFileStreamBlocking(peer, fis, safeName, size, "public");
                } catch (Exception e) {
                    emitLog("Send failed: " + e.getMessage());
                } finally {
                    if (remaining.decrementAndGet() == 0) {
                        //noinspection ResultOfMethodCallIgnored
                        tempFile.delete();
                    }
                }
            });
        }
    }

    private void sendFileBlocking(PeerInfo peer, Uri uri, String scope) {
        ContentResolver cr = appContext.getContentResolver();
        String filename = "shared_file";
        long size = -1;
        try (Cursor cursor = cr.query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx >= 0) filename = cursor.getString(nameIdx);
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx);
            }
        } catch (Exception ignored) {}

        if (size < 0) {
            emitLog("Cannot determine size for " + filename);
            return;
        }
        try (InputStream is = cr.openInputStream(uri)) {
            if (is == null) {
                emitLog("Cannot open selected file");
                return;
            }
            sendFileStreamBlocking(peer, is, filename, size, scope);
        } catch (Exception e) {
            emitLog("Send failed: " + e.getMessage());
        }
    }

    private void sendFileStreamBlocking(PeerInfo peer, InputStream is, String filename, long size, String scope) {
        if (size < 0) {
            emitLog("Cannot determine size for " + filename);
            return;
        }

        int readTimeout = peer.isTrusted ? 30000 : 65000;
        try (SSLSocket sock = openPeerSocket(peer, 10000, readTimeout)) {
            DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
            DataInputStream dis = new DataInputStream(sock.getInputStream());

            String tid = "tx_" + System.currentTimeMillis();
            JSONObject offer = new JSONObject()
                    .put("type", "FILE_SEND")
                    .put("transfer_id", tid)
                    .put("session_id", peer.isTrusted ? getDeviceId() : sessionId)
                    .put("alias", peer.isTrusted ? deviceName : alias)
                    .put("scope", peer.isTrusted ? "private" : scope)
                    .put("filename", filename)
                    .put("size", size);
            sendJsonFrame(dos, offer);

            String respStr = readJsonFrame(dis);
            if (respStr == null) {
                emitLog("No response from " + peer.alias);
                return;
            }
            JSONObject resp = new JSONObject(respStr);
            if (!"FILE_ACCEPT".equals(resp.optString("type", ""))) {
                emitLog("Peer rejected file: " + resp.optString("error", ""));
                return;
            }

            byte[] buf = new byte[65536];
            long sent = 0;
            int n;
            while ((n = is.read(buf)) > 0) {
                dos.write(buf, 0, n);
                sent += n;
                if (listener != null) {
                    listener.onFileProgress(filename, peer.alias, scope, sent, size, true, false, true, peer.isTrusted);
                }
            }
            dos.flush();

            String doneStr = readJsonFrame(dis);
            boolean ok = doneStr != null && new JSONObject(doneStr).optBoolean("ok", true);
            if (listener != null) {
                listener.onFileProgress(filename, peer.alias, scope, sent, size, true, true, ok, peer.isTrusted);
            }
        } catch (Exception e) {
            emitLog("Send failed: " + e.getMessage());
        }
    }

    public static String fnv1aHex(String data) {
        long h = 0xcbf29ce484222325L;
        byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            h ^= (b & 0xFFL);
            h *= 0x100000001b3L;
        }
        return String.format("%016x", h);
    }

    private static void sendJsonFrame(DataOutputStream dos, JSONObject obj) throws Exception {
        byte[] bytes = obj.toString().getBytes(StandardCharsets.UTF_8);
        dos.writeInt(bytes.length);
        dos.writeByte(FRAME_JSON);
        dos.write(bytes);
        dos.flush();
    }

    private static String readJsonFrame(DataInputStream dis) throws Exception {
        int len = dis.readInt();
        byte type = dis.readByte();
        if (len < 0 || len > 16 * 1024 * 1024 || type != FRAME_JSON) return null;
        byte[] bytes = new byte[len];
        dis.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private void notifyPeersChanged() {
        if (listener != null) listener.onPeersChanged(getPeersSnapshot());
    }

    private void emitLog(String msg) {
        if (listener != null) listener.onLog(msg);
    }
}
