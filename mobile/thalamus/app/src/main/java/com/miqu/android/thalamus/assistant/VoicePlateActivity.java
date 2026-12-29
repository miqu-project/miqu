package com.miqu.android.thalamus.assistant;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Base64;
import android.util.Log;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.PopupMenu;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.IntentCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.about.AboutActivity;
import com.miqu.android.thalamus.about.CommandsFeaturesActivity;
import com.miqu.android.thalamus.assistant.chat.ChatAdapter;
import com.miqu.android.thalamus.assistant.chat.Message;
import com.miqu.android.thalamus.assistant.service.ProcessInputService;
import com.miqu.android.thalamus.core.CoreUtils;
import com.miqu.android.thalamus.settings.SettingsActivity;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Coordinates the Thalamus assistant overlay and full-height chat sheet by delegating
 * specialized behavior to focused controllers.
 */
public class VoicePlateActivity extends AppCompatActivity {
    public static final String EXTRA_ARGS = "AssistData";
    public static final String EXTRA_SETUP_ONLY = ThalamusContract.EXTRA_SETUP_ONLY;
    public static final String EXTRA_INITIAL_QUERY = ThalamusContract.EXTRA_INITIAL_QUERY;
    public static final String EXTRA_IS_PROCESS_TEXT = ThalamusContract.EXTRA_IS_PROCESS_TEXT;
    public static final String EXTRA_OPEN_IMAGE_PICKER = ThalamusContract.EXTRA_OPEN_IMAGE_PICKER;
    public static final String EXTRA_OPEN_SEARCH = ThalamusContract.EXTRA_OPEN_SEARCH;

    private static final String TAG = "Voice Plate Activity";

    @Nullable private Uri imageUri;
    private long currentSessionToken = -1L;
    @Nullable private BroadcastReceiver broadcastReceiver;
    private final String broadcastName = ThalamusContract.ACTION_RESPONSE_TO_ASSIST;
    private boolean isFullHeight = false;
    private boolean uiInitialized = false;
    private boolean isProcessTextCall = false;
    private int pendingOcrMessageIndex = -1;
    private int activeStreamMessageIndex = -1;

    private KeyguardManager keyguardManager;
    private PowerManager powerManager;
    private final List<Message> messageList = new ArrayList<>();
    private ChatAdapter adapter;

    private TextInputEditText inputEditText;
    private MaterialButton submitIcon;
    private MaterialButton attachButton;
    private MaterialButton stopSpeakingButton;
    private RecyclerView recyclerView;
    private View rootLayout;
    private View scrimView;
    private View bottomHost;
    private View superCollapsedBar;
    private View sheetContainer;
    private View emptyStateView;

    private VoicePlateVoiceController voiceController;
    private VoicePlateAttachmentController attachmentController;
    private VoicePlateSuggestionsController suggestionsController;
    private VoicePlateAssistOverlayController assistOverlayController;
    private VoicePlateToolModeController toolModeController;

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
        voiceController = new VoicePlateVoiceController(this, new VoicePlateVoiceController.Host() {
            @Override
            public void onClearSuggestions() {
                if (suggestionsController != null) {
                    suggestionsController.clear();
                }
            }

            @Override
            public void onStatusMessage(@NonNull String status) {
                addNewStatusMessage(status);
            }
        });

