# MiquSync Wire Protocol (v1)

MiquSync is a peer-to-peer LAN sync protocol for Linux (`miqusync` C++20) and Android (`MiquSync` Java).
All peers are equal—no central server, no persisted IP addresses, and no permanent pairing state.

## 1. Ephemeral Session Identity
On startup (and when network interfaces change), each peer generates:
- `session_id`: random 12-hex-char ID (e.g. `ms_9f2a1c4b8e10`)
- `alias`: random human-friendly session name (e.g. `Amber Fox` or `<hostname> · Amber Fox`)

## 2. UDP Discovery (Port `53318`)
- Sent to both **broadcast** (`255.255.255.255:53318`) and **site-local multicast** (`239.255.77.77:53318`) every `3000 ms`, plus immediately on startup / network refresh.
- Datagram payload (UTF-8 JSON):
```json
{
  "v": 1,
  "type": "ANNOUNCE",
  "session_id": "ms_9f2a1c4b8e10",
  "alias": "Amber Fox",
  "platform": "linux",
  "tcp_port": 53319,
  "tls": true,
  "cert_fp": "<64-hex-sha256-of-ephemeral-x509-der>"
}
```
- `type` is `"ANNOUNCE"` or `"BYE"`.
- Peers always record the **actual packet source IP** from `recvfrom()` / `DatagramPacket.getAddress()`, never a self-reported IP.
- Peers not seen for `15000 ms` expire automatically.

## 3. TCP + TLS Framing (Default Port `53319`)
All TCP connections are wrapped in **TLS 1.2 / 1.3** using an ephemeral per-session ECDSA P-256 self-signed X.509 certificate. Clients pin the peer's advertised `cert_fp` (SHA-256 of the DER certificate) during the TLS handshake.

Every control frame inside the TLS stream uses:
- `4 bytes` (big-endian `uint32`): JSON payload length `N`
- `1 byte` (`uint8`): frame type (`0x01` = JSON control)
- `N bytes`: UTF-8 JSON object

### Control Messages (`0x01`)
- **Chat Message** (`scope`: `"public"` for `@all` or `"private"` for `@<device>`):
  `{"type":"CHAT_MSG","session_id":"...","alias":"...","scope":"public","msg_id":"...","text":"..."}`
  -> Reply: `{"type":"ACK","ok":true}`
- **Clipboard Sync** (broadcast to all known peers; loop-safe via `origin_id` + `hash`):
  `{"type":"CLIPBOARD_SYNC","session_id":"...","alias":"...","origin_id":"...","seq":1,"hash":"...","text":"..."}`
  -> Reply: `{"type":"ACK","ok":true}`
- **App List**:
  Req: `{"type":"APP_LIST_REQ","session_id":"..."}`
  Resp: `{"type":"APP_LIST_RESP","session_id":"...","apps":[{"id":"firefox.desktop","name":"Firefox"}]}`
- **App Launch**:
  Req: `{"type":"APP_LAUNCH","session_id":"...","app_id":"firefox.desktop"}`
  Resp: `{"type":"APP_LAUNCH_RESP","ok":true,"error":""}`
- **Remote Type** (types into the focused input on target peer(s); recipient prompts once per `session_id` to Allow for the current session or Deny):
  Req: `{"type":"REMOTE_TYPE","session_id":"...","alias":"...","scope":"public","text":"hello"}`
  Resp: `{"type":"REMOTE_TYPE_RESP","ok":true,"error":""}`

### File Transfer (Dedicated TCP Connection)
1. Sender connects to `(peer.ip, peer.tcp_port)` and sends control frame:
   `{"type":"FILE_SEND","transfer_id":"...","session_id":"...","alias":"...","scope":"public","filename":"photo.jpg","size":1048576}`
2. Receiver replies with control frame:
   `{"type":"FILE_ACCEPT","transfer_id":"..."}` (or `FILE_REJECT`)
3. Sender streams exact `size` raw bytes over the TCP socket.
4. Receiver saves to `~/Downloads/MiquSync/` (Linux) or `Downloads/MiquSync/` (Android) and sends:
   `{"type":"FILE_DONE","transfer_id":"...","ok":true}`
