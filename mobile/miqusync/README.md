# MiquSync (Android)

Native Android companion app for MiquSync: Nearby LAN sharing plus paired-device mTLS sync (clipboard, remote app launch, remote typing, and file transfers).

---

## Building & Installing

```bash
cd mobile/miqusync
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## Clipboard Sync (Android 10–16)

Clipboard sync is **silent and background-only** for **paired (mTLS) devices** (no chat-feed entries).

- **Desktop → Android**: Works automatically in the background out of the box (Android allows background `setPrimaryClip()`).
- **Android → Desktop**: Starting with **Android 10**, `ClipboardService` denies background `getPrimaryClip()` reads unless the app has window focus, is the default IME, or holds a privileged permission.

### Default Mode (No Extra Setup)
1. **Notification button**: Pull down the notification shade and tap **Send Clipboard** on the persistent MiquSync notification.
   - This briefly opens an invisible trampoline activity (`SendClipboardActivity`) so Android grants real window focus, sends the clip over mTLS, shows a short toast, and closes immediately.
2. **Opening the app**: Switching to MiquSync automatically sends any new clipboard text when it gains window focus (`onWindowFocusChanged`).

### Optional: True Silent Background Sync (`READ_LOGS` + Overlay)
This is the same non-root approach used by KDE Connect. When enabled, MiquSync listens to Android's `ClipboardService` denial log and briefly launches the invisible `SendClipboardActivity` (`silent = true`, no toast) whenever you copy text while a paired device is online.

1. Allow **Display over other apps** for MiquSync:
   - Open MiquSync and tap the overlay banner, **or** go to **Settings → Apps → MiquSync → Display over other apps → Allow**.
2. Grant `READ_LOGS` once via ADB:
   ```bash
   adb shell pm grant com.miqu.android.miqusync android.permission.READ_LOGS
   ```
   *(If you don't want to grant it via PC, you can verify it's granted with:)*
   ```bash
   adb shell dumpsys package com.miqu.android.miqusync | grep READ_LOGS
   ```
3. Reopen MiquSync (or toggle clipboard sync off/on). The `READ_LOGS` watcher starts automatically inside `SyncForegroundService` as soon as both `READ_LOGS` and overlay permission are granted.
4. *(To verify the watcher is running:)*
   ```bash
   adb logcat -s MiquSync:I MiquSync:W
   ```
   Look for: `Silent clipboard READ_LOGS watcher started`.

To revert to manual/notification-only mode:
```bash
adb shell pm revoke com.miqu.android.miqusync android.permission.READ_LOGS
```

#### Caveats & Alternatives
- **Brief focus grab**: On Android 10–16, reading via `SendClipboardActivity` briefly acquires and releases window focus (usually invisible, though fullscreen games or password managers may notice it).
- **Android 13–16 consent prompt**: Some builds prompt once to confirm `READ_LOGS` access even after `pm grant`.
- **Cooldowns**: Copies within 1 s of each other are coalesced; remote writes from desktop suppress the watcher for 1.5 s to avoid echo loops; if no paired device is online, `SendClipboardActivity` is not launched.
- **No-flash alternatives**: Shizuku (shell-UID `IClipboard`), a custom default IME, or root/`/system/priv-app` with `READ_CLIPBOARD_IN_BACKGROUND`.
