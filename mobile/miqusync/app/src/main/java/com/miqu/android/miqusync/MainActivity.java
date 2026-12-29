package com.miqu.android.miqusync;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends AppCompatActivity implements SyncForegroundService.UiObserver {

    private SyncForegroundService syncService;
    private boolean bound = false;
    private AlertDialog activeConsentDialog;

    private TextView tvSessionAlias;
    private TextView tvStealthPill;
    private LinearLayout peersContainer;
    private LinearLayout contextBar;
    private ImageView ivContextIcon;
    private TextView tvContextTitle;
    private TextView tvContextText;
    private ProgressBar pairProgress;
    private MaterialButton btnContextAction;
    private LinearLayout bannerOverlay;
    private LinearLayout transferBar;
    private LinearLayout welcomeCard;
    private MaterialButton btnWelcomePrimary;
    private LinearProgressIndicator progressTransfer;
    private TextView tvTransferStatus;
    private EditText etMessage;
    private ListView lvActivity;
    private LinearLayout pickerContainer;
    private TextView tvPickerHeader;
    private ListView lvMentions;
    private LinearLayout attachmentBar;
    private TextView tvAttachmentName;
    private Uri pendingAttachmentUri;
    private String pendingAttachmentName = "";
    private String pendingAttachmentMeta = "";

    private boolean isPairing = false;
    private String lastPairError = "";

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
    private final LinkedHashSet<String> selectedSessionIds = new LinkedHashSet<>();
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
                pendingAttachmentMeta = sizeBytes >= 0 ? Formatter.formatShortFileSize(this, sizeBytes) : "Ready";
                tvAttachmentName.setText(pendingAttachmentName + " (" + pendingAttachmentMeta + ")");
                attachmentBar.setVisibility(View.VISIBLE);
            });

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            SyncForegroundService.LocalBinder binder = (SyncForegroundService.LocalBinder) service;
            syncService = binder.getService();
            bound = true;
            syncService.setUiObserver(MainActivity.this);
            syncService.setUiVisible(true);

            SyncProtocol proto = syncService.getProtocol();
            updatePrivacyBadge();

            activityItems.clear();
            activityItems.addAll(syncService.getActivityLogSnapshot());
            activityAdapter.notifyDataSetChanged();
            updateWelcomeCard();
            onPeersUpdated(proto.getPeersSnapshot());
            if (hasWindowFocus() && syncService.isAutoClipboard()) {
                tvSessionAlias.post(() -> {
                    if (syncService != null && syncService.isAutoClipboard()) {
                        syncService.readAndBroadcastClipboard();
                    }
                });
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            bound = false;
            syncService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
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
        tvStealthPill = findViewById(R.id.tvStealthPill);
        peersContainer = findViewById(R.id.peersContainer);
        contextBar = findViewById(R.id.contextBar);
        ivContextIcon = findViewById(R.id.ivContextIcon);
        tvContextTitle = findViewById(R.id.tvContextTitle);
        tvContextText = findViewById(R.id.tvContextText);
        pairProgress = findViewById(R.id.pairProgress);
        btnContextAction = findViewById(R.id.btnContextAction);
        bannerOverlay = findViewById(R.id.bannerOverlay);
        transferBar = findViewById(R.id.transferBar);
        welcomeCard = findViewById(R.id.welcomeCard);
        btnWelcomePrimary = findViewById(R.id.btnWelcomePrimary);
        progressTransfer = findViewById(R.id.progressTransfer);
        tvTransferStatus = findViewById(R.id.tvTransferStatus);
        etMessage = findViewById(R.id.etMessage);
        lvActivity = findViewById(R.id.lvActivity);
        pickerContainer = findViewById(R.id.pickerContainer);
        tvPickerHeader = findViewById(R.id.tvPickerHeader);
        lvMentions = findViewById(R.id.lvMentions);
        attachmentBar = findViewById(R.id.attachmentBar);
        tvAttachmentName = findViewById(R.id.tvAttachmentName);

        setupAdapters();
        setupListeners();
        requestRuntimePermissions();
        updateTargetUi();

        Intent svcIntent = new Intent(this, SyncForegroundService.class);
        ContextCompat.startForegroundService(this, svcIntent);
        bindService(svcIntent, serviceConnection, Context.BIND_AUTO_CREATE);
    }

    private void setupAdapters() {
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
                ImageView ivScopeIcon = row.findViewById(R.id.ivItemScopeIcon);
                TextView tvTitle = row.findViewById(R.id.tvItemTitle);
                TextView tvDeviceSub = row.findViewById(R.id.tvItemDeviceSub);
                TextView tvTime = row.findViewById(R.id.tvItemTime);
                LinearLayout attachCard = row.findViewById(R.id.bubbleAttachCard);
                ImageView ivAttachIcon = row.findViewById(R.id.ivBubbleAttachIcon);
                TextView tvAttachName = row.findViewById(R.id.tvBubbleAttachName);
                TextView tvAttachMeta = row.findViewById(R.id.tvBubbleAttachMeta);
                TextView tvSub = row.findViewById(R.id.tvItemSubtitle);

                tvTitle.setText(e.title);
                boolean hasDeviceSub = e.deviceSub != null && !e.deviceSub.isEmpty();
                tvDeviceSub.setVisibility(hasDeviceSub ? View.VISIBLE : View.GONE);
                tvDeviceSub.setText(e.deviceSub);
                tvTime.setText(e.timestamp);

                boolean hasAttach = e.attachmentName != null && !e.attachmentName.isEmpty();
                attachCard.setVisibility(hasAttach ? View.VISIBLE : View.GONE);
                if (hasAttach) {
                    tvAttachName.setText(e.attachmentName);
                    tvAttachMeta.setText(e.attachmentMeta.isEmpty() ? "File" : e.attachmentMeta);
                }

                boolean hasText = e.subtitle != null && !e.subtitle.isEmpty();
                tvSub.setVisibility(hasText ? View.VISIBLE : View.GONE);
                tvSub.setText(e.subtitle);

                boolean isTrusted = e.scope == SyncForegroundService.Scope.TRUSTED;
                boolean isPrivateLike = isTrusted || e.scope == SyncForegroundService.Scope.PRIVATE;
                if (isTrusted) {
                    ivScopeIcon.setVisibility(View.VISIBLE);
                    ivScopeIcon.setImageResource(R.drawable.ic_lock);
                } else if (e.scope == SyncForegroundService.Scope.PUBLIC) {
                    ivScopeIcon.setVisibility(View.VISIBLE);
                    ivScopeIcon.setImageResource(R.drawable.ic_wifi_24);
                } else {
                    ivScopeIcon.setVisibility(View.GONE);
                }

                LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) bubble.getLayoutParams();
                float density = getResources().getDisplayMetrics().density;
                int marginLarge = (int) (52 * density);
                int padH = (int) (14 * density);
                int padV = (int) (9 * density);

                if (e.kind == SyncForegroundService.EntryKind.SENT) {
                    wrapper.setGravity(Gravity.END);
                    bubble.setPadding(padH, padV, padH, padV);
                    headerRow.setVisibility(View.VISIBLE);
                    int fgColor;
                    if (isPrivateLike) {
                        bubble.setBackgroundResource(R.drawable.bg_bubble_sent_private);
                        fgColor = ContextCompat.getColor(MainActivity.this, R.color.on_private_container);
                    } else if (e.scope == SyncForegroundService.Scope.MULTI) {
                        bubble.setBackgroundResource(R.drawable.bg_bubble_sent_multi);
                        fgColor = ContextCompat.getColor(MainActivity.this, R.color.on_multi_container);
                    } else {
                        bubble.setBackgroundResource(R.drawable.bg_bubble_sent);
                        fgColor = ContextCompat.getColor(MainActivity.this, R.color.on_primary_container);
                    }
                    ivScopeIcon.setColorFilter(fgColor);
                    ivAttachIcon.setColorFilter(fgColor);
                    tvTitle.setTextColor(fgColor);
                    tvDeviceSub.setTextColor(fgColor);
                    tvTime.setTextColor(fgColor);
                    tvSub.setTextColor(fgColor);
                    tvAttachName.setTextColor(fgColor);
                    tvAttachMeta.setTextColor(fgColor);
                    tvSub.setTextSize(14f);
                    tvSub.setGravity(Gravity.START);
                    lp.setMargins(marginLarge, 0, 0, 0);
                } else if (e.kind == SyncForegroundService.EntryKind.RECEIVED) {
                    wrapper.setGravity(Gravity.START);
                    bubble.setBackgroundResource(isPrivateLike
                            ? R.drawable.bg_bubble_received_private
                            : R.drawable.bg_bubble_received);
                    bubble.setPadding(padH, padV, padH, padV);
                    headerRow.setVisibility(View.VISIBLE);
                    int titleColor = ContextCompat.getColor(MainActivity.this,
                            isPrivateLike ? R.color.private_accent : R.color.primary);
                    int textPrimary = ContextCompat.getColor(MainActivity.this, R.color.text_primary);
                    int textSec = ContextCompat.getColor(MainActivity.this, R.color.text_secondary);
                    ivScopeIcon.setColorFilter(titleColor);
                    ivAttachIcon.setColorFilter(titleColor);
                    tvTitle.setTextColor(titleColor);
                    tvDeviceSub.setTextColor(textSec);
                    tvTime.setTextColor(textSec);
                    tvSub.setTextColor(textPrimary);
                    tvAttachName.setTextColor(textPrimary);
                    tvAttachMeta.setTextColor(textSec);
                    tvSub.setTextSize(14f);
                    tvSub.setGravity(Gravity.START);
                    lp.setMargins(0, 0, marginLarge, 0);
                } else {
                    wrapper.setGravity(Gravity.CENTER_HORIZONTAL);
                    bubble.setBackgroundResource(R.drawable.bg_bubble_system);
                    bubble.setPadding((int) (12 * density), (int) (5 * density), (int) (12 * density), (int) (5 * density));
                    headerRow.setVisibility(View.GONE);
                    attachCard.setVisibility(View.GONE);
                    tvSub.setVisibility(View.VISIBLE);
                    tvSub.setText(e.subtitle);
                    tvSub.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.text_secondary));
                    tvSub.setTextSize(11.5f);
                    tvSub.setGravity(Gravity.CENTER);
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
                    tvAct.setText("Run");
                } else if (item.kind == PickerKind.MENTION) {
                    if (item.isPublic) tvAct.setText("Nearby");
                    else if (item.peer != null && item.peer.isTrusted) tvAct.setText("mTLS");
                    else tvAct.setText("LAN");
                } else {
                    tvAct.setText(item.remoteApp != null ? "Launch" : "...");
                }
                return row;
            }
        };
        lvMentions.setAdapter(pickerAdapter);
        lvMentions.setOnItemClickListener((parent, view, position, id) -> onPickerItemClicked(position));
    }

    private void setupListeners() {
        findViewById(R.id.btnScan).setOnClickListener(v -> triggerScan());
        findViewById(R.id.btnSettings).setOnClickListener(v -> showSettingsSheet());
        findViewById(R.id.btnActions).setOnClickListener(v -> showActionsSheet());

        findViewById(R.id.btnGrantOverlay).setOnClickListener(v -> {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });

        findViewById(R.id.btnClearAttachment).setOnClickListener(v -> {
            pendingAttachmentUri = null;
            attachmentBar.setVisibility(View.GONE);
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
    }

    private void showActionsSheet() {
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.bottom_sheet_actions, null);
        sheet.setContentView(view);

        SyncProtocol.PeerInfo sel = getPrimarySelectedPeer();
        TextView tvTarget = view.findViewById(R.id.tvActionsTarget);
        if (sel != null) {
            tvTarget.setText((sel.isTrusted ? "Encrypted mTLS · " : "Nearby · ") + sel.alias);
        } else {
            tvTarget.setText("All Nearby devices on Wi-Fi");
        }

        view.findViewById(R.id.actSendFile).setOnClickListener(v -> {
            sheet.dismiss();
            filePickerLauncher.launch("*/*");
        });
        view.findViewById(R.id.actLaunchApp).setOnClickListener(v -> {
            sheet.dismiss();
            SyncProtocol.PeerInfo target = findFirstOnlineTrustedOrSelected();
            if (target == null) {
                Toast.makeText(this, "Pair a device first to launch apps remotely", Toast.LENGTH_SHORT).show();
                return;
            }
            String next = "/launch @" + target.alias + " ";
            etMessage.setText(next);
            etMessage.setSelection(next.length());
            ensureRemoteAppsLoaded(target);
            etMessage.requestFocus();
            updateInlinePicker();
        });
        view.findViewById(R.id.actRemoteType).setOnClickListener(v -> {
            sheet.dismiss();
            SyncProtocol.PeerInfo target = findFirstOnlineTrustedOrSelected();
            if (target == null) {
                Toast.makeText(this, "Pair a device first to use remote typing", Toast.LENGTH_SHORT).show();
                return;
            }
            String next = "/type @" + target.alias + " ";
            etMessage.setText(next);
            etMessage.setSelection(next.length());
            etMessage.requestFocus();
        });
        view.findViewById(R.id.actPair).setOnClickListener(v -> {
            sheet.dismiss();
            if (sel != null && !sel.isTrusted) {
                startPairing(sel);
            } else {
                SyncProtocol.PeerInfo firstNearby = null;
                for (SyncProtocol.PeerInfo p : currentPeers) {
                    if (!p.isTrusted) { firstNearby = p; break; }
                }
                if (firstNearby != null) startPairing(firstNearby);
                else showSettingsSheet();
            }
        });
        view.findViewById(R.id.actCommands).setOnClickListener(v -> {
            sheet.dismiss();
            etMessage.setText("/");
            etMessage.setSelection(1);
            etMessage.requestFocus();
            updateInlinePicker();
        });

        sheet.show();
    }

    private void showSettingsSheet() {
        if (syncService == null) return;
        SyncProtocol proto = syncService.getProtocol();
        BottomSheetDialog sheet = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.bottom_sheet_settings, null);
        sheet.setContentView(view);

        String fp = proto.getIdentityFp();
        String shortFp = fp.length() >= 12 ? fp.substring(0, 12) : fp;
        ((TextView) view.findViewById(R.id.tvSheetIdentity))
                .setText("Keystore ID: " + shortFp + " · Nearby :" + proto.getTcpPort() + " · mTLS :" + proto.getTrustedPort());

        MaterialSwitch swDisc = view.findViewById(R.id.switchDiscoverable);
        swDisc.setChecked(proto.isNearbyDiscoverable());
        swDisc.setOnCheckedChangeListener((b, checked) -> {
            proto.setNearbyDiscoverable(checked);
            updatePrivacyBadge();
        });

        MaterialSwitch swClip = view.findViewById(R.id.switchSheetAutoClip);
        TextView tvClipDesc = view.findViewById(R.id.tvSheetAutoClipDesc);
        TextView tvClipGuide = view.findViewById(R.id.tvSheetAutoClipGuide);

        Runnable updateClipUi = () -> {
            boolean enabled = syncService.isAutoClipboard();
            boolean silentReady = syncService.hasSilentClipboardAccess();
            if (!enabled) {
                tvClipDesc.setText("Paused. Only shared with paired My Devices over encrypted mTLS.");
                tvClipGuide.setText("How Phone → PC sync works & silent setup");
            } else if (silentReady) {
                tvClipDesc.setText("Paired mTLS only. Silent background sync is active via READ_LOGS + overlay (brief invisible focus grab on copy).");
                tvClipGuide.setText("Silent sync active · View details & revert guide");
            } else {
                tvClipDesc.setText("Paired mTLS only. PC → Phone is automatic. Android 10+ blocks background Phone → PC reads — use \"Send Clipboard\" in the notification, or open this app.");
                tvClipGuide.setText("Enable optional silent background sync →");
            }
        };

        swClip.setChecked(syncService.isAutoClipboard());
        updateClipUi.run();
        swClip.setOnCheckedChangeListener((b, checked) -> {
            syncService.setAutoClipboard(checked);
            updateClipUi.run();
        });
        tvClipGuide.setOnClickListener(v -> showClipboardSyncGuideDialog());

        view.findViewById(R.id.btnSheetStopService).setOnClickListener(v -> {
            sheet.dismiss();
            SyncForegroundService svc = syncService;
            if (bound) {
                if (svc != null) svc.setUiObserver(null);
                try { unbindService(serviceConnection); } catch (Exception ignored) {}
                bound = false;
                syncService = null;
            }
            if (svc != null) {
                svc.requestShutdown();
            } else {
                stopService(new Intent(this, SyncForegroundService.class));
            }
            finishAndRemoveTask();
        });

        LinearLayout list = view.findViewById(R.id.sheetTrustedList);
        TextView tvNone = view.findViewById(R.id.tvSheetNoTrusted);
        List<SyncProtocol.PeerInfo> trusted = proto.getTrustedPeersSnapshot();
        tvNone.setVisibility(trusted.isEmpty() ? View.VISIBLE : View.GONE);

        float d = getResources().getDisplayMetrics().density;
        for (SyncProtocol.PeerInfo p : trusted) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.bg_card_tonal);
            int pad = (int) (14 * d);
            row.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = (int) (8 * d);
            row.setLayoutParams(rlp);

            ImageView icon = new ImageView(this);
            icon.setImageResource("android".equals(p.platform) ? R.drawable.ic_phone_24 : R.drawable.ic_computer_24);
            icon.setColorFilter(ContextCompat.getColor(this, p.online ? R.color.private_accent : R.color.text_secondary));
            icon.setBackgroundResource(R.drawable.bg_icon_badge);
            icon.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this,
                    p.online ? R.color.private_container : R.color.surface_variant)));
            int ip = (int) (8 * d);
            icon.setPadding(ip, ip, ip, ip);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams((int) (36 * d), (int) (36 * d));
            ilp.setMarginEnd((int) (12 * d));
            icon.setLayoutParams(ilp);

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvName = new TextView(this);
            tvName.setText(p.alias);
            tvName.setTextColor(ContextCompat.getColor(this, R.color.text_primary));
            tvName.setTextSize(14f);
            tvName.setTypeface(null, android.graphics.Typeface.BOLD);

            TextView tvSub = new TextView(this);
            tvSub.setText(p.online ? ("Online · mTLS · " + p.ip) : "Offline (paired)");
            tvSub.setTextColor(ContextCompat.getColor(this, p.online ? R.color.private_accent : R.color.text_secondary));
            tvSub.setTextSize(12f);

            col.addView(tvName);
            col.addView(tvSub);

            MaterialButton btnUnpair = new MaterialButton(this, null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            btnUnpair.setText("Unpair");
            btnUnpair.setTextSize(12f);
            btnUnpair.setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                    .setTitle("Unpair " + p.alias + "?")
                    .setMessage("This revokes its encrypted mTLS access. You can pair again anytime.")
                    .setPositiveButton("Unpair", (di, w) -> {
                        proto.unpairDevice(p.identityFp);
                        sheet.dismiss();
                    })
                    .setNegativeButton("Cancel", null)
                    .show());

            row.addView(icon);
            row.addView(col);
            row.addView(btnUnpair);
            list.addView(row);
        }

        sheet.show();
    }

    private void showClipboardSyncGuideDialog() {
        boolean readLogs = checkSelfPermission(Manifest.permission.READ_LOGS) == PackageManager.PERMISSION_GRANTED;
        boolean overlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this);
        String adbCmd = "adb shell pm grant " + getPackageName() + " android.permission.READ_LOGS";

        String msg = "Android 10+ blocks apps from reading the clipboard in the background (while PC → Phone writes work automatically).\n\n"
                + "Default (no setup):\n"
                + "• Tap \"Send Clipboard\" in the MiquSync notification, or open MiquSync.\n\n"
                + "Optional silent sync (KDE Connect method):\n"
                + "• Overlay permission: " + (overlay ? "Granted ✓" : "Not granted") + "\n"
                + "• READ_LOGS permission: " + (readLogs ? "Granted ✓" : "Not granted") + "\n\n"
                + "Grant once via ADB:\n" + adbCmd + "\n\n"
                + "Note: Uses a brief invisible focus grab on copy; some Android 13–16 builds prompt once to confirm log access. "
                + "Revoke anytime with:\n"
                + "adb shell pm revoke " + getPackageName() + " android.permission.READ_LOGS";

        MaterialAlertDialogBuilder dlg = new MaterialAlertDialogBuilder(this)
                .setTitle("Clipboard Sync Guide")
                .setMessage(msg)
                .setPositiveButton("Copy ADB cmd", (d, w) -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(android.content.ClipData.newPlainText("ADB command", adbCmd));
                        Toast.makeText(this, "ADB command copied", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", null);
        if (!overlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            dlg.setNeutralButton("Overlay settings", (d, w) -> {
                Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            });
        }
        dlg.show();
    }

    private void updatePrivacyBadge() {
        if (syncService == null || tvStealthPill == null) return;
        boolean vis = syncService.getProtocol().isNearbyDiscoverable();
        tvStealthPill.setVisibility(vis ? View.GONE : View.VISIBLE);
    }

    private void startPairing(SyncProtocol.PeerInfo peer) {
        if (syncService == null || peer == null || peer.isTrusted || isPairing) return;
        isPairing = true;
        lastPairError = "";
        updateTargetUi();

        syncService.getProtocol().pairWithPeer(peer, (ok, err) -> runOnUiThread(() -> {
            isPairing = false;
            if (!ok) {
                lastPairError = (err != null && !err.isEmpty()) ? err : "Connection failed";
                Toast.makeText(this, "Pairing failed: " + lastPairError, Toast.LENGTH_LONG).show();
            } else {
                lastPairError = "";
                Toast.makeText(this, "Paired with " + peer.alias, Toast.LENGTH_SHORT).show();
            }
            updateTargetUi();
        }));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            bannerOverlay.setVisibility(Settings.canDrawOverlays(this) ? View.GONE : View.VISIBLE);
        }
        if (syncService != null) {
            syncService.setUiVisible(true);
            syncService.ensureClipboardLogWatcher();
        }
    }

    @Override
    protected void onPause() {
        if (syncService != null) {
            syncService.setUiVisible(false);
        }
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && syncService != null && syncService.isAutoClipboard()) {
            tvSessionAlias.post(() -> {
                if (syncService != null && syncService.isAutoClipboard()) {
                    syncService.readAndBroadcastClipboard();
                }
            });
        }
    }

    @Override
    protected void onDestroy() {
        dismissActiveDialog();
        if (bound) {
            if (syncService != null) {
                syncService.setUiVisible(false);
                syncService.setUiObserver(null);
            }
            unbindService(serviceConnection);
            bound = false;
        }
        super.onDestroy();
    }

    private void dismissActiveDialog() {
        if (activeConsentDialog != null && activeConsentDialog.isShowing()) {
            activeConsentDialog.dismiss();
        }
        activeConsentDialog = null;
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
            Toast.makeText(this, "Scanning Wi-Fi…", Toast.LENGTH_SHORT).show();
        }
    }

    private SyncProtocol.PeerInfo getPrimarySelectedPeer() {
        if (targetPublic) return null;
        List<SyncProtocol.PeerInfo> sel = getSelectedPeersList();
        return sel.isEmpty() ? null : sel.get(0);
    }

    private SyncProtocol.PeerInfo findFirstOnlineTrustedOrSelected() {
        SyncProtocol.PeerInfo sel = getPrimarySelectedPeer();
        if (sel != null && sel.isTrusted && sel.online) return sel;
        for (SyncProtocol.PeerInfo p : currentPeers) {
            if (p.isTrusted && p.online) return p;
        }
        return null;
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
        SyncProtocol.PeerInfo match = null;
        for (SyncProtocol.PeerInfo p : currentPeers) {
            String pLow = p.alias.toLowerCase(Locale.ROOT);
            int dotIdx = pLow.indexOf(" · ");
            String shortName = dotIdx > 0 ? pLow.substring(0, dotIdx).trim() : pLow;
            if (shortName.equals(wLow)) {
                if (match != null) return null;
                match = p;
            }
        }
        return match;
    }

    private void updateTargetUi() {
        SyncProtocol.PeerInfo sel = getPrimarySelectedPeer();
        if (sel == null) {
            etMessage.setHint("Message All Nearby…");
            contextBar.setVisibility(View.GONE);
            pairProgress.setVisibility(View.GONE);
            return;
        }

        contextBar.setVisibility(View.VISIBLE);
        if (sel.isTrusted) {
            etMessage.setHint("Message " + sel.alias + "…");
            contextBar.setBackgroundResource(R.drawable.bg_card_trusted);
            int fg = ContextCompat.getColor(this, R.color.on_private_container);
            int accent = ContextCompat.getColor(this, R.color.private_accent);
            ivContextIcon.setImageResource(R.drawable.ic_lock);
            ivContextIcon.setColorFilter(accent);
            tvContextTitle.setText(sel.alias + " · Encrypted mTLS");
            tvContextTitle.setTextColor(fg);
            tvContextText.setText(sel.online ? "Auto-clip & instant files active" : "Currently offline");
            tvContextText.setTextColor(fg);
            pairProgress.setVisibility(View.GONE);
            btnContextAction.setEnabled(true);
            btnContextAction.setText("Actions");
            btnContextAction.setBackgroundTintList(ColorStateList.valueOf(accent));
            btnContextAction.setTextColor(ContextCompat.getColor(this, R.color.on_primary));
            btnContextAction.setOnClickListener(v -> showActionsSheet());
        } else {
            String shortName = SyncForegroundService.extractDeviceName(sel.alias);
            if (shortName.isEmpty()) shortName = sel.alias;
            etMessage.setHint("Message " + shortName + "…");
            contextBar.setBackgroundResource(R.drawable.bg_card_nearby);
            int fg = ContextCompat.getColor(this, R.color.on_primary_container);
            int primary = ContextCompat.getColor(this, R.color.primary);
            ivContextIcon.setImageResource(R.drawable.ic_shield_check_24);
            ivContextIcon.setColorFilter(primary);
            tvContextTitle.setText(sel.alias);
            tvContextTitle.setTextColor(fg);
            if (isPairing) {
                tvContextText.setText("Waiting for 6-digit code confirmation…");
                tvContextText.setTextColor(fg);
                pairProgress.setVisibility(View.VISIBLE);
                btnContextAction.setEnabled(false);
                btnContextAction.setText("Pairing…");
            } else if (!lastPairError.isEmpty()) {
                tvContextText.setText("Pair failed: " + lastPairError);
                tvContextText.setTextColor(ContextCompat.getColor(this, R.color.status_error));
                pairProgress.setVisibility(View.GONE);
                btnContextAction.setEnabled(true);
                btnContextAction.setText("Retry");
            } else {
                tvContextText.setText("Nearby LAN · Files ask first · Tap Pair for auto-sync");
                tvContextText.setTextColor(fg);
                pairProgress.setVisibility(View.GONE);
                btnContextAction.setEnabled(true);
                btnContextAction.setText("Pair");
            }
            btnContextAction.setBackgroundTintList(ColorStateList.valueOf(primary));
            btnContextAction.setTextColor(ContextCompat.getColor(this, R.color.on_primary));
            btnContextAction.setOnClickListener(v -> startPairing(sel));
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
            res.isPublic = false;
            return res;
        }

        if (targetPublic) {
            res.isPublic = true;
        } else {
            List<SyncProtocol.PeerInfo> sel = getSelectedPeersList();
            if (!sel.isEmpty()) {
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
        if (!peer.isTrusted) {
            Toast.makeText(this, "Pair with " + peer.alias + " first", Toast.LENGTH_SHORT).show();
            return;
        }
        if (remoteAppsCache.containsKey(peer.sessionId)) return;
        if (peer.sessionId.equals(fetchingSessionId)) return;
        fetchingSessionId = peer.sessionId;
        syncService.getProtocol().fetchRemoteApps(peer, (ok, apps, err) -> runOnUiThread(() -> {
            if (peer.sessionId.equals(fetchingSessionId)) fetchingSessionId = "";
            if (!ok) {
                Toast.makeText(this, "Could not load apps: " + err, Toast.LENGTH_SHORT).show();
                return;
            }
            remoteAppsCache.put(peer.sessionId, apps);
            updateInlinePicker();
        }));
    }

    private void updateInlinePicker() {
        String text = etMessage.getText().toString();
        String trimmedStart = text.trim();

        if (text.startsWith("/")) {
            String low = text.toLowerCase(Locale.ROOT);
            boolean isLaunchCmd = low.startsWith("/launch ") || low.startsWith("/apps ");
            if (isLaunchCmd) {
                int spaceIdx = text.indexOf(' ');
                String cmdPrefix = text.substring(0, spaceIdx + 1);
                String rest = text.substring(spaceIdx + 1).trim();

                if (rest.startsWith("@")) {
                    String afterAt = rest.substring(1);
                    SyncProtocol.PeerInfo targetPeer = findPeerByAliasPrefix(afterAt);
                    if (targetPeer != null && (afterAt.length() == targetPeer.alias.length()
                            || afterAt.charAt(targetPeer.alias.length()) == ' ')) {
                        String appQuery = afterAt.length() > targetPeer.alias.length()
                                ? afterAt.substring(targetPeer.alias.length() + 1).trim().toLowerCase(Locale.ROOT)
                                : "";
                        showRemoteAppPicker(targetPeer, appQuery);
                        return;
                    }
                    showTrustedPeerPicker(afterAt.toLowerCase(Locale.ROOT), cmdPrefix);
                    return;
                }
                showTrustedPeerPicker(rest.toLowerCase(Locale.ROOT), cmdPrefix);
                return;
            }

            if (!trimmedStart.contains(" ")) {
                String q = trimmedStart.substring(1).toLowerCase(Locale.ROOT);
                pickerItems.clear();
                addCommandOption("/pair", "Pair selected Nearby device (6-digit code)", q);
                addCommandOption("/type", "Type text on a paired device (mTLS)", q);
                addCommandOption("/launch", "Launch an app on a paired device (mTLS)", q);
                addCommandOption("/apps", "Browse remote apps on a paired device", q);
                addCommandOption("/autoclip", "Toggle auto-clipboard sync", q);
                addCommandOption("/scan", "Scan Wi-Fi for devices", q);
                addCommandOption("/file", "Attach a file to send", q);
                showPicker("Commands");
                return;
            }

            if (!low.startsWith("/type ")) {
                pickerContainer.setVisibility(View.GONE);
                return;
            }
        }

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

    private void showTrustedPeerPicker(String query, String commandPrefix) {
        pickerItems.clear();
        for (SyncProtocol.PeerInfo p : currentPeers) {
            if (!p.isTrusted || !p.online) continue;
            if (query.isEmpty() || p.alias.toLowerCase(Locale.ROOT).contains(query)) {
                PickerItem item = new PickerItem();
                item.kind = PickerKind.MENTION;
                item.isPublic = false;
                item.title = p.alias;
                item.subtitle = p.platform + " · mTLS · " + p.ip;
                item.token = commandPrefix + "@" + p.alias + " ";
                item.peer = p;
                pickerItems.add(item);
            }
        }
        showPicker("Select paired device");
    }

    private void showPeerPicker(String query, boolean includeAll, String commandPrefix) {
        pickerItems.clear();
        if (includeAll && (query.isEmpty() || "all".contains(query))) {
            PickerItem item = new PickerItem();
            item.kind = PickerKind.MENTION;
            item.isPublic = true;
            item.title = "All Nearby";
            item.subtitle = "Unpaired devices on Wi-Fi";
            item.token = "@all ";
            pickerItems.add(item);
        }
        for (SyncProtocol.PeerInfo p : currentPeers) {
            if (query.isEmpty() || p.alias.toLowerCase(Locale.ROOT).contains(query)) {
                PickerItem item = new PickerItem();
                item.kind = PickerKind.MENTION;
                item.isPublic = false;
                item.title = p.alias;
                item.subtitle = (p.isTrusted ? "My Device · mTLS · " : "Nearby · ") + p.ip;
                item.token = (commandPrefix != null ? commandPrefix : "") + "@" + p.alias + " ";
                item.peer = p;
                pickerItems.add(item);
            }
        }
        showPicker(commandPrefix != null ? "Select device" : "Send to");
    }

    private void showRemoteAppPicker(SyncProtocol.PeerInfo peer, String query) {
        ensureRemoteAppsLoaded(peer);
        List<SyncProtocol.RemoteAppInfo> cached = remoteAppsCache.get(peer.sessionId);
        pickerItems.clear();
        if (cached == null) {
            PickerItem loading = new PickerItem();
            loading.kind = PickerKind.REMOTE_APP;
            loading.peer = peer;
            loading.title = "Loading apps on " + peer.alias + "…";
            loading.subtitle = "Fetching over mTLS";
            pickerItems.add(loading);
            showPicker("Apps on " + peer.alias);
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
                item.subtitle = app.id;
                pickerItems.add(item);
                if (pickerItems.size() >= 30) break;
            }
        }
        showPicker("Apps on " + peer.alias + " (" + pickerItems.size() + ")");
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
                    || cmd.equals("/autoclip") || cmd.equals("/pair")) {
                etMessage.setText("");
                pickerContainer.setVisibility(View.GONE);
                executeSlashCommand(cmd);
                return;
            }
            if (cmd.equals("/type")) {
                etMessage.setText("/type ");
                etMessage.setSelection(6);
                pickerContainer.setVisibility(View.GONE);
                return;
            }
            SyncProtocol.PeerInfo target = findFirstOnlineTrustedOrSelected();
            if (target != null) {
                String next = cmd + " @" + target.alias + " ";
                etMessage.setText(next);
                etMessage.setSelection(next.length());
                ensureRemoteAppsLoaded(target);
            } else {
                etMessage.setText(cmd + " ");
                etMessage.setSelection(cmd.length() + 1);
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
            selectedSessionIds.clear();
            selectedSessionIds.add(item.peer.sessionId);
            onPeersUpdated(new ArrayList<>(currentPeers));
        }
        updateTargetUi();
        pickerContainer.setVisibility(View.GONE);
    }

    private void launchRemoteAppFromChat(SyncProtocol.PeerInfo peer, SyncProtocol.RemoteAppInfo app) {
        if (syncService == null) return;
        syncService.getProtocol().launchRemoteApp(peer, app.id, (ok, err) -> runOnUiThread(() -> {
            if (ok) {
                syncService.pushActivity(peer.alias, "mTLS", "Launched " + app.name,
                        SyncForegroundService.EntryKind.SENT, SyncForegroundService.Scope.TRUSTED, "", "");
            } else {
                Toast.makeText(this, "Launch failed: " + err, Toast.LENGTH_SHORT).show();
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
        if (low.equals("/pair")) {
            SyncProtocol.PeerInfo target = getPrimarySelectedPeer();
            if (target == null || target.isTrusted) {
                target = null;
                for (SyncProtocol.PeerInfo p : currentPeers) {
                    if (!p.isTrusted) { target = p; break; }
                }
            }
            if (target == null) Toast.makeText(this, "No Nearby device found to pair", Toast.LENGTH_SHORT).show();
            else startPairing(target);
            return true;
        }
        if (low.equals("/autoclip") || low.startsWith("/autoclip ")) {
            if (syncService != null) {
                boolean next = low.endsWith("on") ? true : (low.endsWith("off") ? false : !syncService.isAutoClipboard());
                syncService.setAutoClipboard(next);
                Toast.makeText(this, next ? "Auto-clip ON (My Devices)" : "Auto-clip OFF", Toast.LENGTH_SHORT).show();
            }
            return true;
        }
        if (low.equals("/file")) {
            filePickerLauncher.launch("*/*");
            return true;
        }
        if (low.equals("/type") || low.startsWith("/type ")) {
            String rest = trimmed.length() > 5 ? trimmed.substring(5).trim() : "";
            TargetResult tr = resolveTarget(rest);
            if (tr.cleanText.isEmpty()) {
                Toast.makeText(this, "Usage: /type @device <text>", Toast.LENGTH_SHORT).show();
                return true;
            }
            if (syncService == null || tr.peers.isEmpty()) {
                Toast.makeText(this, "Select a paired device first", Toast.LENGTH_SHORT).show();
                return true;
            }
            for (SyncProtocol.PeerInfo p : tr.peers) {
                if (!p.isTrusted) {
                    Toast.makeText(this, "Pair with " + p.alias + " first", Toast.LENGTH_SHORT).show();
                    continue;
                }
                syncService.pushActivity(p.alias, "mTLS", "Typed: " + tr.cleanText,
                        SyncForegroundService.EntryKind.SENT, SyncForegroundService.Scope.TRUSTED, "", "");
                syncService.getProtocol().sendRemoteType(p, tr.cleanText, "private", (ok, err) -> {
                    if (!ok) runOnUiThread(() -> Toast.makeText(this, "Remote type failed: " + err, Toast.LENGTH_SHORT).show());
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
                Toast.makeText(this, "Unknown device", Toast.LENGTH_SHORT).show();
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
                Toast.makeText(this, "No matching app", Toast.LENGTH_SHORT).show();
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

        TargetResult tr = resolveTarget(raw);
        if (tr.isPublic && syncService.getProtocol().getNearbyPeersSnapshot().isEmpty()) {
            Toast.makeText(this, "No Nearby devices online — tap Scan", Toast.LENGTH_SHORT).show();
            return;
        }

        SyncForegroundService.Scope scope;
        String targetTitle;
        String targetDeviceSub;
        if (tr.isPublic) {
            scope = SyncForegroundService.Scope.PUBLIC;
            targetTitle = "All Nearby";
            targetDeviceSub = "Wi-Fi";
        } else if (tr.peers.size() == 1) {
            SyncProtocol.PeerInfo p = tr.peers.get(0);
            scope = p.isTrusted ? SyncForegroundService.Scope.TRUSTED : SyncForegroundService.Scope.PRIVATE;
            targetTitle = p.isTrusted ? p.alias : SyncForegroundService.extractRandomName(p.alias);
            targetDeviceSub = p.isTrusted ? "mTLS" : SyncForegroundService.extractDeviceName(p.alias);
        } else {
            scope = SyncForegroundService.Scope.MULTI;
            StringBuilder sbNames = new StringBuilder();
            for (int i = 0; i < tr.peers.size(); i++) {
                if (i > 0) sbNames.append(", ");
                SyncProtocol.PeerInfo p = tr.peers.get(i);
                sbNames.append(p.isTrusted ? p.alias : SyncForegroundService.extractRandomName(p.alias));
            }
            targetTitle = sbNames.toString();
            targetDeviceSub = "";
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
                syncService.getProtocol().broadcastFileNearby(fileUri);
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
                syncService.getProtocol().broadcastChatNearby(tr.cleanText,
                        () -> {
                            if (!hasFile) {
                                syncService.pushActivity(targetTitle, targetDeviceSub, tr.cleanText,
                                        SyncForegroundService.EntryKind.SENT, scope, "", "");
                            }
                        },
                        () -> runOnUiThread(() -> Toast.makeText(this, "No Nearby devices reached", Toast.LENGTH_SHORT).show()));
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

    private TextView makeSectionLabel(String text, int colorRes) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(ContextCompat.getColor(this, colorRes));
        tv.setTextSize(10.5f);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setLetterSpacing(0.06f);
        int end = (int) (8 * getResources().getDisplayMetrics().density);
        tv.setPadding(0, 0, end, 0);
        return tv;
    }

    private Chip makeStyledChip(String label, int iconRes, boolean selected, boolean isTrusted) {
        Chip chip = new Chip(this);
        chip.setText(label);
        chip.setChipIconResource(iconRes);
        chip.setChipIconSize(16f * getResources().getDisplayMetrics().density);
        chip.setChipIconVisible(true);
        chip.setCheckable(false);
        chip.setEnsureMinTouchTargetSize(false);
        chip.setTextSize(13f);
        chip.setChipCornerRadius(999f);

        int bgRes, fgRes, strokeRes;
        if (selected) {
            bgRes = isTrusted ? R.color.private_accent : R.color.primary;
            fgRes = R.color.on_primary;
            strokeRes = bgRes;
            chip.setChipStrokeWidth(0f);
        } else {
            bgRes = isTrusted ? R.color.private_container : R.color.surface_variant;
            fgRes = isTrusted ? R.color.on_private_container : R.color.text_primary;
            strokeRes = R.color.divider;
            chip.setChipStrokeWidth(0f);
        }
        chip.setChipBackgroundColorResource(bgRes);
        chip.setTextColor(ContextCompat.getColor(this, fgRes));
        chip.setChipIconTint(ColorStateList.valueOf(ContextCompat.getColor(this, fgRes)));
        chip.setChipStrokeColorResource(strokeRes);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd((int) (8 * getResources().getDisplayMetrics().density));
        chip.setLayoutParams(lp);
        return chip;
    }

    @Override
    public void onPeersUpdated(List<SyncProtocol.PeerInfo> allPeers) {
        currentPeers.clear();
        currentPeers.addAll(allPeers);

        List<SyncProtocol.PeerInfo> trustedOnline = new ArrayList<>();
        List<SyncProtocol.PeerInfo> nearby = new ArrayList<>();
        for (SyncProtocol.PeerInfo p : allPeers) {
            if (p.isTrusted && p.online) trustedOnline.add(p);
            else if (!p.isTrusted) nearby.add(p);
        }

        if (trustedOnline.isEmpty() && nearby.isEmpty()) {
            tvSessionAlias.setText("Searching Wi-Fi…");
        } else {
            tvSessionAlias.setText(trustedOnline.size() + " paired · " + nearby.size() + " nearby");
        }

        selectedSessionIds.removeIf(id -> {
            for (SyncProtocol.PeerInfo p : allPeers) {
                if (p.sessionId.equals(id)) return false;
            }
            return true;
        });
        if (selectedSessionIds.isEmpty()) {
            if (!trustedOnline.isEmpty()) {
                targetPublic = false;
                selectedSessionIds.add(trustedOnline.get(0).sessionId);
            } else if (nearby.size() == 1) {
                targetPublic = false;
                selectedSessionIds.add(nearby.get(0).sessionId);
            } else {
                targetPublic = true;
            }
        }

        peersContainer.removeAllViews();

        // Group 1: MY DEVICES (paired)
        if (!trustedOnline.isEmpty()) {
            peersContainer.addView(makeSectionLabel("MY DEVICES", R.color.private_accent));
            for (SyncProtocol.PeerInfo p : trustedOnline) {
                boolean sel = !targetPublic && selectedSessionIds.contains(p.sessionId);
                Chip chip = makeStyledChip(p.alias, R.drawable.ic_lock, sel, true);
                chip.setOnClickListener(v -> {
                    targetPublic = false;
                    selectedSessionIds.clear();
                    selectedSessionIds.add(p.sessionId);
                    lastPairError = "";
                    onPeersUpdated(new ArrayList<>(currentPeers));
                });
                chip.setOnLongClickListener(v -> {
                    showSettingsSheet();
                    return true;
                });
                peersContainer.addView(chip);
            }
            View sep = new View(this);
            float d = getResources().getDisplayMetrics().density;
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams((int) (1 * d), (int) (24 * d));
            slp.setMarginStart((int) (2 * d));
            slp.setMarginEnd((int) (10 * d));
            sep.setLayoutParams(slp);
            sep.setBackgroundColor(ContextCompat.getColor(this, R.color.divider));
            peersContainer.addView(sep);
        }

        // Group 2: NEARBY
        peersContainer.addView(makeSectionLabel("NEARBY", R.color.text_secondary));
        Chip allChip = makeStyledChip("All Nearby", R.drawable.ic_groups_24, targetPublic, false);
        allChip.setOnClickListener(v -> {
            targetPublic = true;
            selectedSessionIds.clear();
            lastPairError = "";
            onPeersUpdated(new ArrayList<>(currentPeers));
        });
        peersContainer.addView(allChip);

        for (SyncProtocol.PeerInfo p : nearby) {
            boolean sel = !targetPublic && selectedSessionIds.contains(p.sessionId);
            int iconRes = "android".equals(p.platform) ? R.drawable.ic_phone_24 : R.drawable.ic_computer_24;
            Chip chip = makeStyledChip(p.alias, iconRes, sel, false);
            chip.setOnClickListener(v -> {
                targetPublic = false;
                selectedSessionIds.clear();
                selectedSessionIds.add(p.sessionId);
                lastPairError = "";
                onPeersUpdated(new ArrayList<>(currentPeers));
            });
            peersContainer.addView(chip);
        }

        updateTargetUi();
        updateWelcomeCard();
    }

    private void updateWelcomeCard() {
        if (welcomeCard == null) return;
        boolean empty = activityItems.isEmpty();
        welcomeCard.setVisibility(empty ? View.VISIBLE : View.GONE);
        if (!empty) return;

        SyncProtocol.PeerInfo sel = getPrimarySelectedPeer();
        if (sel != null && !sel.isTrusted) {
            btnWelcomePrimary.setText("Pair " + sel.alias);
            btnWelcomePrimary.setOnClickListener(v -> startPairing(sel));
        } else {
            btnWelcomePrimary.setText("Scan Wi-Fi");
            btnWelcomePrimary.setOnClickListener(v -> triggerScan());
        }
    }

    @Override
    public void onActivityAdded(SyncForegroundService.ActivityEntry entry) {
        activityItems.add(entry);
        activityAdapter.notifyDataSetChanged();
        updateWelcomeCard();
        lvActivity.smoothScrollToPosition(activityItems.size() - 1);
    }

    @Override
    public void onTransferProgress(String filename, String peerAlias, long done, long total,
                                   boolean isUpload, boolean finished, boolean ok) {
        int pct = total > 0 ? (int) ((done * 100L) / total) : (finished ? 100 : 0);
        transferBar.setVisibility(View.VISIBLE);
        progressTransfer.setProgressCompat(pct, true);
        if (finished) {
            tvTransferStatus.setText(ok ? ((isUpload ? "Sent " : "Received ") + filename) : ("Failed: " + filename));
            transferBar.postDelayed(() -> transferBar.setVisibility(View.GONE), 2500);
        } else {
            tvTransferStatus.setText((isUpload ? "Sending " : "Receiving ") + filename + " · " + pct + "%");
        }
    }

    @Override
    public void onPairConfirmRequested(String peerName, String platform, String sasCode,
                                       SyncForegroundService.DecisionCallback callback) {
        if (isFinishing() || isDestroyed()) return;
        dismissActiveDialog();

        View dialogView = getLayoutInflater().inflate(R.layout.dialog_pair_sas, null);
        ((TextView) dialogView.findViewById(R.id.tvPairPeerInfo)).setText(peerName + " (" + platform + ")");
        ((TextView) dialogView.findViewById(R.id.tvPairSasCode)).setText(SyncProtocol.formatSasCode(sasCode));

        activeConsentDialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Pair Device?")
                .setView(dialogView)
                .setCancelable(false)
                .setPositiveButton("Match & Trust", (d, which) -> callback.onDecision(true))
                .setNegativeButton("Cancel", (d, which) -> callback.onDecision(false))
                .show();
    }

    @Override
    public void onIncomingFileConsentRequested(String peerAlias, String filename, long sizeBytes,
                                                 SyncForegroundService.DecisionCallback callback) {
        if (isFinishing() || isDestroyed()) return;
        dismissActiveDialog();

        String sizeStr = Formatter.formatShortFileSize(this, sizeBytes);
        activeConsentDialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Incoming File (Nearby)")
                .setMessage(peerAlias + " wants to send:\n\n" + filename + " (" + sizeStr + ")\n\nPair this device to auto-accept future files.")
                .setCancelable(false)
                .setPositiveButton("Accept", (d, which) -> callback.onDecision(true))
                .setNegativeButton("Decline", (d, which) -> callback.onDecision(false))
                .show();
    }

    @Override
    public void onConsentDismissed() {
        dismissActiveDialog();
    }

    @Override
    public void onServiceStopping() {
        dismissActiveDialog();
        if (bound) {
            try { unbindService(serviceConnection); } catch (Exception ignored) {}
            bound = false;
            syncService = null;
        }
        finishAndRemoveTask();
    }
}
