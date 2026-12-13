package com.miqu.android.search.assistant;

import android.Manifest;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;
import android.util.Log;
import android.view.Menu;
import android.view.View;
import android.view.WindowManager;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.search.R;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class VoicePlateActivity extends AppCompatActivity {
    public static final String EXTRA_ARGS = "AssistData";
    public static final String EXTRA_SETUP_ONLY = "com.miqu.android.search.EXTRA_ASSISTANT_SETUP_ONLY";
    public static final String EXTRA_INITIAL_QUERY = "com.miqu.android.search.EXTRA_INITIAL_QUERY";
    public static final String EXTRA_IS_PROCESS_TEXT = "com.miqu.android.search.EXTRA_IS_PROCESS_TEXT";
    public static final String EXTRA_OPEN_IMAGE_PICKER = "com.miqu.android.search.EXTRA_OPEN_IMAGE_PICKER";
    private static final int RECORD_AUDIO_PERMISSION_REQUEST_CODE = 700;
    private  Uri imageUri;
    private long currentSessionToken = -1L;
    private BroadcastReceiver broadcastReceiver;
    private String broadcastName = "com.miqu.android.search.assistant.RESPONSE_TO_ASSIST";
    private MaterialButton decompressSearchViewButton, voiceIconButton, submitIcon, expandButton, attachButton;
    private KeyguardManager keyguardManager;
    private TextInputEditText inputEditText;
    private List<Message> messageList = new ArrayList<>();
    private ChatAdapter adapter;
    private boolean voiceMode = false;
    private boolean isExpanded = false;
    private boolean uiInitialized = false;
    private PowerManager powerManager;
    private String TAG ="Voice Plate Activity";
    private TextToSpeech textToSpeech;
    private RecyclerView recyclerView;
    private View rootLayout, scrimView, sheetContainer, voiceModeSpacer, compactReplyActions;
    private MaterialButton btnCompactCopy, btnCompactSendBack, btnCompactMore;
    private android.widget.ScrollView compactReplyScroll;
    private TextView compactReplyTv;
    private int streamingMessageIndex = -1;
    private int pendingOcrMessageIndex = -1;
    private boolean isProcessTextCall = false;
    private boolean isRequestInProgress = false;
    private com.google.android.material.progressindicator.LinearProgressIndicator progressBar;
    private VoicePlateAttachmentController attachmentController;

    private final ActivityResultLauncher<String> pickImageLauncher =
            registerForActivityResult(new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null && attachmentController != null) {
                    attachmentController.handlePickedUri(uri, true);
                }
            });

    private final ActivityResultLauncher<String[]> pickFileLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null && attachmentController != null) {
                    try {
                        getContentResolver().takePersistableUriPermission(
                                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored) {
                    }
                    attachmentController.handlePickedUri(uri, false);
                }
            });



    @Override
    protected void onCreate(Bundle savedInstanceState) {
        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null || isFinishing() || isDestroyed() || !uiInitialized) {
                    return;
                }
                if (AssistInteractionSession.ACTION_ASSIST_SCREENSHOT_READY.equals(intent.getAction())) {
                    long token = intent.getLongExtra(AssistInteractionSession.EXTRA_SESSION_TOKEN, -1L);
                    String uriString = intent.getStringExtra(AssistInteractionSession.EXTRA_SCREENSHOT_URI);
                    if (uriString != null && currentSessionToken > 0 && token == currentSessionToken) {
                        imageUri = Uri.parse(uriString);
                        if (attachmentController != null) {
                            attachmentController.attachAssistScreenshotIfAvailable(imageUri);
                        }
                    }
                    return;
                }
                if (intent.getAction().equals(broadcastName)) {
                    String updatedText = intent.getStringExtra("RESPONSE");
                    String command = intent.getStringExtra("COMMAND");
                    String userMesssage = intent.getStringExtra("VOICE_QUERY");
                    if(userMesssage!=null){
                        addNewSentMessage(userMesssage);
                        setRequestInProgress(true);
                    }


                    if (updatedText != null) {
                        if (updatedText.contains("@stream_off")) {
                            streamingMessageIndex = -1;
                            setRequestInProgress(false);
                            return;
                        }

                        if (updatedText.contains("@stream_on")) {
                            updatedText = updatedText.replace("@stream_on", "").trim();
                            if (streamingMessageIndex < 0 || streamingMessageIndex >= messageList.size()) {
                                Message streamingMessage = new Message("Local LLM:\n", false);
                                messageList.add(streamingMessage);
                                streamingMessageIndex = messageList.size() - 1;
                                adapter.notifyItemInserted(streamingMessageIndex);
                            }

                            Message lastMessage = messageList.get(streamingMessageIndex);
                            lastMessage.setMessage((lastMessage.getMessage() + " " + updatedText).trim());
                            adapter.notifyItemChanged(streamingMessageIndex, "STREAMING_UPDATE");
                            updateCompactReply(lastMessage.getMessage());

                        } else {
                            // Non-streaming final message
                            addNewReceivedMessage(updatedText);

                            // Reset streaming index after a final message
                            streamingMessageIndex = -1;
                            setRequestInProgress(false);
                        }
                    }

                    if(command!=null) {
                        if (command.equals("GET_VOICE_READY")) {
                            handleVoiceIconState("READY");
                        } else if (command.equals("GET_VOICE_ERROR")) {
                            handleVoiceIconState("ERROR");
                        } else if (command.equals("GET_VOICE_SUCCESS")) {
                            handleVoiceIconState("SUCCESS");
                        } else if (command.equals("CLEAR_CHAT")) {
                            clearChat();
                        } else if (command.equals("CLOSE_VOICE_PLATE")) {
                            finish();
                        } else if (command.equals("REQUEST_COMPLETED")) {
                            setRequestInProgress(false);
                        } else if (command.equals("REQUEST_CANCELLED")) {
                            streamingMessageIndex = -1;
                            setRequestInProgress(false);
                        }
                    }
                }
            }
        };
        IntentFilter intentFilter = new IntentFilter(broadcastName);
        intentFilter.addAction(AssistInteractionSession.ACTION_ASSIST_SCREENSHOT_READY);
        ContextCompat.registerReceiver(this, broadcastReceiver, intentFilter, ContextCompat.RECEIVER_NOT_EXPORTED);


        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
        }
        powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        keyguardManager = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (isExpanded) {
                    setExpandedMode(false);
                } else {
                    finish();
                }
            }
        });
        handleIntent(getIntent());
    }

    private void clearChat() {
        messageList.clear();
        streamingMessageIndex = -1;
        pendingOcrMessageIndex = -1;
        setRequestInProgress(false);
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        clearCompactReply();
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        Log.d("VoicePlateActivity","OnNewIntent fired");
        handleIntent(intent);
    }

    private void handleIntent(@androidx.annotation.Nullable Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_SETUP_ONLY, false)) {
            Toast.makeText(this, "Miqu launched for headset voice setup", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        if (powerManager != null && !powerManager.isInteractive()) {
            speakWelcomeMessageAndGetVoice(true);
            Log.d("VoicePlateActivity", "PowerManager is not interactive; speaking welcome and starting GetVoice");
            return;
        }

        Log.d("VoicePlateActivity", "PowerManager is interactive hence showing UI");
        if (!uiInitialized) {
            initUi();
        }
        applyIntent(intent);
    }

    private void initUi() {
        uiInitialized = true;
        androidx.activity.EdgeToEdge.enable(this);
        setContentView(R.layout.activity_voice_plate);
        android.view.View rootView = findViewById(R.id.frame_layout_voice_plate);
        android.view.View sheetView = findViewById(R.id.assistant_sheet_container);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, windowInsets) -> {
            androidx.core.graphics.Insets sysBars = windowInsets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            | androidx.core.view.WindowInsetsCompat.Type.ime()
            );
            int minGesturePad = Math.round(14 * getResources().getDisplayMetrics().density);
            int topSheetPad = Math.round(8 * getResources().getDisplayMetrics().density);
            int bottomPad = Math.max(sysBars.bottom, minGesturePad);
            v.setPadding(sysBars.left, isExpanded ? sysBars.top : 0, sysBars.right, 0);
            if (sheetView != null) {
                sheetView.setPadding(0, topSheetPad, 0, bottomPad);
            }
            return androidx.core.view.WindowInsetsCompat.CONSUMED;
        });
        androidx.core.view.ViewCompat.requestApplyInsets(rootView);

        if (keyguardManager!=null) {
            if (keyguardManager.isDeviceLocked()) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);

            }
        }
        inputEditText = findViewById(R.id.input_edit_text);
        submitIcon = findViewById(R.id.submit_icon);
        attachButton = findViewById(R.id.btn_attach_file);
        progressBar = findViewById(R.id.assistant_progress_bar);
        attachmentController = new VoicePlateAttachmentController(
                this,
                new VoicePlateAttachmentController.Host() {
                    @Override
                    public void onAttachmentRequiresKeyboardMode() {
                        if (voiceMode) {
                            VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, false);
                            deCompressSearchView(inputEditText);
                        }
                    }

                    @Override
                    public void onOcrStarted() {
                        addNewReceivedMessage("Extracting text...");
                        pendingOcrMessageIndex = messageList.size() - 1;
                    }

                    @Override
                    public void onOcrResult(@NonNull String text) {
                        setRequestInProgress(false);
                        if (pendingOcrMessageIndex >= 0 && pendingOcrMessageIndex < messageList.size()) {
                            messageList.set(pendingOcrMessageIndex, new Message(text, false));
                            adapter.notifyItemChanged(pendingOcrMessageIndex);
                            recyclerView.scrollToPosition(pendingOcrMessageIndex);
                            updateCompactReply(text);
                            pendingOcrMessageIndex = -1;
                        } else {
                            addNewReceivedMessage(text);
                        }
                    }

                    @Override
                    public void onOcrCancelled() {
                        setRequestInProgress(false);
                        if (pendingOcrMessageIndex >= 0 && pendingOcrMessageIndex < messageList.size()) {
                            messageList.set(pendingOcrMessageIndex, new Message("Cancelled.", false));
                            adapter.notifyItemChanged(pendingOcrMessageIndex);
                            updateCompactReply("Cancelled.");
                            pendingOcrMessageIndex = -1;
                        }
                    }
                },
                findViewById(R.id.attachment_preview_strip),
                findViewById(R.id.attachment_preview_thumb),
                findViewById(R.id.attachment_preview_name),
                findViewById(R.id.attachment_preview_type),
                findViewById(R.id.btn_extract_text_attachment),
                findViewById(R.id.btn_reselect_attachment),
                findViewById(R.id.btn_remove_attachment)
        );
        rootLayout = rootView;
        scrimView = findViewById(R.id.voice_plate_scrim);
        sheetContainer = findViewById(R.id.assistant_sheet_container);
        voiceModeSpacer = findViewById(R.id.voice_mode_spacer);
        expandButton = findViewById(R.id.btn_expand_assistant);
        compactReplyScroll = findViewById(R.id.compact_reply_scroll);
        compactReplyTv = findViewById(R.id.compact_reply_tv);
        compactReplyActions = findViewById(R.id.compact_reply_actions);
        btnCompactCopy = findViewById(R.id.btn_compact_copy);
        btnCompactSendBack = findViewById(R.id.btn_compact_send_back);
        btnCompactMore = findViewById(R.id.btn_compact_more);

        isProcessTextCall = getIntent() != null && getIntent().getBooleanExtra(EXTRA_IS_PROCESS_TEXT, false);

        if (scrimView != null) {
            scrimView.setOnClickListener(v -> finish());
        }
        if (expandButton != null) {
            expandButton.setOnClickListener(v -> setExpandedMode(!isExpanded));
        }

        voiceIconButton = findViewById(R.id.assist_speak_button);
        decompressSearchViewButton = findViewById(R.id.decompressSearchViewButton);
        voiceMode = VoiceModePreferenceManager.getVoiceMode(this);
        recyclerView = findViewById(R.id.recycler_view);
        setExpandedMode(false);


        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true); // Important to show newest messages at the bottom!

        adapter = new ChatAdapter(messageList, this);
        adapter.setProcessTextCall(isProcessTextCall);
        ChatAdapter.MessageActionListener messageActionListener = createMessageActionListener();
        adapter.setMessageActionListener(messageActionListener);
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setAdapter(adapter);

        setupCompactReplyActions(messageActionListener);

        decompressSearchViewButton.setVisibility(View.GONE);
        voiceIconButton.setOnClickListener(v -> {
            if (ContextCompat.checkSelfPermission(VoicePlateActivity.this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(VoicePlateActivity.this, new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_PERMISSION_REQUEST_CODE);
            } else {
                startVoiceListening();
            }
        });
        decompressSearchViewButton.setOnClickListener(v -> {
            VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, false);
            stopService(new Intent(VoicePlateActivity.this, GetVoice.class));
            if (textToSpeech != null) {
                try {
                    textToSpeech.stop();
                } catch (Exception ignored) {
                }
            }
            if (voiceIconButton != null) {
                resetVoiceButtonStyle();
            }
            deCompressSearchView(inputEditText);
            if (inputEditText != null) {
                inputEditText.requestFocus();
            }
        });

        if (attachButton != null) {
            attachButton.setOnClickListener(v -> showAttachMenu(v));
        }

        submitIcon.setOnClickListener(v -> {
            if (isRequestInProgress) {
                cancelCurrentRequest();
                return;
            }
            String query = inputEditText.getText() != null ? inputEditText.getText().toString().trim() : "";
            if (query.isEmpty() && !attachmentController.hasAttachment()) {
                return;
            }
            if (inputEditText.getText() != null) {
                inputEditText.getText().clear();
            }
            inputEditText.requestFocus();
            dispatchQuery(query);
        });
    }

    private void applyIntent(@androidx.annotation.Nullable Intent intent) {
        isProcessTextCall = intent != null && intent.getBooleanExtra(EXTRA_IS_PROCESS_TEXT, false);
        if (adapter != null) {
            adapter.setProcessTextCall(isProcessTextCall);
        }
        if (btnCompactSendBack != null) {
            btnCompactSendBack.setVisibility(isProcessTextCall ? View.VISIBLE : View.GONE);
        }

        imageUri = null;
        currentSessionToken = -1L;
        attachmentController.resetSessionFlags();
        Bundle args = intent != null ? intent.getBundleExtra(EXTRA_ARGS) : null;
        if (args != null) {
            currentSessionToken = args.getLong(AssistInteractionSession.EXTRA_SESSION_TOKEN, -1L);
            String imageUriString = args.getString("imageStringConvertedUri");
            if (imageUriString != null && !imageUriString.equals("null")) {
                imageUri = Uri.parse(imageUriString);
            } else if (currentSessionToken > 0) {
                java.io.File fallbackFile = AssistInteractionSession.getScreenshotFile(this, currentSessionToken);
                if (fallbackFile.exists() && fallbackFile.length() > 0) {
                    imageUri = Uri.fromFile(fallbackFile);
                }
            }
        }
        if (imageUri != null) {
            attachmentController.attachAssistScreenshotIfAvailable(imageUri);
        }

        String initialQuery = intent != null ? intent.getStringExtra(EXTRA_INITIAL_QUERY) : null;
        boolean hasInitialQuery = initialQuery != null && !initialQuery.trim().isEmpty();
        boolean openImagePicker = intent != null && intent.getBooleanExtra(EXTRA_OPEN_IMAGE_PICKER, false);
        boolean isShareIntent = intent != null && Intent.ACTION_SEND.equals(intent.getAction());

        voiceMode = VoiceModePreferenceManager.getVoiceMode(this);
        if (voiceMode && !hasInitialQuery && !openImagePicker && !isShareIntent) {
            addNewStatusMessage("Speak Now");
            inputEditText.clearFocus();
            speakWelcomeMessageAndGetVoice(false);
            compressSearchView(inputEditText);
        } else {
            if (voiceMode) {
                VoiceModePreferenceManager.setVoiceMode(this, false);
                stopService(new Intent(this, GetVoice.class));
                voiceMode = false;
            }
            deCompressSearchView(inputEditText);
        }

        if (isShareIntent || openImagePicker || args != null) {
            clearCompactReply();
        }

        if (hasInitialQuery) {
            intent.removeExtra(EXTRA_INITIAL_QUERY);
            dispatchQuery(initialQuery.trim());
        }
        if (openImagePicker) {
            intent.removeExtra(EXTRA_OPEN_IMAGE_PICKER);
            pickImageLauncher.launch("image/*");
        }
        handleIncomingShareIntent(intent);
    }

    private void startVoiceListening() {
        Intent getVoiceIntent = new Intent(VoicePlateActivity.this, GetVoice.class);
        getVoiceIntent.putExtra("INTERACTION_MODE", false);
        startService(getVoiceIntent);
        addNewStatusMessage("Listening");
        VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, true);
        if (inputEditText != null) {
            inputEditText.clearFocus();
        }
        compressSearchView(inputEditText);
    }

    private void handleIncomingShareIntent(@androidx.annotation.Nullable Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return;
        }
        Uri sharedUri = androidx.core.content.IntentCompat.getParcelableExtra(
                intent, Intent.EXTRA_STREAM, Uri.class);
        if (sharedUri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
            sharedUri = intent.getClipData().getItemAt(0).getUri();
        }
        intent.setAction(null);
        intent.removeExtra(Intent.EXTRA_STREAM);
        if (sharedUri != null && attachmentController != null) {
            attachmentController.handlePickedUri(sharedUri, true);
        }
    }

    private void dispatchQuery(String query) {
        VoicePlateAttachmentController.PendingAttachment pending =
                attachmentController != null ? attachmentController.consumeForSend() : null;
        String trimmedQuery = query != null ? query.trim() : "";
        boolean hasQueryText = !trimmedQuery.isEmpty();
        boolean isExplicitOcrPrompt = "extract text".equalsIgnoreCase(trimmedQuery)
                || "ocr".equalsIgnoreCase(trimmedQuery);
        boolean runOcrOnSend = pending != null && pending.isImage
                && (pending.ocrMode || !hasQueryText || isExplicitOcrPrompt);

        addNewSentMessage(
                query,
                pending != null ? pending.uri : null,
                pending != null ? pending.name : null,
                pending != null && pending.isImage
        );
        setRequestInProgress(true);

        if (runOcrOnSend) {
            attachmentController.runOcr(pending.uri);
            return;
        }

        String effectiveQuery = query;
        if ((effectiveQuery == null || effectiveQuery.isEmpty()) && pending != null) {
            String label = pending.name != null && !pending.name.isEmpty()
                    ? pending.name
                    : (pending.isImage ? "image" : "file");
            effectiveQuery = "[Attachment: " + label + "]";
        }
        Log.d("Sent query:", effectiveQuery);
        String encodedQuery = Base64.encodeToString(effectiveQuery.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        launchServiceProcessInput(
                encodedQuery,
                pending != null ? pending.uri : null,
                pending != null ? pending.mime : null,
                pending != null ? pending.name : null
        );
        VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, false);
    }


    private void launchServiceProcessInput(
            String query,
            Uri attachmentUri,
            String attachmentMime,
            String attachmentName
    ) {
        Intent serviceIntent = new Intent(this, ProcessInput.class);
        serviceIntent.putExtra("MAIN_QUERY", query);
        if (attachmentUri != null) {
            serviceIntent.putExtra("ATTACHMENT_URI", attachmentUri.toString());
            if (attachmentMime != null) {
                serviceIntent.putExtra("ATTACHMENT_MIME", attachmentMime);
            }
            if (attachmentName != null) {
                serviceIntent.putExtra("ATTACHMENT_NAME", attachmentName);
            }
        }
        this.startService(serviceIntent);
    }

    private void showAttachMenu(View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(Menu.NONE, 1, 0, "Attach image");
        popup.getMenu().add(Menu.NONE, 2, 1, "Attach file");
        popup.setOnMenuItemClickListener(item -> {
            try {
                if (item.getItemId() == 1) {
                    pickImageLauncher.launch("image/*");
                    return true;
                } else if (item.getItemId() == 2) {
                    pickFileLauncher.launch(new String[]{"*/*"});
                    return true;
                }
            } catch (SecurityException e) {
                Log.e(TAG, "Cannot open picker in voice interaction mode", e);
                Toast.makeText(this, "Cannot open file picker in voice mode", Toast.LENGTH_SHORT).show();
            }
            return false;
        });
        popup.show();
    }

    private void compressSearchView(TextInputEditText editText) {
        if (decompressSearchViewButton != null) {
            decompressSearchViewButton.setVisibility(View.VISIBLE);
        }
        if (voiceModeSpacer != null) {
            voiceModeSpacer.setVisibility(View.VISIBLE);
        }
        if (attachButton != null) {
            attachButton.setVisibility(View.GONE);
        }
        if (attachmentController != null) {
            attachmentController.setVoiceModeHidden(true);
        }
        if (editText != null) {
            editText.setVisibility(View.GONE);
        }
        if (submitIcon != null) {
            submitIcon.setVisibility(isRequestInProgress ? View.VISIBLE : View.GONE);
        }
    }

    private void deCompressSearchView(TextInputEditText editText) {
        if (decompressSearchViewButton != null) {
            decompressSearchViewButton.setVisibility(View.GONE);
        }
        if (voiceModeSpacer != null) {
            voiceModeSpacer.setVisibility(View.GONE);
        }
        if (attachButton != null) {
            attachButton.setVisibility(View.VISIBLE);
        }
        if (attachmentController != null) {
            attachmentController.setVoiceModeHidden(false);
        }
        if (editText != null) {
            editText.setVisibility(View.VISIBLE);
        }
        if (submitIcon != null) {
            submitIcon.setVisibility(View.VISIBLE);
        }
    }

    private void setRequestInProgress(boolean inProgress) {
        isRequestInProgress = inProgress;
        if (progressBar != null) {
            progressBar.setVisibility(inProgress ? View.VISIBLE : View.INVISIBLE);
        }
        if (submitIcon != null) {
            if (inProgress) {
                submitIcon.setVisibility(View.VISIBLE);
                submitIcon.setIconResource(R.drawable.ic_stop);
                submitIcon.setContentDescription("Stop");
                int bgColor = MaterialColors.getColor(
                        submitIcon, com.google.android.material.R.attr.colorErrorContainer, 0xFFF9DEDC);
                int iconColor = MaterialColors.getColor(
                        submitIcon, com.google.android.material.R.attr.colorOnErrorContainer, 0xFF410E0B);
                submitIcon.setBackgroundTintList(ColorStateList.valueOf(bgColor));
                submitIcon.setIconTint(ColorStateList.valueOf(iconColor));
            } else {
                submitIcon.setIconResource(R.drawable.ic_send);
                submitIcon.setContentDescription("Send");
                int bgColor = MaterialColors.getColor(
                        submitIcon, androidx.appcompat.R.attr.colorPrimary, 0xFF1976D2);
                int iconColor = MaterialColors.getColor(
                        submitIcon, com.google.android.material.R.attr.colorOnPrimary, 0xFFFFFFFF);
                submitIcon.setBackgroundTintList(ColorStateList.valueOf(bgColor));
                submitIcon.setIconTint(ColorStateList.valueOf(iconColor));
                boolean inVoiceUi = decompressSearchViewButton != null
                        && decompressSearchViewButton.getVisibility() == View.VISIBLE;
                submitIcon.setVisibility(inVoiceUi ? View.GONE : View.VISIBLE);
            }
        }
    }

    private void cancelCurrentRequest() {
        if (pendingOcrMessageIndex >= 0 && attachmentController != null) {
            attachmentController.cancelOcr();
        }
        Intent cancelIntent = new Intent(this, ProcessInput.class);
        cancelIntent.setAction(ProcessInput.ACTION_CANCEL_REQUEST);
        startService(cancelIntent);
        stopService(new Intent(this, GetVoice.class));
        if (textToSpeech != null) {
            try {
                textToSpeech.stop();
            } catch (Exception ignored) {
            }
        }
        streamingMessageIndex = -1;
        setRequestInProgress(false);
    }

    private void speakWelcomeMessageAndGetVoice(boolean finishAfterStart) {
        say("Hi");
        if (ContextCompat.checkSelfPermission(VoicePlateActivity.this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(VoicePlateActivity.this, new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_PERMISSION_REQUEST_CODE);
        } else {
            Looper looper = Looper.myLooper();
            if (looper == null) {
                looper = Looper.getMainLooper();
            }
            Handler handler = new Handler(looper);
            handler.postDelayed(() -> {
                if (!finishAfterStart && (isFinishing() || isDestroyed())) {
                    return;
                }
                try {
                    Intent getVoiceIntent = new Intent(getApplicationContext(), GetVoice.class);
                    getVoiceIntent.putExtra("INTERACTION_MODE", false);
                    startService(getVoiceIntent);
                } catch (IllegalStateException e) {
                    Log.e(TAG, "Unable to start GetVoice service", e);
                } finally {
                    if (finishAfterStart && !isFinishing() && !isDestroyed()) {
                        finish();
                    }
                }
            }, 2000);
        }

    }

    private void resetVoiceButtonStyle() {
        if (voiceIconButton == null) {
            return;
        }
        int bgColor = MaterialColors.getColor(
                voiceIconButton, com.google.android.material.R.attr.colorSurfaceContainerHighest);
        int iconColor = MaterialColors.getColor(
                voiceIconButton, com.google.android.material.R.attr.colorOnSurface);
        voiceIconButton.setBackgroundTintList(ColorStateList.valueOf(bgColor));
        voiceIconButton.setIconTint(ColorStateList.valueOf(iconColor));
    }

    private void handleVoiceIconState(String state) {
        if (voiceIconButton == null) {
            return;
        }
        if ("READY".equals(state)) {
            int bgColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorPrimaryContainer);
            int iconColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorOnPrimaryContainer);
            voiceIconButton.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            voiceIconButton.setIconTint(ColorStateList.valueOf(iconColor));
        } else if ("SUCCESS".equals(state)) {
            int bgColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorTertiaryContainer);
            int iconColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorOnTertiaryContainer);
            voiceIconButton.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            voiceIconButton.setIconTint(ColorStateList.valueOf(iconColor));
        } else if ("ERROR".equals(state)) {
            int bgColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorErrorContainer);
            int iconColor = MaterialColors.getColor(
                    voiceIconButton, com.google.android.material.R.attr.colorOnErrorContainer);
            voiceIconButton.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            voiceIconButton.setIconTint(ColorStateList.valueOf(iconColor));
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (broadcastReceiver != null) {
            unregisterReceiver(broadcastReceiver);
            broadcastReceiver = null;
        }
        if (attachmentController != null) {
            attachmentController.release();
        }
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == RECORD_AUDIO_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (powerManager != null && !powerManager.isInteractive()) {
                    speakWelcomeMessageAndGetVoice(true);
                } else if (uiInitialized) {
                    startVoiceListening();
                }
            } else {
                Toast.makeText(this, "Record audio permission is required to use this feature.", Toast.LENGTH_SHORT).show();
            }
        }
    }


    private void say(String text) {
        try {
            if (textToSpeech != null) {
                textToSpeech.stop();
                textToSpeech.shutdown();
                textToSpeech = null;
            }
            textToSpeech = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS && textToSpeech != null) {
                        int langStatus = textToSpeech.setLanguage(Locale.getDefault());
                        if (langStatus != TextToSpeech.LANG_MISSING_DATA
                                && langStatus != TextToSpeech.LANG_NOT_SUPPORTED) {
                            textToSpeech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "part1");
                        }
                    } else {
                        Log.e("TextToSpeech", "Initialization failed");
                    }
                }
            });
            textToSpeech.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override
                public void onStart(String utteranceId) {
                }

                @Override
                public void onDone(String utteranceId) {
                    runOnUiThread(() -> {
                        if (textToSpeech != null) {
                            textToSpeech.stop();
                            textToSpeech.shutdown();
                            textToSpeech = null;
                        }
                    });
                }

                @Override
                public void onError(String utteranceId) {
                    Log.e("TextToSpeech", "Error occurred while speaking: " + utteranceId);
                }
            });
        } catch (Exception e) {
            Log.e("TextToSpeech", "Error initializing TTS", e);
        }

    }


    private void setExpandedMode(boolean expanded) {
        isExpanded = expanded;
        if (rootLayout != null) {
            if (expanded) {
                rootLayout.setBackgroundResource(R.drawable.bg_voice_plate_screen);
            } else {
                rootLayout.setBackgroundColor(0x55000000);
            }
        }
        if (scrimView != null) {
            scrimView.setVisibility(expanded ? View.GONE : View.VISIBLE);
        }
        if (sheetContainer != null) {
            android.view.ViewGroup.LayoutParams lp = sheetContainer.getLayoutParams();
            lp.height = expanded
                    ? android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            sheetContainer.setLayoutParams(lp);
            if (expanded) {
                sheetContainer.setBackground(null);
            } else {
                sheetContainer.setBackgroundResource(R.drawable.bg_assistant_sheet);
            }
        }
        if (recyclerView != null) {
            recyclerView.setVisibility(expanded ? View.VISIBLE : View.GONE);
            if (expanded && !messageList.isEmpty()) {
                recyclerView.scrollToPosition(messageList.size() - 1);
            }
        }
        if (compactReplyScroll != null) {
            boolean hasCompactContent = compactReplyTv != null && compactReplyTv.getText() != null
                    && compactReplyTv.getText().length() > 0;
            boolean showCompact = !expanded && hasCompactContent;
            compactReplyScroll.setVisibility(showCompact ? View.VISIBLE : View.GONE);
            if (compactReplyActions != null) {
                compactReplyActions.setVisibility(showCompact ? View.VISIBLE : View.GONE);
            }
            if (btnCompactSendBack != null) {
                btnCompactSendBack.setVisibility(isProcessTextCall ? View.VISIBLE : View.GONE);
            }
        }
        if (expandButton != null) {
            expandButton.setIconResource(expanded ? R.drawable.ic_collapse_sheet : R.drawable.ic_expand_full);
            expandButton.setContentDescription(expanded ? "Collapse" : "Expand");
        }
        if (rootLayout != null) {
            androidx.core.view.ViewCompat.requestApplyInsets(rootLayout);
        }
    }

    private void addNewStatusMessage(String status) {
        messageList.add(new Message(status, false));
        adapter.notifyItemInserted(messageList.size() - 1);
        recyclerView.scrollToPosition(messageList.size() - 1);
    }

    private void updateCompactReply(String reply) {
        if (compactReplyTv == null || compactReplyScroll == null) {
            return;
        }
        compactReplyTv.setText(reply);
        if (!isExpanded) {
            compactReplyScroll.setVisibility(View.VISIBLE);
            if (compactReplyActions != null) {
                compactReplyActions.setVisibility(View.VISIBLE);
            }
            if (btnCompactSendBack != null) {
                btnCompactSendBack.setVisibility(isProcessTextCall ? View.VISIBLE : View.GONE);
            }
            compactReplyScroll.post(() -> {
                int maxCompactHeight = Math.round(getResources().getDisplayMetrics().heightPixels * 0.30f);
                if (compactReplyScroll.getHeight() > maxCompactHeight) {
                    android.view.ViewGroup.LayoutParams lp = compactReplyScroll.getLayoutParams();
                    lp.height = maxCompactHeight;
                    compactReplyScroll.setLayoutParams(lp);
                }
                compactReplyScroll.scrollTo(0, compactReplyTv.getBottom());
            });
        }
    }

    private void clearCompactReply() {
        if (compactReplyTv != null) {
            compactReplyTv.setText("");
        }
        if (compactReplyScroll != null && !isExpanded) {
            android.view.ViewGroup.LayoutParams lp = compactReplyScroll.getLayoutParams();
            lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            compactReplyScroll.setLayoutParams(lp);
            compactReplyScroll.setVisibility(View.GONE);
        } else if (compactReplyScroll != null) {
            compactReplyScroll.setVisibility(View.GONE);
        }
        if (compactReplyActions != null) {
            compactReplyActions.setVisibility(View.GONE);
        }
    }

    private void addNewSentMessage(String message){
        addNewSentMessage(message, null, null, false);
    }

    private void addNewSentMessage(String message, Uri attachmentUri, String attachmentName, boolean isImageAttachment){
        messageList.add(new Message(message, true, attachmentUri, attachmentName, isImageAttachment)); // Sent
        adapter.notifyItemInserted(messageList.size() - 1);
        recyclerView.scrollToPosition(messageList.size() - 1);
        clearCompactReply();
    }
    private void addNewReceivedMessage(String message){
        messageList.add(new Message(message, false)); // Received
        adapter.notifyItemInserted(messageList.size() - 1);
        recyclerView.scrollToPosition(messageList.size() - 1);
        updateCompactReply(message);
    }

    private void setupCompactReplyActions(ChatAdapter.MessageActionListener listener) {
        if (btnCompactCopy != null) {
            btnCompactCopy.setOnClickListener(v -> {
                String reply = getCompactReplyText();
                if (!reply.isEmpty()) {
                    listener.onCopyMessage(reply);
                }
            });
        }
        if (btnCompactSendBack != null) {
            btnCompactSendBack.setVisibility(isProcessTextCall ? View.VISIBLE : View.GONE);
            btnCompactSendBack.setOnClickListener(v -> {
                String reply = getCompactReplyText();
                if (!reply.isEmpty()) {
                    listener.onSendResponseBack(reply);
                }
            });
        }
        if (btnCompactMore != null) {
            btnCompactMore.setOnClickListener(v -> {
                String reply = getCompactReplyText();
                if (!reply.isEmpty()) {
                    ChatAdapter.showResponseMenu(this, v, reply, isProcessTextCall, listener);
                }
            });
        }
    }

    private String getCompactReplyText() {
        return compactReplyTv != null && compactReplyTv.getText() != null
                ? compactReplyTv.getText().toString()
                : "";
    }

    private ChatAdapter.MessageActionListener createMessageActionListener() {
        return new ChatAdapter.MessageActionListener() {
            @Override
            public void onCopyMessage(String text) {
                if (text == null) {
                    return;
                }
                android.content.ClipboardManager clipboard =
                        (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Miqu Assistant", text));
                    Toast.makeText(VoicePlateActivity.this, "Copied", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onEditSentMessage(Message message) {
                if (inputEditText == null || message == null) {
                    return;
                }
                deCompressSearchView(inputEditText);
                String text = message.getMessage() != null ? message.getMessage() : "";
                inputEditText.setText(text);
                inputEditText.setSelection(text.length());
                if (message.getAttachmentUri() != null && attachmentController != null) {
                    attachmentController.stageAttachment(
                            message.getAttachmentUri(),
                            message.isImageAttachment(),
                            message.getAttachmentUri(),
                            message.getAttachmentName()
                    );
                } else if (attachmentController != null) {
                    attachmentController.clear();
                }
                inputEditText.requestFocus();
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(inputEditText, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }
            }

            @Override
            public void onShareMessage(String text) {
                if (text == null || text.trim().isEmpty()) {
                    return;
                }
                Intent shareIntent = new Intent(Intent.ACTION_SEND);
                shareIntent.setType("text/plain");
                shareIntent.putExtra(Intent.EXTRA_TEXT, text);
                startActivity(Intent.createChooser(shareIntent, "Share response"));
            }

            @Override
            public void onSendResponseBack(String text) {
                if (text == null || text.trim().isEmpty()) {
                    return;
                }
                Intent resultIntent = new Intent();
                resultIntent.putExtra(Intent.EXTRA_PROCESS_TEXT, text);
                setResult(RESULT_OK, resultIntent);
                finish();
            }
        };
    }

}