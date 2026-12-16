package com.miqu.android.miqusync;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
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
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.SSLSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class SyncProtocol {

    public static final int UDP_PORT = 53318;
    public static final int DEFAULT_TCP_PORT = 53319;
    private static final String MULTICAST_ADDR = "239.255.77.77";
    private static final byte FRAME_JSON = 0x01;
    private static final long PEER_TTL_MS = 15000;
    private static final long ANNOUNCE_INTERVAL_MS = 3000;

    public static class PeerInfo {
        public String sessionId;
        public String alias;
        public String platform;
        public String ip;
        public int tcpPort;
        public String certFp;
        public long lastSeenMs;
    }

    public static class RemoteAppInfo {
        public String id;
        public String name;
    }

    public interface Listener {
        void onPeersChanged(List<PeerInfo> peers);
        void onChatReceived(String peerAlias, String scope, String text);
        void onClipboardReceived(String peerAlias, String originId, String hash, String text);
        void onFileProgress(String filename, String peerAlias, String scope, long doneBytes, long totalBytes,
                            boolean isUpload, boolean finished, boolean ok);
        boolean onConfirmRemoteType(String sessionId, String peerAlias, String preview);
        void onLog(String message);
    }

    private final Context appContext;
    private final String sessionId;
    private final String alias;
    private final ConcurrentHashMap<String, PeerInfo> peers = new ConcurrentHashMap<>();
    private final Set<String> allowedRemoteTypeSessions = ConcurrentHashMap.newKeySet();
    private final Object remoteTypePromptLock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicLong clipSeq = new AtomicLong(0);
    private final ExecutorService workers = Executors.newCachedThreadPool();

    private Listener listener;
    private WifiManager.MulticastLock multicastLock;
    private MulticastSocket udpSocket;
    private ServerSocket tcpServer;
    private TlsHelper tlsHelper;
    private int actualTcpPort = DEFAULT_TCP_PORT;
    private Thread udpThread;
    private Thread tcpThread;
    private Thread announceThread;

    public SyncProtocol(Context context) {
        this.appContext = context.getApplicationContext();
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
        this.alias = model + " · " + adjs[rng.nextInt(adjs.length)] + " " + nouns[rng.nextInt(nouns.length)];
    }

    public String getSessionId() { return sessionId; }
    public String getAlias() { return alias; }
    public int getTcpPort() { return actualTcpPort; }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public List<PeerInfo> getPeersSnapshot() {
        List<PeerInfo> list = new ArrayList<>(peers.values());
        Collections.sort(list, (a, b) -> a.alias.compareToIgnoreCase(b.alias));
        return list;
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
            tlsHelper = TlsHelper.createEphemeral();
        } catch (Exception e) {
            emitLog("TLS init failed: " + e.getMessage());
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

        tcpThread = new Thread(this::tcpAcceptLoop, "MiquSync-TCP");
        tcpThread.start();

        udpThread = new Thread(this::udpRecvLoop, "MiquSync-UDP-Recv");
        udpThread.start();

        announceThread = new Thread(this::announceLoop, "MiquSync-Announce");
        announceThread.start();

        emitLog("Listening as \"" + alias + "\" (TCP :" + actualTcpPort + ")");
    }

    public void stop() {
        if (!running.getAndSet(false)) return;
        allowedRemoteTypeSessions.clear();
        workers.execute(() -> sendUdpAnnounce("BYE", null));
        try { if (udpSocket != null) udpSocket.close(); } catch (Exception ignored) {}
        try { if (tcpServer != null) tcpServer.close(); } catch (Exception ignored) {}
        try {
            if (multicastLock != null && multicastLock.isHeld()) {
                multicastLock.release();
            }
        } catch (Exception ignored) {}
    }

    public void triggerAnnounce() {
        workers.execute(() -> sendUdpAnnounce("ANNOUNCE", null));
    }

    private void announceLoop() {
        while (running.get()) {
            sendUdpAnnounce("ANNOUNCE", null);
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
        Iterator<Map.Entry<String, PeerInfo>> it = peers.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, PeerInfo> entry = it.next();
            if (now - entry.getValue().lastSeenMs > PEER_TTL_MS) {
                it.remove();
                changed = true;
            }
        }
        if (changed) notifyPeersChanged();
    }

    private void sendUdpAnnounce(String type, String targetIp) {
        if (udpSocket == null || udpSocket.isClosed()) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("v", 1);
            obj.put("type", type);
            obj.put("session_id", sessionId);
            obj.put("alias", alias);
            obj.put("platform", "android");
            obj.put("tcp_port", actualTcpPort);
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
                    if (peers.remove(sid) != null) notifyPeersChanged();
                    continue;
                }
                if ("ANNOUNCE".equals(type)) {
                    String senderIp = pkt.getAddress().getHostAddress();
                    int port = obj.optInt("tcp_port", DEFAULT_TCP_PORT);
                    String fp = obj.optString("cert_fp", "");
                    PeerInfo prev = peers.get(sid);
                    boolean isNewOrChanged = (prev == null || !senderIp.equals(prev.ip)
                            || prev.tcpPort != port || !fp.equals(prev.certFp));

                    PeerInfo info = new PeerInfo();
                    info.sessionId = sid;
                    info.alias = obj.optString("alias", senderIp);
                    info.platform = obj.optString("platform", "unknown");
                    info.ip = senderIp;
                    info.tcpPort = port;
                    info.certFp = fp;
                    info.lastSeenMs = System.currentTimeMillis();
                    peers.put(sid, info);

                    if (isNewOrChanged) {
                        workers.execute(() -> sendUdpAnnounce("ANNOUNCE", senderIp));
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
                workers.execute(() -> handleTcpClient(client));
            } catch (Exception ignored) {}
        }
    }

    private void handleTcpClient(Socket client) {
        try (Socket sock = client) {
            sock.setSoTimeout(30000);
            if (sock instanceof SSLSocket) {
                ((SSLSocket) sock).startHandshake();
            }
            DataInputStream dis = new DataInputStream(new BufferedInputStream(sock.getInputStream()));
            DataOutputStream dos = new DataOutputStream(sock.getOutputStream());

            String payload = readJsonFrame(dis);
            if (payload == null) return;

            JSONObject req = new JSONObject(payload);
            String type = req.optString("type", "");
            String peerAlias = req.optString("alias", sock.getInetAddress().getHostAddress());

            if ("CHAT_MSG".equals(type)) {
                String text = req.optString("text", "");
                String scope = req.optString("scope", "public");
                if (listener != null && !text.isEmpty()) {
                    listener.onChatReceived(peerAlias, scope, text);
                }
                sendJsonFrame(dos, new JSONObject().put("type", "ACK").put("ok", true));
            } else if ("CLIPBOARD_SYNC".equals(type)) {
                String originId = req.optString("origin_id", "");
                String hash = req.optString("hash", "");
                String text = req.optString("text", "");
                if (!sessionId.equals(originId) && listener != null) {
                    listener.onClipboardReceived(peerAlias, originId, hash, text);
                }
                sendJsonFrame(dos, new JSONObject().put("type", "ACK").put("ok", true));
            } else if ("APP_LIST_REQ".equals(type)) {
                JSONArray arr = queryLaunchableApps();
                JSONObject resp = new JSONObject();
                resp.put("type", "APP_LIST_RESP");
                resp.put("session_id", sessionId);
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
                JSONObject resp = new JSONObject()
                        .put("type", "APP_LAUNCH_RESP")
                        .put("ok", launched)
                        .put("error", err);
                sendJsonFrame(dos, resp);
                emitLog(launched ? ("Remote launch by " + peerAlias + ": " + appId)
                                 : ("Launch failed (" + appId + "): " + err));
            } else if ("REMOTE_TYPE".equals(type)) {
                String sessionId = req.optString("session_id", "");
                String text = req.optString("text", "");
                String preview = text.length() > 48 ? text.substring(0, 48) + "..." : text;

                boolean allowed = !sessionId.isEmpty() && allowedRemoteTypeSessions.contains(sessionId);
                if (!allowed) {
                    synchronized (remoteTypePromptLock) {
                        allowed = !sessionId.isEmpty() && allowedRemoteTypeSessions.contains(sessionId);
                        if (!allowed && listener != null) {
                            allowed = listener.onConfirmRemoteType(sessionId, peerAlias, preview);
                            if (allowed && !sessionId.isEmpty()) {
                                allowedRemoteTypeSessions.add(sessionId);
                            }
                        }
                    }
                }

                if (!allowed) {
                    JSONObject resp = new JSONObject()
                            .put("type", "REMOTE_TYPE_RESP")
                            .put("ok", false)
                            .put("error", "Remote typing denied by user");
                    sendJsonFrame(dos, resp);
                    emitLog("Denied remote type from " + peerAlias);
                } else {
                    String[] errHolder = new String[]{""};
                    boolean typed = RemoteTypeAccessibilityService.injectText(text, errHolder);
                    JSONObject resp = new JSONObject()
                            .put("type", "REMOTE_TYPE_RESP")
                            .put("ok", typed)
                            .put("error", errHolder[0]);
                    sendJsonFrame(dos, resp);
                    emitLog(typed ? ("Remote type from " + peerAlias + ": " + preview)
                                  : ("Remote type failed: " + errHolder[0]));
                }
            } else if ("FILE_SEND".equals(type)) {
                handleIncomingFile(req, peerAlias, dis, dos);
            }
        } catch (Exception e) {
            android.util.Log.e("MiquSync", "handleTcpClient error", e);
        }
    }

    private void handleIncomingFile(JSONObject req, String peerAlias, DataInputStream dis, DataOutputStream dos) throws Exception {
        String tid = req.optString("transfer_id", "");
        String scope = req.optString("scope", "public");
        String rawName = req.optString("filename", "received_file");
        String filename = new File(rawName).getName();
        if (filename.isEmpty()) filename = "received_file";
        long totalSize = Math.max(0L, req.optLong("size", 0L));

        OutputStream out = null;
        Uri mediaUri = null;
        File fallbackFile = null;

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
                fallbackFile = new File(dir, filename);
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
                    listener.onFileProgress(filename, peerAlias, scope, received, totalSize, false, false, true);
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
            listener.onFileProgress(filename, peerAlias, scope, received, totalSize, false, true, ok);
        }
        emitLog(ok ? ("Saved " + filename + " from " + peerAlias + " to Downloads/MiquSync")
                   : ("Failed receiving " + filename));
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

    public void sendChat(PeerInfo peer, String text, String scope, Runnable onDoneOk, Runnable onFail) {
        workers.execute(() -> {
            try (SSLSocket sock = TlsHelper.connectTls(peer.ip, peer.tcpPort, 4000, 4000, peer.certFp)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                JSONObject req = new JSONObject()
                        .put("type", "CHAT_MSG")
                        .put("session_id", sessionId)
                        .put("alias", alias)
                        .put("scope", scope)
                        .put("text", text);
                sendJsonFrame(dos, req);
                readJsonFrame(dis);
                if (onDoneOk != null) onDoneOk.run();
            } catch (Exception e) {
                android.util.Log.e("MiquSync", "sendChat error to " + peer.ip + ":" + peer.tcpPort, e);
                if (onFail != null) onFail.run();
            }
        });
    }

    public void broadcastChat(String text, Runnable onAnySent, Runnable onAllFail) {
        List<PeerInfo> snapshot = getPeersSnapshot();
        if (snapshot.isEmpty()) {
            if (onAllFail != null) onAllFail.run();
            return;
        }
        workers.execute(() -> {
            int okCount = 0;
            for (PeerInfo peer : snapshot) {
                try (SSLSocket sock = TlsHelper.connectTls(peer.ip, peer.tcpPort, 4000, 4000, peer.certFp)) {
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
                } catch (Exception e) {
                    android.util.Log.e("MiquSync", "broadcastChat error to " + peer.ip + ":" + peer.tcpPort, e);
                }
            }
            if (okCount > 0) {
                if (onAnySent != null) onAnySent.run();
            } else {
                if (onAllFail != null) onAllFail.run();
            }
        });
    }

    public void broadcastClipboard(String text, String hash) {
        long seq = clipSeq.incrementAndGet();
        for (PeerInfo peer : peers.values()) {
            workers.execute(() -> {
                try (SSLSocket sock = TlsHelper.connectTls(peer.ip, peer.tcpPort, 2500, 2500, peer.certFp)) {
                    DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                    DataInputStream dis = new DataInputStream(sock.getInputStream());
                    JSONObject req = new JSONObject()
                            .put("type", "CLIPBOARD_SYNC")
                            .put("session_id", sessionId)
                            .put("alias", alias)
                            .put("origin_id", sessionId)
                            .put("seq", seq)
                            .put("hash", hash)
                            .put("text", text);
                    sendJsonFrame(dos, req);
                    readJsonFrame(dis);
                } catch (Exception ignored) {}
            });
        }
    }

    public interface AppsCallback {
        void onResult(boolean ok, List<RemoteAppInfo> apps, String error);
    }

    public void fetchRemoteApps(PeerInfo peer, AppsCallback cb) {
        workers.execute(() -> {
            try (SSLSocket sock = TlsHelper.connectTls(peer.ip, peer.tcpPort, 5000, 6000, peer.certFp)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                JSONObject req = new JSONObject()
                        .put("type", "APP_LIST_REQ")
                        .put("session_id", sessionId)
                        .put("alias", alias);
                sendJsonFrame(dos, req);
                String respStr = readJsonFrame(dis);
                if (respStr == null) {
                    cb.onResult(false, Collections.emptyList(), "Empty response");
                    return;
                }
                JSONObject resp = new JSONObject(respStr);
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

    public interface LaunchCallback {
        void onResult(boolean ok, String error);
    }

    public void launchRemoteApp(PeerInfo peer, String appId, LaunchCallback cb) {
        workers.execute(() -> {
            try (SSLSocket sock = TlsHelper.connectTls(peer.ip, peer.tcpPort, 4000, 4000, peer.certFp)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                JSONObject req = new JSONObject()
                        .put("type", "APP_LAUNCH")
                        .put("session_id", sessionId)
                        .put("alias", alias)
                        .put("app_id", appId);
                sendJsonFrame(dos, req);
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

    public void sendRemoteType(PeerInfo peer, String text, String scope, LaunchCallback cb) {
        workers.execute(() -> {
            try (SSLSocket sock = TlsHelper.connectTls(peer.ip, peer.tcpPort, 4000, 35000, peer.certFp)) {
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());
                JSONObject req = new JSONObject()
                        .put("type", "REMOTE_TYPE")
                        .put("session_id", sessionId)
                        .put("alias", alias)
                        .put("scope", scope != null ? scope : "public")
                        .put("text", text);
                sendJsonFrame(dos, req);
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

    public void broadcastFile(Uri uri) {
        List<PeerInfo> snapshot = getPeersSnapshot();
        for (PeerInfo peer : snapshot) {
            workers.execute(() -> sendFileBlocking(peer, uri, "public"));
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

            try (InputStream is = cr.openInputStream(uri);
                 SSLSocket sock = TlsHelper.connectTls(peer.ip, peer.tcpPort, 10000, 30000, peer.certFp)) {
                if (is == null) {
                    emitLog("Cannot open selected file");
                    return;
                }
                DataOutputStream dos = new DataOutputStream(sock.getOutputStream());
                DataInputStream dis = new DataInputStream(sock.getInputStream());

                String tid = "tx_" + System.currentTimeMillis();
                JSONObject offer = new JSONObject()
                        .put("type", "FILE_SEND")
                        .put("transfer_id", tid)
                        .put("session_id", sessionId)
                        .put("alias", alias)
                        .put("scope", scope)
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
                        listener.onFileProgress(filename, peer.alias, scope, sent, size, true, false, true);
                    }
                }
                dos.flush();

                String doneStr = readJsonFrame(dis);
                boolean ok = doneStr != null && new JSONObject(doneStr).optBoolean("ok", true);
                if (listener != null) {
                    listener.onFileProgress(filename, peer.alias, scope, sent, size, true, true, ok);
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
