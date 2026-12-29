# MiquSync Wire Protocol (v2)

MiquSync is a peer-to-peer LAN sync protocol for Linux (`miqusync` C++20) and Android (`MiquSync` Java) with **two separated trust tiers**:

- **My Devices (Trusted mTLS, default TCP `53320`)**: Persistent device identity, strict mutual TLS, seamless auto-clipboard, auto-accept files, remote app launch, and remote typing.
- **Nearby (Ephemeral LAN, default TCP `53319`)**: Xender/SHAREit-style ad-hoc sharing. Ephemeral per-session cert, `CHAT_MSG`, user-prompted `FILE_SEND`, and 6-digit SAS pairing only. Privileged RPCs are strictly rejected.

## 1. Identities
- **Ephemeral Session Identity (Nearby)**: Generated per launch (`ms_<12hex>`, random alias `<host/model> · <Adj> <Noun>`, ephemeral P-256 self-signed X.509 cert).
- **Persistent Device Identity (My Devices)**:
  - Linux: `~/.config/miqusync/identity_key.pem` & `identity_cert.pem` (`0600` perms, dir `0700`), trusted registry in `trusted_peers.json`.
  - Android: `AndroidKeyStore` EC `secp256r1` alias `miqusync_device_identity_v1` (non-exportable, 10-year cert), trusted registry in `filesDir/trusted_peers.json` (excluded from cloud backup).
  - `device_id`: `dev_<first 12 hex of SHA-256(identity cert DER)>`.

## 2. UDP Discovery (Port `53318`)
- Sent to multicast (`239.255.77.77:53318`), broadcast (`255.255.255.255:53318`), and interface directed broadcasts every `3000 ms` **when `Visible to Nearby` is enabled**.
- Payload (UTF-8 JSON):
```json
{
  "v": 2,
  "type": "ANNOUNCE",
  "session_id": "ms_9f2a1c4b8e10",
  "alias": "Amber Fox",
  "platform": "linux",
  "tcp_port": 53319,
  "trusted_port": 53320,
  "tls": true,
  "cert_fp": "<64-hex-sha256-of-ephemeral-x509-der>"
}
```
- Empty `cert_fp` is always rejected (fail closed).
- When `Visible to Nearby` is **off** (stealth mode), plaintext broadcasts stop; paired devices still reconnect silently via mTLS `PING` probes to cached `last_ip:trusted_port`.

## 3. Dual TCP + TLS Framing
Control frame inside every TLS stream:
- `4 bytes` (big-endian `uint32`): JSON payload length `N`
- `1 byte` (`uint8`): frame type (`0x01` = JSON control)
- `N bytes`: UTF-8 JSON object

### A. Nearby Listener (Default Port `53319`, ephemeral cert)
- Clients strictly pin advertised `cert_fp` (fail closed if empty).
- Allowed: `CHAT_MSG`, `FILE_SEND` (prompts recipient), `PAIR_REQ`.
- Rejected (`ERROR`: `"Pairing required"`): `CLIPBOARD_SYNC`, `APP_LIST_REQ`, `APP_LAUNCH`, `REMOTE_TYPE`.

### B. Trusted mTLS Listener (Default Port `53320`, persistent cert)
- Strict mutual TLS (`SSL_VERIFY_PEER | SSL_VERIFY_FAIL_IF_NO_PEER_CERT` / `setNeedClientAuth(true)`).
- Peers not in `trusted_peers.json` fail the TLS handshake.
- Peer identity is always taken from the verified client cert fingerprint registry, never from JSON `alias`/`session_id`.
- Allowed: `PING`, `CHAT_MSG`, `CLIPBOARD_SYNC` (auto), `APP_LIST_REQ`, `APP_LAUNCH`, `REMOTE_TYPE` (seamless), `FILE_SEND` (auto-accept).

## 4. 6-Digit SAS Pairing Handshake (over `53319`)
Transcript: `miqusync-pair-v2|<min(fpA,fpB)>|<max(fpA,fpB)>|<nonceA>|<nonceB>`

1. `A → B`: `PAIR_REQ { nonce_a, cert_a, name_a, platform, trusted_port }`
2. `B → A`: `PAIR_CHALLENGE { nonce_b, cert_b, name_b, platform, trusted_port, sig_b }` (`SHA256withECDSA` over transcript)
3. `A` verifies `sig_b` against `cert_b`, signs transcript: `PAIR_PROVE { sig_a }`
4. `B` verifies `sig_a` against `cert_a`.
5. Both compute `code = uint32_be(SHA-256(transcript)[0..4]) % 1_000_000` (`%06u`) and prompt the user (**Match & Trust** / **Cancel**).
6. `A → B`: `PAIR_CONFIRM { accepted }`, `B → A`: `PAIR_RESULT { accepted }`.
7. If both accept, both persist the peer's certificate fingerprint and endpoint in `trusted_peers.json`.
