# miqusync

Peer-to-peer encrypted LAN file & clipboard sync daemon (`miqusyncd`) and desktop companion UI built with `miqutoolkit` and OpenSSL mTLS.

## Protocol & Ports

Interoperable with Android [`miqusync`](../../mobile/miqusync/):
- UDP Discovery: `53318`
- TCP Transfer: `53319`
- mTLS Transport: `53320`

## Security

- Persistent X.509 identity key/certificate stored in `0700` config directory
- Hardened `json_mini.hpp` parser (depth limit 32, strict `\uXXXX` hex validation)
- `std::error_code`-guarded filesystem operations and safe filename sanitization

## Usage

```bash
miqusync --help
systemctl --user enable --now miqusyncd.service
```
