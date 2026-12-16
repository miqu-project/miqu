package com.miqu.android.miqusync;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AppCompatActivity implements SyncForegroundService.UiObserver {

    private SyncForegroundService syncService;
    private boolean bound = false;
    private AlertDialog remoteTypeDialog;

    private TextView tvSessionAlias;
    private TextView tvPeersHeader;
    private LinearLayout peersContainer;
    private LinearLayout bannerOverlay;
    private LinearLayout transferBar;
    private LinearLayout welcomeCard;
    private ProgressBar progressTransfer;
    private TextView tvTransferStatus;
    private EditText etMessage;
    private ListView lvActivity;
    private LinearLayout pickerContainer;
    private TextView tvPickerHeader;
    private ListView lvMentions;
    private LinearLayout attachmentBar;
    private TextView tvAttachmentName;
    private MaterialSwitch switchAutoClip;
    private Uri pendingAttachmentUri;
    private String pendingAttachmentName = "";
    private String pendingAttachmentMeta = "";

    private final List<SyncForegroundService.ActivityEntry> activityItems = new ArrayList<>();
    private ArrayAdapter<SyncForegroundService.ActivityEntry> activityAdapter;

    private enum PickerKind {
        MENTION,
        COMMAND,
        REMOTE_APP
    }

    private static class PickerItem {
        PickerKind kind;
        boolean isPublic;
        String title;
        String subtitle;
        String token;
        SyncProtocol.PeerInfo peer;
        SyncProtocol.RemoteAppInfo remoteApp;
    }

    private final List<PickerItem> pickerItems = new ArrayList<>();
    private ArrayAdapter<PickerItem> pickerAdapter;

    private final List<SyncProtocol.PeerInfo> currentPeers = new ArrayList<>();
    private final java.util.LinkedHashSet<String> selectedSessionIds = new java.util.LinkedHashSet<>();
    private boolean targetPublic = true;

    private final Map<String, List<SyncProtocol.RemoteAppInfo>> remoteAppsCache = new HashMap<>();
    private String fetchingSessionId = "";

    private final ActivityResultLauncher<String> filePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri == null) return;
                pendingAttachmentUri = uri;
                String name = uri.getLastPathSegment();
                long sizeBytes = -1;
                try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0) name = c.getString(idx);
                        int sIdx = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                        if (sIdx >= 0 && !c.isNull(sIdx)) sizeBytes = c.getLong(sIdx);
                    }
                } catch (Exception ignored) {}
                pendingAttachmentName = name != null ? name : "file";
                pendingAttachmentMeta = sizeBytes >= 0 ? android.text.format.Formatter.formatShortFileSize(this, sizeBytes) : "Ready to send";
                tvAttachmentName.setText("📄 " + pendingAttachmentName + " (" + pendingAttachmentMeta + ") — add a message or tap Send");
                attachmentBar.setVisibility(View.VISIBLE);
            });

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            SyncForegroundService.LocalBinder binder = (SyncForegroundService.LocalBinder) service;
            syncService = binder.getService();
            bound = true;
            syncService.setUiObserver(MainActivity.this);

            SyncProtocol proto = syncService.getProtocol();
            tvSessionAlias.setText("@" + proto.getAlias() + " · :" + proto.getTcpPort());
            switchAutoClip.setChecked(syncService.isAutoClipboard());

            activityItems.clear();
            activityItems.addAll(syncService.getActivityLogSnapshot());
            activityAdapter.notifyDataSetChanged();
            updateWelcomeVisibility();
            onPeersUpdated(proto.getPeersSnapshot());
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            syncService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        View rootLayout = findViewById(R.id.rootLayout);
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        tvSessionAlias = findViewById(R.id.tvSessionAlias);
        tvPeersHeader = findViewById(R.id.tvPeersHeader);
        peersContainer = findViewById(R.id.peersContainer);
        bannerOverlay = findViewById(R.id.bannerOverlay);
        transferBar = findViewById(R.id.transferBar);
        welcomeCard = findViewById(R.id.welcomeCard);
        progressTransfer = findViewById(R.id.progressTransfer);
        tvTransferStatus = findViewById(R.id.tvTransferStatus);
        etMessage = findViewById(R.id.etMessage);
        lvActivity = findViewById(R.id.lvActivity);
        pickerContainer = findViewById(R.id.pickerContainer);
        tvPickerHeader = findViewById(R.id.tvPickerHeader);
        lvMentions = findViewById(R.id.lvMentions);
        attachmentBar = findViewById(R.id.attachmentBar);
        tvAttachmentName = findViewById(R.id.tvAttachmentName);
        switchAutoClip = findViewById(R.id.switchAutoClip);

        activityAdapter = new ArrayAdapter<SyncForegroundService.ActivityEntry>(
                this, R.layout.item_activity, activityItems) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View row = convertView != null ? convertView
                        : getLayoutInflater().inflate(R.layout.item_activity, parent, false);
                SyncForegroundService.ActivityEntry e = activityItems.get(position);
                LinearLayout wrapper = row.findViewById(R.id.bubbleWrapper);
                LinearLayout bubble = row.findViewById(R.id.bubbleContainer);
                LinearLayout headerRow = row.findViewById(R.id.bubbleHeaderRow);
                TextView tvScopeIcon = row.findViewById(R.id.tvItemScopeIcon);
                TextView tvTitle = row.findViewById(R.id.tvItemTitle);
                TextView tvDeviceSub = row.findViewById(R.id.tvItemDeviceSub);
                TextView tvTime = row.findViewById(R.id.tvItemTime);
                LinearLayout attachCard = row.findViewById(R.id.bubbleAttachCard);
                TextView tvAttachName = row.findViewById(R.id.tvBubbleAttachName);
                TextView tvAttachMeta = row.findViewById(R.id.tvBubbleAttachMeta);
                TextView tvSub = row.findViewById(R.id.tvItemSubtitle);

                tvTitle.setText(e.title);
                boolean hasDeviceSub = e.deviceSub != null && !e.deviceSub.isEmpty();
                tvDeviceSub.setVisibility(hasDeviceSub ? View.VISIBLE : View.GONE);
                tvDeviceSub.setText(e.deviceSub);
                tvTime.setText(e.timestamp);

                boolean hasAttach = e.attachmentName != null && !e.attachmentName.isEmpty();
                if (hasAttach) {
                    attachCard.setVisibility(View.VISIBLE);
                    tvAttachName.setText(e.attachmentName);
                    tvAttachMeta.setText(e.attachmentMeta.isEmpty() ? "File" : e.attachmentMeta);
                } else {
                    attachCard.setVisibility(View.GONE);
                }

                boolean hasText = e.subtitle != null && !e.subtitle.isEmpty();
                tvSub.setVisibility(hasText ? View.VISIBLE : View.GONE);
                tvSub.setText(e.subtitle);

                String scopeEmoji = "";
                if (e.scope == SyncForegroundService.Scope.PUBLIC) scopeEmoji = "🌐";
                else if (e.scope == SyncForegroundService.Scope.PRIVATE) scopeEmoji = "🔒";
                else if (e.scope == SyncForegroundService.Scope.MULTI) scopeEmoji = "👥";
                tvScopeIcon.setVisibility(scopeEmoji.isEmpty() ? View.GONE : View.VISIBLE);
                tvScopeIcon.setText(scopeEmoji);

                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) bubble.getLayoutParams();
                float density = getResources().getDisplayMetrics().density;
                int marginLarge = (int) (48 * density);
                int padH = (int) (12 * density);
                int padV = (int) (8 * density);
                if (e.kind == SyncForegroundService.EntryKind.SENT) {
                    wrapper.setGravity(android.view.Gravity.END);
                    bubble.setPadding(padH, padV, padH, padV);
                    headerRow.setVisibility(View.VISIBLE);
                    int fgColor;
                    if (e.scope == SyncForegroundService.Scope.PRIVATE) {
                        bubble.setBackgroundResource(R.drawable.bg_bubble_sent_private);
                        fgColor = ContextCompat.getColor(MainActivity.this, R.color.on_private_container);
                    } else if (e.scope == SyncForegroundService.Scope.MULTI) {
                        bubble.setBackgroundResource(R.drawable.bg_bubble_sent_multi);
                        fgColor = ContextCompat.getColor(MainActivity.this, R.color.on_multi_container);
                    } else {
                        bubble.setBackgroundResource(R.drawable.bg_bubble_sent);
                        fgColor = ContextCompat.getColor(MainActivity.this, R.color.on_primary_container);
                    }
                    tvTitle.setTextColor(fgColor);
                    tvDeviceSub.setTextColor(fgColor);
                    tvTime.setTextColor(fgColor);
                    tvSub.setTextColor(fgColor);
                    tvAttachName.setTextColor(fgColor);
                    tvAttachMeta.setTextColor(fgColor);
                    tvSub.setTextSize(14f);
                    tvSub.setGravity(android.view.Gravity.START);
                    lp.setMargins(marginLarge, 0, 0, 0);
                } else if (e.kind == SyncForegroundService.EntryKind.RECEIVED) {
                    wrapper.setGravity(android.view.Gravity.START);
                    bubble.setBackgroundResource(e.scope == SyncForegroundService.Scope.PRIVATE
                            ? R.drawable.bg_bubble_received_private
                            : R.drawable.bg_bubble_received);
                    bubble.setPadding(padH, padV, padH, padV);
                    headerRow.setVisibility(View.VISIBLE);
                    int titleColor = ContextCompat.getColor(MainActivity.this,
                            e.scope == SyncForegroundService.Scope.PRIVATE ? R.color.private_accent : R.color.primary);
                    int textPrimary = ContextCompat.getColor(MainActivity.this, R.color.text_primary);
                    int textSec = ContextCompat.getColor(MainActivity.this, R.color.text_secondary);
                    tvTitle.setTextColor(titleColor);
                    tvDeviceSub.setTextColor(textSec);
                    tvTime.setTextColor(textSec);
                    tvSub.setTextColor(textPrimary);
                    tvAttachName.setTextColor(textPrimary);
                    tvAttachMeta.setTextColor(textSec);
                    tvSub.setTextSize(14f);
                    tvSub.setGravity(android.view.Gravity.START);
                    lp.setMargins(0, 0, marginLarge, 0);
                } else {
                    wrapper.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
                    bubble.setBackgroundResource(R.drawable.bg_bubble_system);
                    bubble.setPadding((int) (10 * density), (int) (4 * density), (int) (10 * density), (int) (4 * density));
                    headerRow.setVisibility(View.GONE);
                    attachCard.setVisibility(View.GONE);
                    tvSub.setVisibility(View.VISIBLE);
                    tvSub.setText(e.subtitle);
                    tvSub.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.text_secondary));
                    tvSub.setTextSize(11f);
                    tvSub.setGravity(android.view.Gravity.CENTER);
                    lp.setMargins((int) (24 * density), 0, (int) (24 * density), 0);
                }
                bubble.setLayoutParams(lp);
                return row;
            }
        };
        lvActivity.setAdapter(activityAdapter);

        pickerAdapter = new ArrayAdapter<PickerItem>(
                this, R.layout.item_remote_app, pickerItems) {
            @Override
            public View getView(int position, View convertView, android.view.ViewGroup parent) {
                View row = convertView != null ? convertView
                        : getLayoutInflater().inflate(R.layout.item_remote_app, parent, false);
                PickerItem item = pickerItems.get(position);
                ((TextView) row.findViewById(R.id.tvAppName)).setText(item.title);
                ((TextView) row.findViewById(R.id.tvAppId)).setText(item.subtitle);
                TextView tvAct = row.findViewById(R.id.tvPickerAction);
                if (item.kind == PickerKind.COMMAND) {
                    tvAct.setText("Run ›");
                } else if (item.kind == PickerKind.MENTION) {
                    tvAct.setText(item.isPublic ? "🌐" : "🔒");
                } else {
                    tvAct.setText(item.remoteApp != null ? "Launch ›" : "...");
                }
                return row;
            }
        };
        lvMentions.setAdapter(pickerAdapter);
        lvMentions.setOnItemClickListener((parent, view, position, id) -> onPickerItemClicked(position));

        findViewById(R.id.btnCommands).setOnClickListener(v -> {
            String cur = etMessage.getText().toString();
            if (pickerContainer.getVisibility() == View.VISIBLE && cur.startsWith("/")) {
                etMessage.setText("");
                pickerContainer.setVisibility(View.GONE);
            } else {
                etMessage.setText("/");
                etMessage.setSelection(1);
                etMessage.requestFocus();
                updateInlinePicker();
            }
        });

        findViewById(R.id.btnScan).setOnClickListener(v -> triggerScan());
        findViewById(R.id.btnSyncClip).setOnClickListener(v -> {
            if (syncService != null) syncService.readAndBroadcastClipboard(false);
        });

        findViewById(R.id.btnGrantOverlay).setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });

        switchAutoClip.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (syncService != null) syncService.setAutoClipboard(isChecked);
        });

        findViewById(R.id.btnAttach).setOnClickListener(v -> filePickerLauncher.launch("*/*"));
        findViewById(R.id.btnClearAttachment).setOnClickListener(v -> {
            pendingAttachmentUri = null;
            attachmentBar.setVisibility(View.GONE);
        });

        findViewById(R.id.chipQuickLaunch).setOnClickListener(v -> {
            if (currentPeers.isEmpty()) {
                Toast.makeText(this, "No devices on Wi-Fi yet — tap Scan", Toast.LENGTH_SHORT).show();
                return;
            }
            if (currentPeers.size() == 1) {
                SyncProtocol.PeerInfo onlyPeer = currentPeers.get(0);
                String next = "/launch @" + onlyPeer.alias + " ";
                etMessage.setText(next);
                etMessage.setSelection(next.length());
                ensureRemoteAppsLoaded(onlyPeer);
            } else {
                etMessage.setText("/launch ");
                etMessage.setSelection(8);
            }
            etMessage.requestFocus();
            updateInlinePicker();
        });
        findViewById(R.id.chipQuickFile).setOnClickListener(v -> filePickerLauncher.launch("*/*"));
        findViewById(R.id.chipQuickClip).setOnClickListener(v -> {
            if (syncService != null) syncService.readAndBroadcastClipboard(false);
        });
        findViewById(R.id.chipQuickHelp).setOnClickListener(v -> {
            etMessage.setText("/");
            etMessage.setSelection(1);
            etMessage.requestFocus();
            updateInlinePicker();
        });

        etMessage.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { updateInlinePicker(); }
            @Override public void afterTextChanged(Editable s) {}
        });

        findViewById(R.id.btnSendMsg).setOnClickListener(v -> sendChat());
        etMessage.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendChat();
                return true;
            }
            return false;
        });

        requestRuntimePermissions();
        updateComposeHint();

        Intent svcIntent = new Intent(this, SyncForegroundService.class);
        ContextCompat.startForegroundService(this, svcIntent);
        bindService(svcIntent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            bannerOverlay.setVisibility(Settings.canDrawOverlays(this) ? View.GONE : View.VISIBLE);
        }
        if (syncService != null && syncService.isAutoClipboard()) {
            tvSessionAlias.postDelayed(() -> {
                if (syncService != null) syncService.readAndBroadcastClipboard(true);
            }, 200);
        }
    }

    @Override
    protected void onDestroy() {
        if (remoteTypeDialog != null && remoteTypeDialog.isShowing()) {
            remoteTypeDialog.dismiss();
            remoteTypeDialog = null;
        }
        if (bound) {
            if (syncService != null) syncService.setUiObserver(null);
            unbindService(serviceConnection);
            bound = false;
        }
        super.onDestroy();
    }

    private void requestRuntimePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            }
        }
    }

    private void triggerScan() {
        if (syncService != null) {
            syncService.getProtocol().triggerAnnounce();
            syncService.pushActivity("System", "Scanning Wi-Fi for devices...",
                    SyncForegroundService.EntryKind.SYSTEM);
        }
    }

    private List<SyncProtocol.PeerInfo> getSelectedPeersList() {
        List<SyncProtocol.PeerInfo> out = new ArrayList<>();
        for (SyncProtocol.PeerInfo p : currentPeers) {
            if (selectedSessionIds.contains(p.sessionId)) out.add(p);
        }
        return out;
    }

    private SyncProtocol.PeerInfo findPeerByAliasPrefix(String textAfterAt) {
        String low = textAfterAt.toLowerCase(Locale.ROOT);
        for (SyncProtocol.PeerInfo p : currentPeers) {
            String pLow = p.alias.toLowerCase(Locale.ROOT);
            if (low.equals(pLow) || (low.startsWith(pLow) && isMentionBoundary(textAfterAt.charAt(p.alias.length())))) {
                return p;
            }
        }
        return null;
    }

    private static boolean isMentionBoundary(char c) {
        return Character.isWhitespace(c) || c == ',' || c == '.' || c == '!' || c == '?' || c == ':';
    }

    private SyncProtocol.PeerInfo findPeerByWord(String word) {
        if (word.isEmpty()) return null;
        String wLow = word.toLowerCase(Locale.ROOT);
        for (SyncProtocol.PeerInfo p : currentPeers) {
            if (p.alias.toLowerCase(Locale.ROOT).equals(wLow)) return p;
        }
        // Also allow matching the short hostname/prefix before " · " if unique
        SyncProtocol.PeerInfo match = null;
        for (SyncProtocol.PeerInfo p : currentPeers) {
            String pLow = p.alias.toLowerCase(Locale.ROOT);
            int dotIdx = pLow.indexOf(" · ");
            String shortName = dotIdx > 0 ? pLow.substring(0, dotIdx).trim() : pLow;
            if (shortName.equals(wLow)) {
                if (match != null) return null; // ambiguous
                match = p;
            }
        }
        return match;
    }

    private void updateComposeHint() {
        if (targetPublic) {
            etMessage.setHint("🌐 Message @all, @device, or /...");
        } else {
            List<SyncProtocol.PeerInfo> sel = getSelectedPeersList();
            if (sel.size() == 1) {
                etMessage.setHint("🔒 Private to @" + sel.get(0).alias + "...");
            } else if (sel.size() > 1) {
                etMessage.setHint("👥 Group (" + sel.size() + " devices)...");
            } else {
                etMessage.setHint("🌐 Message @all, @device, or /...");
            }
        }
    }

    private static class TargetResult {
        boolean isPublic;
        final List<SyncProtocol.PeerInfo> peers = new ArrayList<>();
        String cleanText;
    }

    private TargetResult resolveTarget(String raw) {
        TargetResult res = new TargetResult();
        String trimmed = raw != null ? raw.trim() : "";
        boolean mentionAll = false;
        StringBuilder out = new StringBuilder();

        int i = 0;
        int n = trimmed.length();
        while (i < n) {
            char c = trimmed.charAt(i);
            boolean atWordStart = (i == 0 || Character.isWhitespace(trimmed.charAt(i - 1)));
            if (c == '@' && atWordStart && i + 1 < n) {
                String afterAt = trimmed.substring(i + 1);
                String afterLow = afterAt.toLowerCase(Locale.ROOT);

                if (afterLow.equals("all") || (afterLow.startsWith("all") && isMentionBoundary(afterAt.charAt(3)))) {
                    mentionAll = true;
                    i += 4;
                    while (i < n && Character.isWhitespace(trimmed.charAt(i))) i++;
                    continue;
                }

                SyncProtocol.PeerInfo fullMatch = findPeerByAliasPrefix(afterAt);
                if (fullMatch != null) {
                    if (!res.peers.contains(fullMatch)) res.peers.add(fullMatch);
                    i += 1 + fullMatch.alias.length();
                    while (i < n && Character.isWhitespace(trimmed.charAt(i))) i++;
                    continue;
                }

                // Check up to the next space (word boundary)
                int sp = i + 1;
                while (sp < n && !Character.isWhitespace(trimmed.charAt(sp))) sp++;
                String rawWord = trimmed.substring(i + 1, sp);
                int endWord = rawWord.length();
                while (endWord > 0 && isMentionBoundary(rawWord.charAt(endWord - 1))) endWord--;
                String cleanWord = rawWord.substring(0, endWord);
                SyncProtocol.PeerInfo wordMatch = findPeerByWord(cleanWord);
                if (wordMatch != null) {
                    if (!res.peers.contains(wordMatch)) res.peers.add(wordMatch);
                    i = sp;
                    while (i < n && Character.isWhitespace(trimmed.charAt(i))) i++;
                    continue;
                }
            }
            out.append(c);
            i++;
        }

        res.cleanText = out.toString().replaceAll("\\s{2,}", " ").trim();
        if (mentionAll) {
            res.isPublic = true;
            res.peers.clear();
            return res;
        }
        if (!res.peers.isEmpty()) {
            res.isPublic = (res.peers.size() >= currentPeers.size() && currentPeers.size() > 1);
            return res;
        }

        if (targetPublic) {
            res.isPublic = true;
        } else {
            List<SyncProtocol.PeerInfo> sel = getSelectedPeersList();
            if (!sel.isEmpty() && sel.size() < currentPeers.size()) {
                res.isPublic = false;
                res.peers.addAll(sel);
            } else {
                res.isPublic = true;
            }
        }
        return res;
    }

    private void addCommandOption(String cmd, String desc, String query) {
        if (query.isEmpty() || cmd.contains(query) || desc.toLowerCase(Locale.ROOT).contains(query)) {
            PickerItem item = new PickerItem();
            item.kind = PickerKind.COMMAND;
            item.title = cmd;
            item.subtitle = desc;
            item.token = cmd;
            pickerItems.add(item);
        }
    }

    private void ensureRemoteAppsLoaded(SyncProtocol.PeerInfo peer) {
        if (syncService == null || peer == null) return;
        if (remoteAppsCache.containsKey(peer.sessionId)) return;
        if (peer.sessionId.equals(fetchingSessionId)) return;
        fetchingSessionId = peer.sessionId;
        syncService.getProtocol().fetchRemoteApps(peer, (ok, apps, err) -> runOnUiThread(() -> {
            if (peer.sessionId.equals(fetchingSessionId)) fetchingSessionId = "";
            if (!ok) {
                if (syncService != null) {
                    syncService.pushActivity("System",
                            "Could not load apps from @" + peer.alias + ": " + err,
                            SyncForegroundService.EntryKind.SYSTEM);
                }
                return;
            }
            remoteAppsCache.put(peer.sessionId, apps);
            updateInlinePicker();
        }));
    }

    private void updateInlinePicker() {
        String text = etMessage.getText().toString();
        String trimmedStart = text.trim();

        // 1. Slash command mode
        if (text.startsWith("/")) {
            String low = text.toLowerCase(Locale.ROOT);
            boolean isLaunchCmd = low.startsWith("/launch ") || low.startsWith("/apps ");
            if (isLaunchCmd) {
                int spaceIdx = text.indexOf(' ');
                String cmdPrefix = text.substring(0, spaceIdx + 1);
                String rest = text.substring(spaceIdx + 1);
                String restTrim = rest.trim();

                // If user has typed @<peer> <appFilter>
                if (restTrim.startsWith("@")) {
                    String afterAt = restTrim.substring(1);
                    SyncProtocol.PeerInfo targetPeer = findPeerByAliasPrefix(afterAt);
                    if (targetPeer != null && (afterAt.length() == targetPeer.alias.length()
                            || afterAt.charAt(targetPeer.alias.length()) == ' ')) {
                        String appQuery = afterAt.length() > targetPeer.alias.length()
                                ? afterAt.substring(targetPeer.alias.length() + 1).trim().toLowerCase(Locale.ROOT)
                                : "";
                        showRemoteAppPicker(targetPeer, appQuery);
                        return;
                    }
                    // Still typing peer alias after @
                    String peerQuery = afterAt.toLowerCase(Locale.ROOT);
                    showPeerPicker(peerQuery, false, cmdPrefix);
                    return;
                }

                // If no @ yet after "/launch " -> show device picker
                showPeerPicker(restTrim.toLowerCase(Locale.ROOT), false, cmdPrefix);
                return;
            }

            // Typing command name before first space
            if (!trimmedStart.contains(" ")) {
                String q = trimmedStart.substring(1).toLowerCase(Locale.ROOT);
                pickerItems.clear();
                addCommandOption("/type", "Type text into focused input on @all or @device", q);
                addCommandOption("/launch", "Launch an app on any Wi-Fi device", q);
                addCommandOption("/apps", "Browse & launch remote apps inline", q);
                addCommandOption("/clip", "Broadcast clipboard to all devices", q);
                addCommandOption("/autoclip", "Toggle auto-clipboard sync", q);
                addCommandOption("/scan", "Scan Wi-Fi for nearby devices", q);
                addCommandOption("/file", "Attach a file to send in chat", q);
                addCommandOption("/help", "Show available chat commands", q);
                showPicker("Commands");
                return;
            }

            if (!low.startsWith("/type ")) {
                pickerContainer.setVisibility(View.GONE);
                return;
            }
        }

        // 2. Normal @mention autocomplete
        int atPos = text.lastIndexOf('@');
        if (atPos < 0 || (atPos > 0 && text.charAt(atPos - 1) != ' ')) {
            pickerContainer.setVisibility(View.GONE);
            return;
        }
        String query = text.substring(atPos + 1).toLowerCase(Locale.ROOT);
        if (query.contains(" ")) {
            pickerContainer.setVisibility(View.GONE);
            return;
        }
        showPeerPicker(query, true, null);
    }

    private void showPeerPicker(String query, boolean includeAll, String commandPrefix) {
        pickerItems.clear();
        if (includeAll && (query.isEmpty() || "all".contains(query))) {
            PickerItem item = new PickerItem();
            item.kind = PickerKind.MENTION;
            item.isPublic = true;
            item.title = "@all (Public)";
            item.subtitle = "Send to everyone on Wi-Fi";
            item.token = "@all ";
            pickerItems.add(item);
        }
        for (SyncProtocol.PeerInfo p : currentPeers) {
            if (query.isEmpty() || p.alias.toLowerCase(Locale.ROOT).contains(query)) {
                PickerItem item = new PickerItem();
                item.kind = PickerKind.MENTION;
                item.isPublic = false;
                item.title = "@" + p.alias + (commandPrefix != null ? "" : " (Private)");
                item.subtitle = p.platform + " · " + p.ip;
                item.token = (commandPrefix != null ? commandPrefix : "") + "@" + p.alias + " ";
                item.peer = p;
                pickerItems.add(item);
            }
        }
        showPicker(commandPrefix != null ? "Select device to control" : "Send to");
    }

    private void showRemoteAppPicker(SyncProtocol.PeerInfo peer, String query) {
        ensureRemoteAppsLoaded(peer);
        List<SyncProtocol.RemoteAppInfo> cached = remoteAppsCache.get(peer.sessionId);
        pickerItems.clear();
        if (cached == null) {
            PickerItem loading = new PickerItem();
            loading.kind = PickerKind.REMOTE_APP;
            loading.peer = peer;
            loading.title = "Loading apps on @" + peer.alias + "...";
            loading.subtitle = "Fetching over Wi-Fi";
            pickerItems.add(loading);
            showPicker("Apps on @" + peer.alias);
            return;
        }
        for (SyncProtocol.RemoteAppInfo app : cached) {
            if (query.isEmpty()
                    || app.name.toLowerCase(Locale.ROOT).contains(query)
                    || app.id.toLowerCase(Locale.ROOT).contains(query)) {
                PickerItem item = new PickerItem();
                item.kind = PickerKind.REMOTE_APP;
                item.peer = peer;
                item.remoteApp = app;
                item.title = app.name;
                item.subtitle = "Tap to launch on @" + peer.alias + " · " + app.id;
                pickerItems.add(item);
                if (pickerItems.size() >= 30) break;
            }
        }
        showPicker("Apps on @" + peer.alias + " (" + pickerItems.size() + ")");
    }

    private void showPicker(String header) {
        if (pickerItems.isEmpty()) {
            pickerContainer.setVisibility(View.GONE);
            return;
        }
        tvPickerHeader.setText(header);
        pickerAdapter.notifyDataSetChanged();
        pickerContainer.setVisibility(View.VISIBLE);
    }

    private void onPickerItemClicked(int pos) {
        if (pos < 0 || pos >= pickerItems.size()) return;
        PickerItem item = pickerItems.get(pos);

        if (item.kind == PickerKind.COMMAND) {
            String cmd = item.token;
            if (cmd.equals("/clip") || cmd.equals("/scan") || cmd.equals("/file")
                    || cmd.equals("/help") || cmd.equals("/autoclip")) {
                etMessage.setText("");
                pickerContainer.setVisibility(View.GONE);
                executeSlashCommand(cmd);
                return;
            }
            if (cmd.equals("/type")) {
                String next = "/type ";
                etMessage.setText(next);
                etMessage.setSelection(next.length());
                pickerContainer.setVisibility(View.GONE);
                return;
            }
            // /launch or /apps
            if (currentPeers.size() == 1) {
                SyncProtocol.PeerInfo onlyPeer = currentPeers.get(0);
                String next = cmd + " @" + onlyPeer.alias + " ";
                etMessage.setText(next);
                etMessage.setSelection(next.length());
                ensureRemoteAppsLoaded(onlyPeer);
            } else {
                String next = cmd + " ";
                etMessage.setText(next);
                etMessage.setSelection(next.length());
            }
            updateInlinePicker();
            return;
        }

        if (item.kind == PickerKind.REMOTE_APP) {
            if (item.remoteApp == null || item.peer == null) return;
            launchRemoteAppFromChat(item.peer, item.remoteApp);
            etMessage.setText("");
            pickerContainer.setVisibility(View.GONE);
            return;
        }

        // MENTION
        String text = etMessage.getText().toString();
        if (text.startsWith("/launch ") || text.startsWith("/apps ")) {
            etMessage.setText(item.token);
            etMessage.setSelection(item.token.length());
            if (item.peer != null) ensureRemoteAppsLoaded(item.peer);
            updateInlinePicker();
            return;
        }

        int atPos = text.lastIndexOf('@');
        String updated = (atPos >= 0 ? text.substring(0, atPos) : text) + item.token;
        etMessage.setText(updated);
        etMessage.setSelection(updated.length());
        if (item.isPublic) {
            targetPublic = true;
            selectedSessionIds.clear();
        } else if (item.peer != null) {
            targetPublic = false;
            selectedSessionIds.add(item.peer.sessionId);
            onPeersUpdated(new ArrayList<>(currentPeers));
        }
        updateComposeHint();
        pickerContainer.setVisibility(View.GONE);
    }

    private void launchRemoteAppFromChat(SyncProtocol.PeerInfo peer, SyncProtocol.RemoteAppInfo app) {
        if (syncService == null) return;
        syncService.getProtocol().launchRemoteApp(peer, app.id, (ok, err) -> runOnUiThread(() -> {
            if (ok) {
                syncService.pushActivity(
                        SyncForegroundService.extractRandomName(peer.alias),
                        SyncForegroundService.extractDeviceName(peer.alias),
                        "🚀 Launched " + app.name,
                        SyncForegroundService.EntryKind.SENT,
                        SyncForegroundService.Scope.PRIVATE, "", "");
            } else {
                syncService.pushActivity("System",
                        "Failed to launch " + app.name + " on @" + peer.alias + ": " + err,
                        SyncForegroundService.EntryKind.SYSTEM);
            }
        }));
    }

    private boolean executeSlashCommand(String raw) {
        String trimmed = raw.trim();
        String low = trimmed.toLowerCase(Locale.ROOT);
        if (low.equals("/scan")) {
            triggerScan();
            return true;
        }
        if (low.equals("/clip")) {
            if (syncService != null) syncService.readAndBroadcastClipboard(false);
            return true;
        }
        if (low.equals("/autoclip") || low.startsWith("/autoclip ")) {
            boolean next = low.endsWith("on") ? true : (low.endsWith("off") ? false : !switchAutoClip.isChecked());
            switchAutoClip.setChecked(next);
            if (syncService != null) {
                syncService.setAutoClipboard(next);
                syncService.pushActivity("System",
                        "Auto clipboard sync " + (next ? "enabled" : "disabled"),
                        SyncForegroundService.EntryKind.SYSTEM);
            }
            return true;
        }
        if (low.equals("/file")) {
            filePickerLauncher.launch("*/*");
            return true;
        }
        if (low.equals("/accessibility")) {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            return true;
        }
        if (low.equals("/help")) {
            if (syncService != null) {
                boolean accOn = RemoteTypeAccessibilityService.isServiceEnabled();
                syncService.pushActivity("System",
                        "Commands: /type [@device|@all] text · /launch @device app · /apps @device · /clip · /autoclip · /scan · /file · /accessibility ("
                                + (accOn ? "ON" : "OFF") + ")",
                        SyncForegroundService.EntryKind.SYSTEM);
            }
            return true;
        }
        if (low.equals("/type") || low.startsWith("/type ")) {
            String rest = trimmed.length() > 5 ? trimmed.substring(5).trim() : "";
            TargetResult tr = resolveTarget(rest);
            if (tr.cleanText.isEmpty()) {
                if (syncService != null) {
                    syncService.pushActivity("System",
                            "Usage: /type [@device|@all] <text>",
                            SyncForegroundService.EntryKind.SYSTEM);
                }
                return true;
            }
            if (syncService == null) return true;
            if (tr.peers.isEmpty()) {
                syncService.pushActivity("System",
                        tr.isPublic ? "No devices connected" : "Select a device or use @all",
                        SyncForegroundService.EntryKind.SYSTEM);
                return true;
            }
            String wireScope = tr.isPublic ? "public" : "private";
            SyncForegroundService.Scope uiScope = tr.isPublic
                    ? SyncForegroundService.Scope.PUBLIC
                    : (tr.peers.size() > 1 ? SyncForegroundService.Scope.MULTI : SyncForegroundService.Scope.PRIVATE);
            String title = tr.isPublic
                    ? "All Devices"
                    : (tr.peers.size() > 1
                        ? (tr.peers.size() + " Devices")
                        : SyncForegroundService.extractRandomName(tr.peers.get(0).alias));
            String sub = tr.isPublic
                    ? ""
                    : (tr.peers.size() > 1
                        ? ""
                        : SyncForegroundService.extractDeviceName(tr.peers.get(0).alias));
            syncService.pushActivity(title, sub, "⌨️ " + tr.cleanText,
                    SyncForegroundService.EntryKind.SENT, uiScope, "", "");

            for (SyncProtocol.PeerInfo p : tr.peers) {
                syncService.getProtocol().sendRemoteType(p, tr.cleanText, wireScope, (ok, err) -> {
                    if (!ok) {
                        runOnUiThread(() -> {
                            if (syncService != null) {
                                syncService.pushActivity("System",
                                        "Remote type failed on @" + p.alias + ": " + err,
                                        SyncForegroundService.EntryKind.SYSTEM);
                            }
                        });
                    }
                });
            }
            return true;
        }
        if (low.startsWith("/launch ") || low.startsWith("/apps ")) {
            int spaceIdx = trimmed.indexOf(' ');
            String rest = trimmed.substring(spaceIdx + 1).trim();
            if (!rest.startsWith("@")) {
                updateInlinePicker();
                return true;
            }
            String afterAt = rest.substring(1);
            SyncProtocol.PeerInfo peer = findPeerByAliasPrefix(afterAt);
            if (peer == null) {
                Toast.makeText(this, "Unknown device in command", Toast.LENGTH_SHORT).show();
                return true;
            }
            String appQuery = afterAt.length() > peer.alias.length()
                    ? afterAt.substring(peer.alias.length() + 1).trim().toLowerCase(Locale.ROOT)
                    : "";
            if (appQuery.isEmpty()) {
                showRemoteAppPicker(peer, "");
                return true;
            }
            List<SyncProtocol.RemoteAppInfo> cached = remoteAppsCache.get(peer.sessionId);
            if (cached != null) {
                for (SyncProtocol.RemoteAppInfo a : cached) {
                    if (a.name.toLowerCase(Locale.ROOT).contains(appQuery)
                            || a.id.toLowerCase(Locale.ROOT).contains(appQuery)) {
                        launchRemoteAppFromChat(peer, a);
                        return true;
                    }
                }
                Toast.makeText(this, "No app matching '" + appQuery + "'", Toast.LENGTH_SHORT).show();
            } else {
                ensureRemoteAppsLoaded(peer);
            }
            return true;
        }
        return false;
    }

    private void sendChat() {
        if (syncService == null) return;
        String raw = etMessage.getText().toString();
        String trimmed = raw.trim();

        if (trimmed.startsWith("/")) {
            if (executeSlashCommand(trimmed)) {
                if (!trimmed.toLowerCase(Locale.ROOT).startsWith("/launch ")
                        && !trimmed.toLowerCase(Locale.ROOT).startsWith("/apps ")) {
                    etMessage.setText("");
                    pickerContainer.setVisibility(View.GONE);
                }
                return;
            }
        }

        boolean hasText = !trimmed.isEmpty();
        boolean hasFile = pendingAttachmentUri != null;
        if (!hasText && !hasFile) return;
        if (currentPeers.isEmpty()) {
            Toast.makeText(this, "No devices on Wi-Fi yet", Toast.LENGTH_SHORT).show();
            return;
        }
        TargetResult tr = resolveTarget(raw);

        SyncForegroundService.Scope scope;
        String targetTitle;
        String targetDeviceSub;
        if (tr.isPublic) {
            scope = SyncForegroundService.Scope.PUBLIC;
            targetTitle = "@all";
            targetDeviceSub = "Wi-Fi Group";
        } else if (tr.peers.size() == 1) {
            scope = SyncForegroundService.Scope.PRIVATE;
            targetTitle = SyncForegroundService.extractRandomName(tr.peers.get(0).alias);
            targetDeviceSub = SyncForegroundService.extractDeviceName(tr.peers.get(0).alias);
        } else {
            scope = SyncForegroundService.Scope.MULTI;
            StringBuilder sbNames = new StringBuilder();
            StringBuilder sbDevs = new StringBuilder();
            for (int i = 0; i < tr.peers.size(); i++) {
                if (i > 0) { sbNames.append(", "); sbDevs.append(", "); }
                String al = tr.peers.get(i).alias;
                sbNames.append(SyncForegroundService.extractRandomName(al));
                String dev = SyncForegroundService.extractDeviceName(al);
                if (!dev.isEmpty()) sbDevs.append(dev);
            }
            targetTitle = sbNames.toString();
            targetDeviceSub = sbDevs.toString();
        }

        Uri fileUri = pendingAttachmentUri;
        String attachName = pendingAttachmentName;
        String attachMeta = pendingAttachmentMeta;
        if (hasFile) {
            pendingAttachmentUri = null;
            pendingAttachmentName = "";
            pendingAttachmentMeta = "";
            attachmentBar.setVisibility(View.GONE);
            if (tr.isPublic) {
                syncService.getProtocol().broadcastFile(fileUri);
            } else {
                String protoScope = tr.peers.size() == 1 ? "private" : "public";
                for (SyncProtocol.PeerInfo p : tr.peers) {
                    syncService.getProtocol().sendFile(p, fileUri, protoScope);
                }
            }
        }

        etMessage.setText("");
        pickerContainer.setVisibility(View.GONE);

        if (hasFile) {
            syncService.pushActivity(targetTitle, targetDeviceSub, tr.cleanText,
                    SyncForegroundService.EntryKind.SENT, scope, attachName, attachMeta);
        }

        if (!tr.cleanText.isEmpty()) {
            if (tr.isPublic) {
                syncService.getProtocol().broadcastChat(tr.cleanText,
                        () -> {
                            if (!hasFile) {
                                syncService.pushActivity(targetTitle, targetDeviceSub, tr.cleanText,
                                        SyncForegroundService.EntryKind.SENT, scope, "", "");
                            }
                        },
                        () -> runOnUiThread(() -> Toast.makeText(this, "Broadcast failed", Toast.LENGTH_SHORT).show()));
            } else {
                String protoScope = tr.peers.size() == 1 ? "private" : "public";
                final boolean[] logged = {hasFile};
                for (SyncProtocol.PeerInfo p : tr.peers) {
                    syncService.getProtocol().sendChat(p, tr.cleanText, protoScope,
                            () -> {
                                if (!logged[0]) {
                                    logged[0] = true;
                                    syncService.pushActivity(targetTitle, targetDeviceSub, tr.cleanText,
                                            SyncForegroundService.EntryKind.SENT, scope, "", "");
                                }
                            },
                            () -> runOnUiThread(() -> Toast.makeText(this, "Send failed", Toast.LENGTH_SHORT).show()));
                }
            }
        }
    }

    @Override
    public void onPeersUpdated(List<SyncProtocol.PeerInfo> peers) {
        currentPeers.clear();
        currentPeers.addAll(peers);
        tvPeersHeader.setText("Wi-Fi Group (" + peers.size() + ")");

        // Prune disconnected session IDs
        selectedSessionIds.removeIf(id -> {
            for (SyncProtocol.PeerInfo p : peers) {
                if (p.sessionId.equals(id)) return false;
            }
            return true;
        });
        if (selectedSessionIds.isEmpty()) targetPublic = true;

        peersContainer.removeAllViews();

        Chip allChip = new Chip(this);
        allChip.setText("🌐 @all");
        allChip.setCheckable(true);
        allChip.setChecked(targetPublic);
        allChip.setTextColor(ContextCompat.getColor(this, targetPublic ? R.color.on_primary_container : R.color.text_primary));
        allChip.setChipBackgroundColorResource(targetPublic ? R.color.primary_container : R.color.card_bg);
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        allLp.setMarginEnd(10);
        allChip.setLayoutParams(allLp);
        allChip.setOnClickListener(v -> {
            targetPublic = true;
            selectedSessionIds.clear();
            updateComposeHint();
            onPeersUpdated(new ArrayList<>(currentPeers));
        });
        peersContainer.addView(allChip);

        if (peers.isEmpty()) {
            Chip emptyChip = new Chip(this);
            emptyChip.setText("Searching Wi-Fi...");
            emptyChip.setEnabled(false);
            emptyChip.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            emptyChip.setChipBackgroundColorResource(R.color.card_bg);
            peersContainer.addView(emptyChip);
            updateComposeHint();
            return;
        }

        boolean isMulti = !targetPublic && selectedSessionIds.size() > 1;
        for (SyncProtocol.PeerInfo p : peers) {
            Chip chip = new Chip(this);
            String devIcon = "android".equals(p.platform) ? "📱 " : "💻 ";
            chip.setText(devIcon + "@" + p.alias);
            chip.setCheckable(true);
            boolean sel = !targetPublic && selectedSessionIds.contains(p.sessionId);
            chip.setChecked(sel);
            int bgRes = R.color.card_bg;
            int fgRes = R.color.text_primary;
            if (sel) {
                bgRes = isMulti ? R.color.multi_container : R.color.private_container;
                fgRes = isMulti ? R.color.on_multi_container : R.color.on_private_container;
            }
            chip.setTextColor(ContextCompat.getColor(this, fgRes));
            chip.setChipBackgroundColorResource(bgRes);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(10);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                if (targetPublic) {
                    targetPublic = false;
                    selectedSessionIds.clear();
                    selectedSessionIds.add(p.sessionId);
                } else if (selectedSessionIds.contains(p.sessionId)) {
                    selectedSessionIds.remove(p.sessionId);
                    if (selectedSessionIds.isEmpty()) targetPublic = true;
                } else {
                    selectedSessionIds.add(p.sessionId);
                    if (selectedSessionIds.size() >= currentPeers.size() && currentPeers.size() > 1) {
                        targetPublic = true;
                        selectedSessionIds.clear();
                    }
                }
                updateComposeHint();
                onPeersUpdated(new ArrayList<>(currentPeers));
            });
            peersContainer.addView(chip);
        }
        updateComposeHint();
    }

    private void updateWelcomeVisibility() {
        if (welcomeCard != null) {
            welcomeCard.setVisibility(activityItems.size() <= 1 ? View.VISIBLE : View.GONE);
        }
    }

    @Override
    public void onActivityAdded(SyncForegroundService.ActivityEntry entry) {
        activityItems.add(entry);
        activityAdapter.notifyDataSetChanged();
        updateWelcomeVisibility();
        lvActivity.smoothScrollToPosition(activityItems.size() - 1);
    }

    @Override
    public void onTransferProgress(String filename, String peerAlias, long done, long total,
                                   boolean isUpload, boolean finished, boolean ok) {
        int pct = total > 0 ? (int) ((done * 100L) / total) : (finished ? 100 : 0);
        transferBar.setVisibility(View.VISIBLE);
        progressTransfer.setProgress(pct);
        if (finished) {
            tvTransferStatus.setText(ok ? ((isUpload ? "Sent " : "Received ") + filename) : ("Failed: " + filename));
            transferBar.postDelayed(() -> transferBar.setVisibility(View.GONE), 2500);
        } else {
            tvTransferStatus.setText((isUpload ? "Sending " : "Receiving ") + filename + " (" + pct + "%)");
        }
    }

    @Override
    public void onRemoteTypeConsentRequested(String peerAlias, String preview,
                                             SyncForegroundService.RemoteTypeDecisionCallback callback) {
        if (isFinishing() || isDestroyed()) return;
        if (remoteTypeDialog != null && remoteTypeDialog.isShowing()) {
            remoteTypeDialog.dismiss();
        }
        remoteTypeDialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Allow Remote Typing?")
                .setMessage(peerAlias + " wants to type into any focused text box on this device.\n\nPreview: \""
                        + preview + "\"\n\nAllow for this session?")
                .setCancelable(false)
                .setPositiveButton("Allow (This Session)", (d, which) -> callback.onDecision(true))
                .setNegativeButton("Deny", (d, which) -> callback.onDecision(false))
                .show();
    }

    @Override
    public void onRemoteTypeConsentDismissed() {
        if (remoteTypeDialog != null && remoteTypeDialog.isShowing()) {
            remoteTypeDialog.dismiss();
        }
        remoteTypeDialog = null;
    }
}