        registerAssistReceiver();

        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
        }
        powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        keyguardManager = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });
        handleIntent(getIntent());
    }

    private void registerAssistReceiver() {
        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                handleBroadcast(intent);
            }
        };
        IntentFilter intentFilter = new IntentFilter(broadcastName);
        intentFilter.addAction(AssistInteractionSession.ACTION_ASSIST_SCREENSHOT_READY);
        intentFilter.addAction(AssistInteractionSession.ACTION_ASSIST_TEXT_BOUNDS_READY);
        ContextCompat.registerReceiver(this, broadcastReceiver, intentFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void handleBroadcast(@Nullable Intent intent) {
        if (intent == null || intent.getAction() == null || isFinishing() || isDestroyed() || !uiInitialized) {
            return;
        }
        String action = intent.getAction();
        if (AssistInteractionSession.ACTION_ASSIST_SCREENSHOT_READY.equals(action)) {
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
        if (AssistInteractionSession.ACTION_ASSIST_TEXT_BOUNDS_READY.equals(action)) {
            long token = intent.getLongExtra(AssistInteractionSession.EXTRA_SESSION_TOKEN, -1L);
            if (currentSessionToken > 0 && token == currentSessionToken && assistOverlayController != null) {
                ArrayList<AssistTextNode> lateNodes = readAssistTextNodes(
                        intent.getExtras());
                assistOverlayController.onLateTextBoundsReady(lateNodes, isFullHeight);
            }
            return;
        }
        if (broadcastName.equals(action)) {
            handleAssistantResponseIntent(intent);
        }
    }

    private void handleAssistantResponseIntent(@NonNull Intent intent) {
        String updatedText = intent.getStringExtra(ThalamusContract.EXTRA_RESPONSE);
        String command = intent.getStringExtra(ThalamusContract.EXTRA_COMMAND);
        String userMessage = intent.getStringExtra(ThalamusContract.EXTRA_VOICE_QUERY);
        if (userMessage != null) {
            addNewSentMessage(userMessage);
            voiceController.setRequestInProgress(true);
        }

        if (updatedText != null) {
            boolean streamStart = intent.getBooleanExtra(ThalamusContract.EXTRA_STREAM_START, false);
            boolean streamDone = intent.getBooleanExtra(ThalamusContract.EXTRA_STREAM_DONE, false);
            boolean keepLoading = intent.getBooleanExtra(ThalamusContract.EXTRA_KEEP_LOADING, false);
            String messageAction = intent.getStringExtra(ThalamusContract.EXTRA_MESSAGE_ACTION);
            String responseSource = intent.getStringExtra(ThalamusContract.EXTRA_RESPONSE_SOURCE);
            String responseModel = intent.getStringExtra(ThalamusContract.EXTRA_RESPONSE_MODEL);
            boolean responseIsLocal = intent.getBooleanExtra(ThalamusContract.EXTRA_RESPONSE_IS_LOCAL, false);
            boolean openAiSettings = ThalamusContract.MESSAGE_ACTION_OPEN_AI_SETTINGS.equals(messageAction);

            if (streamStart) {
                pendingOcrMessageIndex = -1;
                Message msg = new Message(updatedText, false);
                msg.setModelMetadata(responseSource, responseModel, responseIsLocal);
                msg.setStreaming(true);
                messageList.add(msg);
                activeStreamMessageIndex = messageList.size() - 1;
                adapter.notifyItemInserted(activeStreamMessageIndex);
                recyclerView.scrollToPosition(activeStreamMessageIndex);
                updateEmptyStateVisibility();
                voiceController.setRequestInProgress(true);
            } else if (activeStreamMessageIndex >= 0 && activeStreamMessageIndex < messageList.size()
                    && (keepLoading || streamDone)) {
                Message activeMsg = messageList.get(activeStreamMessageIndex);
                activeMsg.setMessage(updatedText);
                if (responseSource != null) {
                    activeMsg.setModelMetadata(responseSource, responseModel, responseIsLocal);
                }
                activeMsg.setStreaming(!streamDone);
                adapter.notifyItemChanged(activeStreamMessageIndex, "stream");
                recyclerView.scrollToPosition(activeStreamMessageIndex);
                if (streamDone) {
                    activeStreamMessageIndex = -1;
                }
                voiceController.setRequestInProgress(keepLoading);
            } else {
                activeStreamMessageIndex = -1;
                replaceOrAddPendingMessage(updatedText, openAiSettings, keepLoading);
                voiceController.setRequestInProgress(keepLoading);
            }
        }

        if (command == null) {
            return;
        }
        if (command.equals(ThalamusContract.CMD_GET_VOICE_READY)) {
            voiceController.handleVoiceIconState("READY");
        } else if (command.equals(ThalamusContract.CMD_GET_VOICE_ERROR)) {
            voiceController.handleVoiceIconState("ERROR");
        } else if (command.equals(ThalamusContract.CMD_GET_VOICE_SUCCESS)) {
            voiceController.handleVoiceIconState("SUCCESS");
        } else if (command.equals(ThalamusContract.CMD_TTS_STARTED)) {
            if (stopSpeakingButton != null) {
                stopSpeakingButton.setVisibility(View.VISIBLE);
            }
        } else if (command.equals(ThalamusContract.CMD_TTS_STOPPED)) {
            if (stopSpeakingButton != null) {
                stopSpeakingButton.setVisibility(View.GONE);
            }
        } else if (command.equals(ThalamusContract.CMD_CLEAR_CHAT)) {
            clearChat();
        } else if (command.equals(ThalamusContract.CMD_CLOSE_VOICE_PLATE)) {
            finish();
        } else if (command.equals(ThalamusContract.CMD_REQUEST_COMPLETED)) {
            voiceController.setRequestInProgress(false);
        } else if (command.equals(ThalamusContract.CMD_REQUEST_CANCELLED)) {
            activeStreamMessageIndex = -1;
            if (pendingOcrMessageIndex >= 0 && pendingOcrMessageIndex < messageList.size()) {
                messageList.set(pendingOcrMessageIndex, new Message("Cancelled.", false));
                adapter.notifyItemChanged(pendingOcrMessageIndex);
                pendingOcrMessageIndex = -1;
            }
            voiceController.setRequestInProgress(false);
        }
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        Log.d("VoicePlateActivity", "OnNewIntent fired");
        handleIntent(intent);
    }

    private void handleIntent(@Nullable Intent intent) {
        if (intent != null && intent.getBooleanExtra(EXTRA_SETUP_ONLY, false)) {
            Toast.makeText(this, "Thalamus launched for headset voice setup", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        if (powerManager != null && !powerManager.isInteractive()) {
            voiceController.speakWelcomeMessageAndGetVoice(true);
            Log.d("VoicePlateActivity", "PowerManager is not interactive; speaking welcome and starting VoiceInputService");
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
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_voice_plate);

        View rootView = findViewById(R.id.frame_layout_voice_plate);
        View sheetView = findViewById(R.id.assistant_sheet_container);
        rootLayout = rootView;
        sheetContainer = sheetView;
        scrimView = findViewById(R.id.voice_plate_scrim);
        bottomHost = findViewById(R.id.assistant_bottom_host);
        superCollapsedBar = findViewById(R.id.super_collapsed_bar);
        emptyStateView = findViewById(R.id.assistant_empty_state);
        inputEditText = findViewById(R.id.input_edit_text);
        submitIcon = findViewById(R.id.submit_icon);
        attachButton = findViewById(R.id.btn_attach_file);
        stopSpeakingButton = findViewById(R.id.btn_stop_speaking);
        recyclerView = findViewById(R.id.recycler_view);
        if (stopSpeakingButton != null) {
            stopSpeakingButton.setOnClickListener(v -> {
                voiceController.stopSpeakingOnly();
                stopSpeakingButton.setVisibility(View.GONE);
            });
        }

        applyWindowInsets(rootView, sheetView);

        if (keyguardManager != null && keyguardManager.isDeviceLocked()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        }

        MaterialButton menuButton = findViewById(R.id.btn_assistant_menu);
        if (menuButton != null) {
            menuButton.setOnClickListener(this::showOverflowMenu);
        }
        if (scrimView != null) {
            scrimView.setOnClickListener(v -> finish());
        }

        initControllers();

        MaterialButton btnSuperChat = findViewById(R.id.btn_super_chat);
        if (btnSuperChat != null) {
            btnSuperChat.setOnClickListener(v -> {
                setFullHeightMode(true);
                voiceController.exitVoiceMode(true);
            });
        }
        MaterialButton btnSuperMic = findViewById(R.id.btn_super_mic);
        if (btnSuperMic != null) {
            btnSuperMic.setOnClickListener(v -> {
                setFullHeightMode(true);
                voiceController.requestVoiceListening();
            });
        }
        MaterialButton btnSuperTranslate = findViewById(R.id.btn_super_translate);
        if (btnSuperTranslate != null) {
            btnSuperTranslate.setOnClickListener(v -> assistOverlayController.toggleTranslateOverlay());
        }

        isProcessTextCall = getIntent() != null && getIntent().getBooleanExtra(EXTRA_IS_PROCESS_TEXT, false);
        setFullHeightMode(false);

        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true);
        adapter = new ChatAdapter(messageList);
        adapter.setProcessTextCall(isProcessTextCall);
        adapter.setMessageActionListener(createMessageActionListener());
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setAdapter(adapter);

        if (attachButton != null) {
            attachButton.setOnClickListener(this::showAttachMenu);
        }
        submitIcon.setOnClickListener(v -> onSubmitClicked());
    }

    private void applyWindowInsets(@NonNull View rootView, @Nullable View sheetView) {
        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, windowInsets) -> {
            Insets systemBarsOnly = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            Insets sysBars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            int minGesturePad = Math.round(14 * getResources().getDisplayMetrics().density);
            int topSheetPad = Math.round(8 * getResources().getDisplayMetrics().density);
            int bottomPad = Math.max(sysBars.bottom, minGesturePad);
            v.setPadding(sysBars.left, isFullHeight ? sysBars.top : 0, sysBars.right, 0);
            if (sheetView != null) {
                sheetView.setPadding(0, topSheetPad, 0, bottomPad);
            }
            if (superCollapsedBar != null
                    && superCollapsedBar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) superCollapsedBar.getLayoutParams();
                if (mlp.bottomMargin != bottomPad) {
                    mlp.bottomMargin = bottomPad;
                    superCollapsedBar.setLayoutParams(mlp);
                }
            }
            if (assistOverlayController != null) {
                assistOverlayController.setSystemBarInsets(
                        systemBarsOnly.left, systemBarsOnly.top, systemBarsOnly.right, systemBarsOnly.bottom);
            }
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(rootView);
    }

    private void initControllers() {
        attachmentController = new VoicePlateAttachmentController(
                this,
                new VoicePlateAttachmentController.Host() {
                    @Override
                    public void onAttachmentRequiresKeyboardMode() {
                        if (voiceController.isVoiceMode()) {
                            voiceController.disableVoiceMode();
                            voiceController.deCompressSearchView();
                        }
                    }

                    @Override
                    public void onOcrStarted() {
                        addNewReceivedMessage("Extracting text...");
                        pendingOcrMessageIndex = messageList.size() - 1;
                    }

                    @Override
                    public void onOcrResult(@NonNull String text) {
                        voiceController.setRequestInProgress(false);
                        if (pendingOcrMessageIndex >= 0 && pendingOcrMessageIndex < messageList.size()) {
                            messageList.set(pendingOcrMessageIndex, new Message(text, false));
                            adapter.notifyItemChanged(pendingOcrMessageIndex);
                            recyclerView.scrollToPosition(pendingOcrMessageIndex);
                            pendingOcrMessageIndex = -1;
                        } else {
                            addNewReceivedMessage(text);
                        }
                    }

                    @Override
                    public void onOcrCancelled() {
                        voiceController.setRequestInProgress(false);
                        if (pendingOcrMessageIndex >= 0 && pendingOcrMessageIndex < messageList.size()) {
                            messageList.set(pendingOcrMessageIndex, new Message("Cancelled.", false));
                            adapter.notifyItemChanged(pendingOcrMessageIndex);
                            pendingOcrMessageIndex = -1;
                        }
                    }

                    @Override
                    public void onAssistCropReady(@NonNull Uri croppedUri, @NonNull Uri sourceUri) {
                        if (attachmentController != null) {
                            attachmentController.clear();
                        }
                        addNewSentMessage("OCR", croppedUri, "Selected area", true);
                    }
                },
                findViewById(R.id.attachment_preview_strip),
                findViewById(R.id.attachment_preview_thumb),
                findViewById(R.id.attachment_preview_name),
                findViewById(R.id.attachment_preview_type),
                findViewById(R.id.btn_reselect_attachment),
                findViewById(R.id.btn_remove_attachment)
        );

        voiceController.bindViews(
                findViewById(R.id.assist_speak_button),
                findViewById(R.id.decompressSearchViewButton),
                attachButton,
                submitIcon,
                findViewById(R.id.voice_mode_spacer),
                findViewById(R.id.tool_mode_chips_scroll),
                inputEditText,
                findViewById(R.id.assistant_progress_bar)
        );

        toolModeController = new VoicePlateToolModeController(
                this,
                findViewById(R.id.tool_mode_chips_scroll),
                findViewById(R.id.tool_mode_chip_group),
                inputEditText
        );

        suggestionsController = new VoicePlateSuggestionsController(
                this,
                new VoicePlateSuggestionsController.Host() {
                    @Override
                    public boolean isVoiceMode() {
                        return voiceController.isVoiceMode();
                    }

                    @Override
                    public boolean isInputSuppressed() {
                        return voiceController.isVoiceMode();
                    }

                    @Override
                    public boolean hasChatMessages() {
                        return !messageList.isEmpty();
                    }

                    @Override
                    public void onWebSearchRequested(@NonNull String query) {
                        toolModeController.startWebSearch(query);
                    }

                    @Override
                    public void onSuggestionLaunched() {
                        finish();
                    }

                    @Override
                    public void onVisibilityChanged() {
                        updateEmptyStateVisibility();
                    }
                },
                findViewById(R.id.assistant_content_frame),
                findViewById(R.id.voice_plate_suggestions_card),
                findViewById(R.id.voice_plate_suggestions_recycler),
                findViewById(R.id.voice_plate_suggestions_empty),
                findViewById(R.id.voice_plate_suggestions_see_all_footer),
                findViewById(R.id.voice_plate_suggestions_see_all),
                findViewById(R.id.voice_plate_suggestion_chips),
                findViewById(R.id.chip_suggest_all),
                findViewById(R.id.chip_suggest_apps),
                findViewById(R.id.chip_suggest_contacts),
                findViewById(R.id.chip_suggest_files),
                findViewById(R.id.chip_suggest_messages),
                inputEditText
        );

        assistOverlayController = new VoicePlateAssistOverlayController(
                this,
                new VoicePlateAssistOverlayController.Host() {
                    @Override
                    public void onTapOutside() {
                        finish();
                    }

                    @Override
                    public void onExitVoiceModeForOverlay() {
                        if (voiceController.isVoiceMode()) {
                            voiceController.disableVoiceMode();
                            voiceController.deCompressSearchView();
                        }
                    }

                    @Override
                    public void onCircleTextSelected(@NonNull String text) {
                        setFullHeightMode(true);
                        addNewReceivedMessage(text);
                    }

                    @Override
                    public void onCircleImageCropRequested(@NonNull Rect selectionScreenRect) {
                        if (imageUri != null && attachmentController != null) {
                            setFullHeightMode(true);
                            voiceController.setRequestInProgress(true);
                            attachmentController.cropAssistScreenshotAndRunOcr(imageUri, selectionScreenRect);
                            return;
                        }
                        Toast.makeText(VoicePlateActivity.this, "No text found under circle", Toast.LENGTH_SHORT).show();
                    }

                    @Override
                    public void onAskLinkInInput(@NonNull String webUri) {
                        if (inputEditText == null) {
                            return;
                        }
                        String current = inputEditText.getText() != null ? inputEditText.getText().toString() : "";
                        String next = current.isEmpty()
                                ? webUri + " "
                                : (current.contains(webUri) ? current : webUri + " " + current);
                        inputEditText.setText(next);
                        inputEditText.setSelection(next.length());
                        voiceController.deCompressSearchView();
                        focusInputAndShowKeyboard();
                    }
                },
                findViewById(R.id.assist_text_test_overlay),
                findViewById(R.id.assist_uri_chip),
                findViewById(R.id.assist_uri_chip_text)
        );
    }

    private void onSubmitClicked() {
        if (voiceController.isRequestInProgress()) {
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
    }

    private void applyIntent(@Nullable Intent intent) {
        isProcessTextCall = intent != null && intent.getBooleanExtra(EXTRA_IS_PROCESS_TEXT, false);
        if (adapter != null) {
            adapter.setProcessTextCall(isProcessTextCall);
        }

        imageUri = null;
        currentSessionToken = -1L;
        String assistWebUri = null;
        attachmentController.resetSessionFlags();
        ArrayList<AssistTextNode> assistTextNodes = null;
        Bundle args = intent != null ? intent.getBundleExtra(EXTRA_ARGS) : null;
        if (args != null) {
            currentSessionToken = args.getLong(AssistInteractionSession.EXTRA_SESSION_TOKEN, -1L);
            assistWebUri = args.getString(AssistInteractionSession.EXTRA_ASSIST_WEB_URI);
            assistTextNodes = readAssistTextNodes(args);
            String imageUriString = args.getString("imageStringConvertedUri");
            if (imageUriString != null && !imageUriString.equals("null")) {
                imageUri = Uri.parse(imageUriString);
            } else if (currentSessionToken > 0) {
                File fallbackFile = AssistInteractionSession.getScreenshotFile(this, currentSessionToken);
                if (fallbackFile.exists() && fallbackFile.length() > 0) {
                    imageUri = Uri.fromFile(fallbackFile);
                }
            }
        }
        assistOverlayController.updateForIntent(assistWebUri, assistTextNodes);
        if (imageUri != null) {
            attachmentController.attachAssistScreenshotIfAvailable(imageUri);
        }

        String initialQuery = intent != null ? intent.getStringExtra(EXTRA_INITIAL_QUERY) : null;
        boolean hasInitialQuery = initialQuery != null && !initialQuery.trim().isEmpty();
        boolean openImagePicker = intent != null && intent.getBooleanExtra(EXTRA_OPEN_IMAGE_PICKER, false);
        boolean openSearch = intent != null && (intent.getBooleanExtra(EXTRA_OPEN_SEARCH, false)
                || intent.hasCategory(Intent.CATEGORY_LAUNCHER)
                || Intent.ACTION_SEARCH.equals(intent.getAction())
                || "android.speech.action.WEB_SEARCH".equals(intent.getAction()));
        boolean isShareIntent = intent != null && Intent.ACTION_SEND.equals(intent.getAction());

        boolean voiceMode = voiceController.syncVoiceModeFromPrefs();
        if (voiceMode && !hasInitialQuery && !openImagePicker && !isShareIntent && !openSearch) {
            addNewStatusMessage("Speak Now");
            inputEditText.clearFocus();
            voiceController.speakWelcomeMessageAndGetVoice(false);
            voiceController.compressSearchView();
        } else {
            voiceController.disableVoiceMode();
            voiceController.deCompressSearchView();
            voiceMode = false;
        }

        setFullHeightMode(hasInitialQuery || openImagePicker || openSearch || isShareIntent || isProcessTextCall || voiceMode);

        if (openSearch && intent != null) {
            handleOpenSearchIntent(intent);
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

    private void handleOpenSearchIntent(@NonNull Intent intent) {
        intent.removeExtra(EXTRA_OPEN_SEARCH);
        boolean fromWidget = intent.getBooleanExtra(ThalamusContract.EXTRA_FROM_WIDGET, false);
        intent.removeExtra(ThalamusContract.EXTRA_FROM_WIDGET);
        if ("android.speech.action.WEB_SEARCH".equals(intent.getAction())) {
            voiceController.requestVoiceListening();
            return;
        }
        SharedPreferences prefs = getSharedPreferences(ThalamusContract.PREFS_SETTINGS, MODE_PRIVATE);
        boolean shouldFocus = fromWidget
                ? prefs.getBoolean(ThalamusContract.KEY_WIDGET_DIRECT_SEARCH_FOCUS, true)
                : prefs.getBoolean(ThalamusContract.KEY_DIRECT_SEARCH_FOCUS, false);
        if (shouldFocus && inputEditText != null) {
            inputEditText.post(() -> {
                if (isFinishing() || isDestroyed() || inputEditText == null || voiceController.isVoiceMode()) {
                    return;
                }
                focusInputAndShowKeyboard();
            });
        }
    }

    private void handleIncomingShareIntent(@Nullable Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return;
        }
        Uri sharedUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri.class);
        if (sharedUri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
            sharedUri = intent.getClipData().getItemAt(0).getUri();
        }
        String intentType = intent.getType();
        intent.setAction(null);
        intent.removeExtra(Intent.EXTRA_STREAM);
        if (sharedUri != null && attachmentController != null) {
            boolean isImageShare = intentType != null && intentType.startsWith("image/");
            if (!isImageShare) {
                try {
                    String resolved = getContentResolver().getType(sharedUri);
                    isImageShare = resolved != null && resolved.startsWith("image/");
                } catch (Exception ignored) {
                }
            }
            attachmentController.handlePickedUri(sharedUri, isImageShare);
        }
    }

    private void dispatchQuery(String query) {
        suggestionsController.clear();
        VoicePlateAttachmentController.PendingAttachment pending =
                attachmentController != null ? attachmentController.consumeForSend() : null;
        String trimmedQuery = query != null ? query.trim() : "";
        boolean isOcrCommand = stripTrailingPunctuation(trimmedQuery).equalsIgnoreCase("ocr");
        long assistSessionForMessage = (pending != null && pending.isAssistScreenshot) ? currentSessionToken : -1L;

        addNewSentMessage(
                query,
                pending != null ? pending.uri : null,
                pending != null ? pending.originalUri : null,
                pending != null ? pending.name : null,
                pending != null && pending.isImage,
                pending != null && pending.isAssistScreenshot,
                assistSessionForMessage,
                pending != null ? pending.normalizedCropRect : null
        );
        voiceController.setRequestInProgress(true);

        // Try in-memory AssistStructure text first for assist screenshots; fall back to Tesseract OCR if empty.
        if (isOcrCommand && pending != null && pending.isImage && pending.isAssistScreenshot
                && assistOverlayController != null) {
            String extracted = assistOverlayController.extractAssistText(pending.normalizedCropRect);
            if (!extracted.isEmpty()) {
                voiceController.setRequestInProgress(false);
                addNewReceivedMessage(extracted);
                return;
            }
        }

        if (trimmedQuery.isEmpty() && pending != null) {
            voiceController.setRequestInProgress(false);
            addNewReceivedMessage(pending.isImage ? "You have shared an image." : "You have shared a file.");
            return;
        }

        if (!isOcrCommand && pending != null && pending.isImage && !pending.isAssistScreenshot) {
            addNewStatusMessage("Note: attached image wasn't sent — send \"ocr\" to extract text.");
        }

        Log.d("Sent query:", trimmedQuery);
        String encodedQuery = Base64.encodeToString(trimmedQuery.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        Intent serviceIntent = new Intent(this, ProcessInputService.class);
        serviceIntent.putExtra(ThalamusContract.EXTRA_MAIN_QUERY, encodedQuery);
        if (isOcrCommand && pending != null && pending.isImage) {
            serviceIntent.putExtra(ThalamusContract.EXTRA_IMAGE_URI, pending.uri.toString());
        }
        startService(serviceIntent);
    }

    private void cancelCurrentRequest() {
        if (pendingOcrMessageIndex >= 0 && attachmentController != null) {
            attachmentController.cancelOcr();
        }
        Intent cancelIntent = new Intent(this, ProcessInputService.class);
        cancelIntent.setAction(ThalamusContract.ACTION_CANCEL_REQUEST);
        startService(cancelIntent);
        voiceController.stopVoiceAndTts();
        activeStreamMessageIndex = -1;
        voiceController.setRequestInProgress(false);
    }

    private void setFullHeightMode(boolean fullHeight) {
        isFullHeight = fullHeight;
        if (rootLayout != null) {
            if (fullHeight) {
                rootLayout.setBackgroundResource(R.drawable.bg_voice_plate_screen);
            } else {
                rootLayout.setBackgroundColor(0x55000000);
            }
        }
        if (scrimView != null) {
            scrimView.setVisibility(fullHeight ? View.GONE : View.VISIBLE);
        }
        if (assistOverlayController != null) {
            assistOverlayController.setFullHeight(fullHeight);
        }
        if (bottomHost != null) {
            ViewGroup.LayoutParams hostLp = bottomHost.getLayoutParams();
            hostLp.height = fullHeight
                    ? ViewGroup.LayoutParams.MATCH_PARENT
                    : ViewGroup.LayoutParams.WRAP_CONTENT;
            bottomHost.setLayoutParams(hostLp);
        }
        if (superCollapsedBar != null) {
            superCollapsedBar.setVisibility(fullHeight ? View.GONE : View.VISIBLE);
        }
        if (sheetContainer != null) {
            sheetContainer.setVisibility(fullHeight ? View.VISIBLE : View.GONE);
        }
        if (recyclerView != null && fullHeight && !messageList.isEmpty()) {
            recyclerView.scrollToPosition(messageList.size() - 1);
        }
        if (suggestionsController != null) {
            suggestionsController.updateVisibility();
        }
        updateEmptyStateVisibility();
        if (rootLayout != null) {
            ViewCompat.requestApplyInsets(rootLayout);
        }
    }

    private void clearChat() {
        messageList.clear();
        activeStreamMessageIndex = -1;
        pendingOcrMessageIndex = -1;
        voiceController.setRequestInProgress(false);
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        updateEmptyStateVisibility();
    }

    private void updateEmptyStateVisibility() {
        if (emptyStateView == null) {
            return;
        }
        boolean suggestionsShowing = suggestionsController != null && suggestionsController.isVisible();
        boolean show = isFullHeight && messageList.isEmpty() && !suggestionsShowing;
        emptyStateView.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void addNewStatusMessage(String status) {
        addMessage(new Message(status, false));
    }

    private void addNewSentMessage(String message) {
        addNewSentMessage(message, null, null, false);
    }

    private void addNewSentMessage(String message, @Nullable Uri attachmentUri, @Nullable String attachmentName, boolean isImageAttachment) {
        addNewSentMessage(message, attachmentUri, attachmentUri, attachmentName, isImageAttachment, false, -1L, null);
    }

    private void addNewSentMessage(
            String message,
            @Nullable Uri attachmentUri,
            @Nullable Uri originalAttachmentUri,
            @Nullable String attachmentName,
            boolean isImageAttachment,
            boolean isAssistScreenshot,
            long assistSessionToken,
            @Nullable android.graphics.RectF normalizedCropRect
    ) {
        pendingOcrMessageIndex = -1;
        Message msg = new Message(message, true, attachmentUri, attachmentName, isImageAttachment);
        msg.setOriginalAttachmentUri(originalAttachmentUri);
        msg.setAssistScreenshotMetadata(isAssistScreenshot, normalizedCropRect);
        msg.setAssistSessionToken(assistSessionToken);
        addMessage(msg);
    }

    private void replaceOrAddPendingMessage(@NonNull String message, boolean openAiSettingsAction, boolean keepPending) {
        Message msg = new Message(message, false);
        msg.setOpenAiSettingsAction(openAiSettingsAction);
        if (pendingOcrMessageIndex >= 0 && pendingOcrMessageIndex < messageList.size()) {
            messageList.set(pendingOcrMessageIndex, msg);
            adapter.notifyItemChanged(pendingOcrMessageIndex);
            recyclerView.scrollToPosition(pendingOcrMessageIndex);
            if (!keepPending) {
                pendingOcrMessageIndex = -1;
            }
        } else {
            addMessage(msg);
            if (keepPending) {
                pendingOcrMessageIndex = messageList.size() - 1;
            }
        }
    }

    @NonNull
    private static String stripTrailingPunctuation(@NonNull String value) {
        int end = value.length();
        while (end > 0) {
            char c = value.charAt(end - 1);
            if (c == '.' || c == '?' || c == '!' || Character.isWhitespace(c)) {
                end--;
            } else {
                break;
            }
        }
        return value.substring(0, end).trim();
    }

    private void addNewReceivedMessage(String message) {
        addNewReceivedMessage(message, false);
    }

    private void addNewReceivedMessage(String message, boolean openAiSettingsAction) {
        Message msg = new Message(message, false);
        msg.setOpenAiSettingsAction(openAiSettingsAction);
        addMessage(msg);
    }

    private void addMessage(@NonNull Message msg) {
        messageList.add(msg);
        adapter.notifyItemInserted(messageList.size() - 1);
        recyclerView.scrollToPosition(messageList.size() - 1);
        updateEmptyStateVisibility();
    }

    private ChatAdapter.MessageActionListener createMessageActionListener() {
        return new ChatAdapter.MessageActionListener() {
            @Override
            public void onCopyMessage(String text) {
                CoreUtils.copyToClipboard(VoicePlateActivity.this, "Thalamus", text, true);
            }

            @Override
            public void onEditSentMessage(Message message) {
                if (inputEditText == null || message == null) {
                    return;
                }
                voiceController.deCompressSearchView();
                String text = message.getMessage() != null ? message.getMessage() : "";
                inputEditText.setText(text);
                inputEditText.setSelection(text.length());
                if (message.getAttachmentUri() != null && attachmentController != null) {
                    Uri originalUri = message.getOriginalAttachmentUri() != null
                            ? message.getOriginalAttachmentUri()
                            : message.getAttachmentUri();
                    boolean sameAssistSession = message.isAssistScreenshot()
                            && message.getAssistSessionToken() > 0
                            && message.getAssistSessionToken() == currentSessionToken;
                    attachmentController.restageAttachment(
                            message.getAttachmentUri(),
                            message.isImageAttachment(),
                            originalUri,
                            message.getAttachmentName(),
                            sameAssistSession,
                            sameAssistSession ? message.getNormalizedCropRect() : null
                    );
                } else if (attachmentController != null) {
                    attachmentController.clear();
                }
                focusInputAndShowKeyboard();
            }

            @Override
            public void onShareMessage(String text) {
                CoreUtils.shareText(VoicePlateActivity.this, text, "Share response");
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

            @Override
            public void onOpenAiSettings() {
                Intent settingsIntent = new Intent(VoicePlateActivity.this, SettingsActivity.class);
                settingsIntent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_AI);
                startActivity(settingsIntent);
            }
        };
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

    private void showOverflowMenu(View anchor) {
        androidx.appcompat.widget.PopupMenu popup = new androidx.appcompat.widget.PopupMenu(this, anchor);
        final int idSettings = 1;
        final int idCommands = 2;
        final int idAbout = 3;
        final int idClear = 4;
        final int idExit = 5;
        popup.getMenu().add(Menu.NONE, idSettings, 0, "Settings");
        popup.getMenu().add(Menu.NONE, idCommands, 1, "Commands & Features");
        popup.getMenu().add(Menu.NONE, idAbout, 2, "About");
        if (!messageList.isEmpty()) {
            popup.getMenu().add(Menu.NONE, idClear, 3, "Clear chat");
        }
        popup.getMenu().add(Menu.NONE, idExit, 4, "Exit");
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == idSettings) {
                startActivity(new Intent(this, SettingsActivity.class));
                return true;
            } else if (id == idCommands) {
                startActivity(new Intent(this, CommandsFeaturesActivity.class));
                return true;
            } else if (id == idAbout) {
                startActivity(new Intent(this, AboutActivity.class));
                return true;
            } else if (id == idClear) {
                clearChat();
                return true;
            } else if (id == idExit) {
                finishAffinity();
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void focusInputAndShowKeyboard() {
        if (inputEditText == null) {
            return;
        }
        inputEditText.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(inputEditText, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    @Nullable
    private static ArrayList<AssistTextNode> readAssistTextNodes(@Nullable Bundle bundle) {
        if (bundle == null) {
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return bundle.getParcelableArrayList(
                    AssistInteractionSession.EXTRA_ASSIST_TEXT_NODES, AssistTextNode.class);
        }
        return bundle.getParcelableArrayList(AssistInteractionSession.EXTRA_ASSIST_TEXT_NODES);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean isInteractive = powerManager != null && powerManager.isInteractive();
        voiceController.handlePermissionResult(requestCode, grantResults, isInteractive, uiInitialized);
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
        if (suggestionsController != null) {
            suggestionsController.release();
        }
        if (voiceController != null) {
            voiceController.release();
        }
    }
}
