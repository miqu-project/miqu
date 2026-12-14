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
import android.text.Editable;
import android.text.TextWatcher;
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
import com.miqu.android.search.main.LocalSuggestionEngine;
import com.miqu.android.search.main.Suggestion;
import com.miqu.android.search.main.SuggestionAdapter;
import com.miqu.android.search.main.SuggestionType;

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
    private enum SheetState {
        SUPER_COLLAPSED,
        COLLAPSED,
        EXPANDED
    }

    private boolean voiceMode = false;
    private boolean isExpanded = false;
    private SheetState sheetState = SheetState.SUPER_COLLAPSED;
    private boolean uiInitialized = false;
    private PowerManager powerManager;
    private String TAG ="Voice Plate Activity";
    private TextToSpeech textToSpeech;
    private RecyclerView recyclerView, suggestionsRecyclerView;
    private View rootLayout, scrimView, bottomHost, superCollapsedBar, sheetContainer, contentFrame, suggestionsCard, voiceModeSpacer, compactReplyActions;
    private MaterialButton btnSuperSearch, btnSuperTranslate;
    private final List<Suggestion> suggestionList = new ArrayList<>();
    private SuggestionAdapter suggestionAdapter;
    private LocalSuggestionEngine suggestionEngine;
    private LocalSuggestionEngine.Category selectedSuggestionCategory = LocalSuggestionEngine.Category.ALL;
    private boolean suggestionUnbounded = false;
    private com.google.android.material.chip.ChipGroup suggestionChipGroup;
    private com.google.android.material.chip.Chip chipSuggestAll, chipSuggestApps, chipSuggestContacts, chipSuggestFiles, chipSuggestMessages;
    private TextView suggestionsEmptyView;
    private View suggestionsSeeAllFooter;
    private MaterialButton btnSuggestionsSeeAll;
    private MaterialButton btnCompactCopy, btnCompactSendBack, btnCompactMore;
    private View assistUriChip;
    private TextView assistUriChipText;
    private String assistWebUri = null;
    private AssistTextTestOverlayView assistTextTestOverlay;
    private boolean assistTextOverlayVisible = false;
    private boolean assistTextTranslated = false;
    private int assistTranslateGeneration = 0;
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
                if (AssistInteractionSession.ACTION_ASSIST_TEXT_BOUNDS_READY.equals(intent.getAction())) {
                    long token = intent.getLongExtra(AssistInteractionSession.EXTRA_SESSION_TOKEN, -1L);
                    if (currentSessionToken > 0 && token == currentSessionToken && assistTextTestOverlay != null) {
                        java.util.ArrayList<AssistTextNode> lateNodes;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            lateNodes = intent.getParcelableArrayListExtra(
                                    AssistInteractionSession.EXTRA_ASSIST_TEXT_NODES, AssistTextNode.class);
                        } else {
                            lateNodes = intent.getParcelableArrayListExtra(
                                    AssistInteractionSession.EXTRA_ASSIST_TEXT_NODES);
                        }
                        if (lateNodes != null && !lateNodes.isEmpty()) {
                            assistTextTranslated = false;
                            assistTranslateGeneration++;
                            assistTextTestOverlay.setTextNodes(lateNodes);
                            assistTextTestOverlay.setShowTestLabels(assistTextOverlayVisible && !isExpanded);
                            if (assistTextOverlayVisible && !isExpanded) {
                                translateScreenNodes();
                            }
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
        intentFilter.addAction(AssistInteractionSession.ACTION_ASSIST_TEXT_BOUNDS_READY);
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
            androidx.core.graphics.Insets systemBarsOnly = windowInsets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
            );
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
            if (superCollapsedBar != null && superCollapsedBar.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams mlp =
                        (android.view.ViewGroup.MarginLayoutParams) superCollapsedBar.getLayoutParams();
                if (mlp.bottomMargin != bottomPad) {
                    mlp.bottomMargin = bottomPad;
                    superCollapsedBar.setLayoutParams(mlp);
                }
            }
            if (assistTextTestOverlay != null) {
                assistTextTestOverlay.setSystemBarInsets(
                        systemBarsOnly.left, systemBarsOnly.top, systemBarsOnly.right, systemBarsOnly.bottom);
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
        assistTextTestOverlay = findViewById(R.id.assist_text_test_overlay);
        bottomHost = findViewById(R.id.assistant_bottom_host);
        superCollapsedBar = findViewById(R.id.super_collapsed_bar);
        btnSuperSearch = findViewById(R.id.btn_super_search);
        btnSuperTranslate = findViewById(R.id.btn_super_translate);
        sheetContainer = findViewById(R.id.assistant_sheet_container);
        contentFrame = findViewById(R.id.assistant_content_frame);
        suggestionsCard = findViewById(R.id.voice_plate_suggestions_card);
        suggestionsRecyclerView = findViewById(R.id.voice_plate_suggestions_recycler);
        suggestionsEmptyView = findViewById(R.id.voice_plate_suggestions_empty);
        suggestionsSeeAllFooter = findViewById(R.id.voice_plate_suggestions_see_all_footer);
        btnSuggestionsSeeAll = findViewById(R.id.voice_plate_suggestions_see_all);
        suggestionChipGroup = findViewById(R.id.voice_plate_suggestion_chips);
        chipSuggestAll = findViewById(R.id.chip_suggest_all);
        chipSuggestApps = findViewById(R.id.chip_suggest_apps);
        chipSuggestContacts = findViewById(R.id.chip_suggest_contacts);
        chipSuggestFiles = findViewById(R.id.chip_suggest_files);
        chipSuggestMessages = findViewById(R.id.chip_suggest_messages);
        voiceModeSpacer = findViewById(R.id.voice_mode_spacer);
        expandButton = findViewById(R.id.btn_expand_assistant);
        compactReplyScroll = findViewById(R.id.compact_reply_scroll);
        compactReplyTv = findViewById(R.id.compact_reply_tv);
        compactReplyActions = findViewById(R.id.compact_reply_actions);
        btnCompactCopy = findViewById(R.id.btn_compact_copy);
        btnCompactSendBack = findViewById(R.id.btn_compact_send_back);
        btnCompactMore = findViewById(R.id.btn_compact_more);
        assistUriChip = findViewById(R.id.assist_uri_chip);
        assistUriChipText = findViewById(R.id.assist_uri_chip_text);
        if (assistUriChip != null) {
            assistUriChip.setOnClickListener(this::showAssistUriMenu);
        }

        isProcessTextCall = getIntent() != null && getIntent().getBooleanExtra(EXTRA_IS_PROCESS_TEXT, false);

        if (scrimView != null) {
            scrimView.setOnClickListener(v -> finish());
        }
        if (assistTextTestOverlay != null) {
            assistTextTestOverlay.setOnTapOutsideListener(this::finish);
            assistTextTestOverlay.setOnCircleSelectedListener(selectedText -> {
                if (selectedText.isEmpty()) {
                    Toast.makeText(this, "No text found under circle", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (voiceMode) {
                    VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, false);
                    stopService(new Intent(VoicePlateActivity.this, GetVoice.class));
                    voiceMode = false;
                    deCompressSearchView(inputEditText);
                }
                setSheetState(SheetState.COLLAPSED);
                addNewReceivedMessage(selectedText);
            });
        }
        if (expandButton != null) {
            expandButton.setOnClickListener(v -> setExpandedMode(!isExpanded));
        }
        if (btnSuperSearch != null) {
            btnSuperSearch.setOnClickListener(v -> setSheetState(SheetState.COLLAPSED));
        }
        if (btnSuperTranslate != null) {
            btnSuperTranslate.setOnClickListener(v -> {
                if (assistTextTestOverlay != null && assistTextTestOverlay.hasTextBounds()) {
                    assistTextOverlayVisible = !assistTextOverlayVisible;
                    assistTextTestOverlay.setShowTestLabels(assistTextOverlayVisible);
                    if (assistTextOverlayVisible && !assistTextTranslated) {
                        translateScreenNodes();
                    }
                } else {
                    Toast.makeText(this, "No screen text detected", Toast.LENGTH_SHORT).show();
                }
            });
        }

        voiceIconButton = findViewById(R.id.assist_speak_button);
        decompressSearchViewButton = findViewById(R.id.decompressSearchViewButton);
        voiceMode = VoiceModePreferenceManager.getVoiceMode(this);
        recyclerView = findViewById(R.id.recycler_view);
        setupDragHandle();
        setupSuggestions();
        setSheetState(SheetState.SUPER_COLLAPSED);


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
        assistWebUri = null;
        currentSessionToken = -1L;
        attachmentController.resetSessionFlags();
        java.util.ArrayList<AssistTextNode> assistTextNodes = null;
        Bundle args = intent != null ? intent.getBundleExtra(EXTRA_ARGS) : null;
        if (args != null) {
            currentSessionToken = args.getLong(AssistInteractionSession.EXTRA_SESSION_TOKEN, -1L);
            String rawWebUri = args.getString(AssistInteractionSession.EXTRA_ASSIST_WEB_URI);
            if (rawWebUri != null && !rawWebUri.trim().isEmpty()) {
                assistWebUri = rawWebUri.trim();
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                assistTextNodes = args.getParcelableArrayList(
                        AssistInteractionSession.EXTRA_ASSIST_TEXT_NODES, AssistTextNode.class);
            } else {
                assistTextNodes = args.getParcelableArrayList(
                        AssistInteractionSession.EXTRA_ASSIST_TEXT_NODES);
            }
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
        updateAssistUriChip();
        assistTextOverlayVisible = false;
        assistTextTranslated = false;
        assistTranslateGeneration++;
        if (assistTextTestOverlay != null) {
            assistTextTestOverlay.setShowTestLabels(false);
            assistTextTestOverlay.setTextNodes(assistTextNodes);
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

        if (hasInitialQuery || openImagePicker || isShareIntent || isProcessTextCall || voiceMode) {
            setSheetState(SheetState.COLLAPSED);
        } else {
            setSheetState(SheetState.SUPER_COLLAPSED);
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
        clearSuggestions();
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
        clearSuggestions();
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
        if (suggestionEngine != null) {
            suggestionEngine.shutdown();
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


    private void translateScreenNodes() {
        if (assistTextTestOverlay == null || !assistTextTestOverlay.hasTextBounds()) {
            return;
        }
        final List<String> rawValues = assistTextTestOverlay.getTextValues();
        if (rawValues.isEmpty()) {
            return;
        }
        final List<String> uniqueTexts = new ArrayList<>();
        final java.util.Map<String, Integer> uniqueIndexByText = new java.util.HashMap<>();
        final int[] nodeToUniqueIndex = new int[rawValues.size()];
        for (int i = 0; i < rawValues.size(); i++) {
            String normalized = rawValues.get(i).replaceAll("\\r?\\n+", " ").trim();
            Integer idx = uniqueIndexByText.get(normalized);
            if (idx == null) {
                idx = uniqueTexts.size();
                uniqueIndexByText.put(normalized, idx);
                uniqueTexts.add(normalized);
            }
            nodeToUniqueIndex[i] = idx;
        }

        StringBuilder payload = new StringBuilder();
        for (int i = 0; i < uniqueTexts.size(); i++) {
            if (i > 0) {
                payload.append('\n');
            }
            payload.append(uniqueTexts.get(i));
        }

        android.content.SharedPreferences prefs = getSharedPreferences("SettingsPrefs", MODE_PRIVATE);
        String targetLang = prefs.getString("saved_translate_target_lang_code", "as");
        String engine = prefs.getString("saved_translation_engine", "google");
        final int generation = assistTranslateGeneration;

        new com.miqu.android.search.textprocessors.translate.SimplyTranslateClient().translateText(
                payload.toString(),
                "auto",
                targetLang,
                engine,
                new com.miqu.android.search.textprocessors.translate.SimplyTranslateClient.TranslateCallback() {
                    @Override
                    public void onSuccess(String translatedText) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()
                                    || generation != assistTranslateGeneration
                                    || assistTextTestOverlay == null) {
                                return;
                            }
                            String[] lines = translatedText != null
                                    ? translatedText.split("\\r?\\n", -1)
                                    : new String[0];
                            List<String> mapped = new ArrayList<>(rawValues.size());
                            for (int i = 0; i < rawValues.size(); i++) {
                                int uIdx = nodeToUniqueIndex[i];
                                String translated = (uIdx >= 0 && uIdx < lines.length && !lines[uIdx].trim().isEmpty())
                                        ? lines[uIdx].trim()
                                        : rawValues.get(i);
                                mapped.add(translated);
                            }
                            assistTextTranslated = true;
                            assistTextTestOverlay.setDisplayLabels(mapped);
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()
                                    || generation != assistTranslateGeneration
                                    || assistTextTestOverlay == null) {
                                return;
                            }
                            assistTextOverlayVisible = false;
                            assistTextTestOverlay.setShowTestLabels(false);
                            Toast.makeText(VoicePlateActivity.this,
                                    message != null ? message : "Translation failed",
                                    Toast.LENGTH_SHORT).show();
                        });
                    }
                });
    }

    private void setExpandedMode(boolean expanded) {
        setSheetState(expanded ? SheetState.EXPANDED : SheetState.COLLAPSED);
    }

    private void setSheetState(@NonNull SheetState targetState) {
        sheetState = targetState;
        boolean superCollapsed = (targetState == SheetState.SUPER_COLLAPSED);
        boolean expanded = (targetState == SheetState.EXPANDED);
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
        if (assistTextTestOverlay != null) {
            assistTextTestOverlay.setVisibility(expanded ? View.GONE : View.VISIBLE);
            assistTextTestOverlay.setShowTestLabels(!expanded && assistTextOverlayVisible);
        }
        if (bottomHost != null) {
            android.view.ViewGroup.LayoutParams hostLp = bottomHost.getLayoutParams();
            hostLp.height = expanded
                    ? android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            bottomHost.setLayoutParams(hostLp);
        }
        if (superCollapsedBar != null) {
            superCollapsedBar.setVisibility(superCollapsed ? View.VISIBLE : View.GONE);
        }
        if (sheetContainer != null) {
            sheetContainer.setVisibility(superCollapsed ? View.GONE : View.VISIBLE);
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
        if (contentFrame != null) {
            android.widget.LinearLayout.LayoutParams frameLp =
                    (android.widget.LinearLayout.LayoutParams) contentFrame.getLayoutParams();
            frameLp.height = expanded ? 0 : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            frameLp.weight = expanded ? 1f : 0f;
            contentFrame.setLayoutParams(frameLp);
        }
        if (recyclerView != null) {
            recyclerView.setVisibility(expanded ? View.VISIBLE : View.GONE);
            if (expanded && !messageList.isEmpty()) {
                recyclerView.scrollToPosition(messageList.size() - 1);
            }
        }
        updateSuggestionsVisibility();
        if (expandButton != null) {
            expandButton.setIconResource(expanded ? R.drawable.ic_collapse_sheet : R.drawable.ic_expand_full);
            expandButton.setContentDescription(expanded ? "Collapse" : "Expand");
        }
        if (rootLayout != null) {
            androidx.core.view.ViewCompat.requestApplyInsets(rootLayout);
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void setupDragHandle() {
        View dragHandle = findViewById(R.id.voice_plate_drag_handle);
        if (dragHandle == null) {
            return;
        }
        final float density = getResources().getDisplayMetrics().density;
        final float dragThresholdPx = 44f * density;
        final float tapSlopPx = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        final float[] downRawY = new float[1];
        final float[] lastDeltaY = new float[1];
        final boolean[] moved = new boolean[1];

        dragHandle.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    downRawY[0] = event.getRawY();
                    lastDeltaY[0] = 0f;
                    moved[0] = false;
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                    float dy = event.getRawY() - downRawY[0];
                    lastDeltaY[0] = dy;
                    if (Math.abs(dy) > tapSlopPx) {
                        moved[0] = true;
                    }
                    if (sheetContainer != null) {
                        if (!isExpanded && dy > 0f) {
                            sheetContainer.setTranslationY(dy);
                        } else if (!isExpanded && dy < 0f) {
                            sheetContainer.setTranslationY(Math.max(dy * 0.25f, -36f * density));
                        } else if (isExpanded && dy > 0f) {
                            sheetContainer.setTranslationY(Math.min(dy * 0.35f, 72f * density));
                        }
                    }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    float totalDy = lastDeltaY[0];
                    if (sheetContainer != null) {
                        sheetContainer.animate().translationY(0f).setDuration(150).start();
                    }
                    if (!moved[0]) {
                        setExpandedMode(!isExpanded);
                    } else if (totalDy < -dragThresholdPx && !isExpanded) {
                        setExpandedMode(true);
                    } else if (totalDy > dragThresholdPx) {
                        if (isExpanded) {
                            setExpandedMode(false);
                        } else {
                            finish();
                        }
                    }
                    return true;
            }
            return false;
        });
    }

    private void setupSuggestions() {
        suggestionEngine = new LocalSuggestionEngine(this);
        suggestionAdapter = new SuggestionAdapter(
                this,
                suggestionList,
                R.layout.item_voice_plate_suggestion,
                suggestion -> {
                    SuggestionType type = suggestion.getType();
                    if (type == SuggestionType.APP || type == SuggestionType.PHONE_NUMBER) {
                        finish();
                    }
                }
        );
        if (suggestionsRecyclerView != null) {
            suggestionsRecyclerView.setLayoutManager(new LinearLayoutManager(this));
            suggestionsRecyclerView.setAdapter(suggestionAdapter);
        }
        setupSuggestionChips();
        if (contentFrame != null) {
            contentFrame.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
                if ((bottom - top) != (oldBottom - oldTop)
                        && suggestionsCard != null
                        && suggestionsCard.getVisibility() == View.VISIBLE) {
                    suggestionsCard.post(this::adjustSuggestionsCardHeight);
                }
            });
        }
        if (inputEditText != null) {
            inputEditText.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    if (voiceMode || inputEditText.getVisibility() != View.VISIBLE) {
                        clearSuggestions();
                        return;
                    }
                    String text = s != null ? s.toString() : "";
                    if (text.trim().isEmpty()) {
                        clearSuggestions();
                        return;
                    }
                    suggestionUnbounded = false;
                    runSuggestionSearch(text, LocalSuggestionEngine.DEFAULT_DEBOUNCE_MS);
                }
            });
        }
    }

    private void setupSuggestionChips() {
        syncSuggestionChipVisibility();
        if (btnSuggestionsSeeAll != null) {
            btnSuggestionsSeeAll.setOnClickListener(v -> {
                if (selectedSuggestionCategory == LocalSuggestionEngine.Category.ALL || voiceMode) {
                    return;
                }
                String text = inputEditText != null && inputEditText.getText() != null
                        ? inputEditText.getText().toString()
                        : "";
                if (text.trim().isEmpty()) {
                    return;
                }
                suggestionUnbounded = true;
                btnSuggestionsSeeAll.setEnabled(false);
                btnSuggestionsSeeAll.setText("Loading...");
                runSuggestionSearch(text, 0L);
            });
        }
        if (suggestionChipGroup == null) {
            return;
        }
        suggestionChipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            int checkedId = checkedIds.isEmpty() ? R.id.chip_suggest_all : checkedIds.get(0);
            LocalSuggestionEngine.Category next = categoryForChipId(checkedId);
            if (next == selectedSuggestionCategory) {
                return;
            }
            selectedSuggestionCategory = next;
            suggestionUnbounded = false;
            if (suggestionsRecyclerView != null) {
                suggestionsRecyclerView.scrollToPosition(0);
            }
            String text = inputEditText != null && inputEditText.getText() != null
                    ? inputEditText.getText().toString()
                    : "";
            if (!text.trim().isEmpty() && !voiceMode) {
                runSuggestionSearch(text, 0L);
            }
        });
    }

    private void syncSuggestionChipVisibility() {
        android.content.SharedPreferences prefs = getSharedPreferences(LocalSuggestionEngine.SETTINGS_PREFS_NAME, MODE_PRIVATE);
        if (chipSuggestApps != null) {
            chipSuggestApps.setVisibility(prefs.getBoolean(LocalSuggestionEngine.KEY_INCLUDE_APPS, true) ? View.VISIBLE : View.GONE);
        }
        if (chipSuggestContacts != null) {
            chipSuggestContacts.setVisibility(prefs.getBoolean(LocalSuggestionEngine.KEY_INCLUDE_CONTACTS, true) ? View.VISIBLE : View.GONE);
        }
        if (chipSuggestFiles != null) {
            chipSuggestFiles.setVisibility(prefs.getBoolean(LocalSuggestionEngine.KEY_INCLUDE_FILES, true) ? View.VISIBLE : View.GONE);
        }
        if (chipSuggestMessages != null) {
            chipSuggestMessages.setVisibility(prefs.getBoolean(LocalSuggestionEngine.KEY_INCLUDE_MESSAGES, true) ? View.VISIBLE : View.GONE);
        }
    }

    private LocalSuggestionEngine.Category categoryForChipId(int checkedId) {
        if (checkedId == R.id.chip_suggest_apps) {
            return LocalSuggestionEngine.Category.APPS;
        }
        if (checkedId == R.id.chip_suggest_contacts) {
            return LocalSuggestionEngine.Category.CONTACTS;
        }
        if (checkedId == R.id.chip_suggest_files) {
            return LocalSuggestionEngine.Category.FILES;
        }
        if (checkedId == R.id.chip_suggest_messages) {
            return LocalSuggestionEngine.Category.MESSAGES;
        }
        return LocalSuggestionEngine.Category.ALL;
    }

    private void runSuggestionSearch(String text, long delayMs) {
        if (suggestionEngine == null) {
            return;
        }
        syncSuggestionChipVisibility();
        suggestionEngine.searchDebounced(text, selectedSuggestionCategory, suggestionUnbounded, delayMs, (query, results) -> {
            if (isFinishing() || isDestroyed() || voiceMode) {
                return;
            }
            suggestionList.clear();
            suggestionList.addAll(results);
            suggestionAdapter.notifyDataSetChanged();
            updateSuggestionsVisibility();
        });
    }

    private void clearSuggestions() {
        if (suggestionEngine != null) {
            suggestionEngine.cancel();
        }
        selectedSuggestionCategory = LocalSuggestionEngine.Category.ALL;
        suggestionUnbounded = false;
        if (chipSuggestAll != null && !chipSuggestAll.isChecked()) {
            chipSuggestAll.setChecked(true);
        }
        if (!suggestionList.isEmpty()) {
            suggestionList.clear();
            if (suggestionAdapter != null) {
                suggestionAdapter.notifyDataSetChanged();
            }
        }
        updateSuggestionsVisibility();
    }

    private String seeAllLabelForCategory(LocalSuggestionEngine.Category category) {
        switch (category) {
            case APPS:
                return "See all matching apps";
            case CONTACTS:
                return "See all matching contacts";
            case FILES:
                return "See all matching files";
            case MESSAGES:
                return "See all matching messages";
            default:
                return "See all matching results";
        }
    }

    private void updateSuggestionsVisibility() {
        boolean hasQuery = inputEditText != null
                && inputEditText.getVisibility() == View.VISIBLE
                && inputEditText.getText() != null
                && !inputEditText.getText().toString().trim().isEmpty();
        boolean hasResults = !suggestionList.isEmpty();
        boolean showSuggestions = !voiceMode && hasQuery
                && (hasResults || selectedSuggestionCategory != LocalSuggestionEngine.Category.ALL);
        boolean showSeeAll = showSuggestions
                && selectedSuggestionCategory != LocalSuggestionEngine.Category.ALL
                && !suggestionUnbounded
                && suggestionList.size() >= LocalSuggestionEngine.MAX_CATEGORY_RESULTS;

        if (suggestionsCard != null) {
            suggestionsCard.setVisibility(showSuggestions ? View.VISIBLE : View.GONE);
            if (suggestionsRecyclerView != null) {
                suggestionsRecyclerView.setVisibility(hasResults ? View.VISIBLE : View.GONE);
            }
            if (suggestionsEmptyView != null) {
                suggestionsEmptyView.setVisibility(showSuggestions && !hasResults ? View.VISIBLE : View.GONE);
            }
            if (suggestionsSeeAllFooter != null) {
                suggestionsSeeAllFooter.setVisibility(showSeeAll ? View.VISIBLE : View.GONE);
            }
            if (showSeeAll && btnSuggestionsSeeAll != null) {
                btnSuggestionsSeeAll.setEnabled(true);
                btnSuggestionsSeeAll.setText(seeAllLabelForCategory(selectedSuggestionCategory));
            }
            if (showSuggestions) {
                suggestionsCard.post(this::adjustSuggestionsCardHeight);
            }
        }

        if (compactReplyScroll != null) {
            boolean hasCompactContent = compactReplyTv != null && compactReplyTv.getText() != null
                    && compactReplyTv.getText().length() > 0;
            boolean showCompact = !isExpanded && !showSuggestions && hasCompactContent;
            compactReplyScroll.setVisibility(showCompact ? View.VISIBLE : View.GONE);
            if (compactReplyActions != null) {
                compactReplyActions.setVisibility(showCompact ? View.VISIBLE : View.GONE);
            }
            if (btnCompactSendBack != null) {
                btnCompactSendBack.setVisibility(isProcessTextCall ? View.VISIBLE : View.GONE);
            }
        }
    }

    private void adjustSuggestionsCardHeight() {
        if (suggestionsCard == null || suggestionsCard.getVisibility() != View.VISIBLE) {
            return;
        }
        int parentWidth = ((View) suggestionsCard.getParent()).getWidth();
        if (parentWidth <= 0) {
            return;
        }
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int marginPx = Math.round(12 * getResources().getDisplayMetrics().density);
        int maxHeight;
        if (isExpanded && contentFrame != null && contentFrame.getHeight() > marginPx) {
            int available = contentFrame.getHeight() - marginPx;
            maxHeight = messageList.isEmpty() ? available : Math.round(available * 0.70f);
        } else {
            maxHeight = Math.round(screenHeight * (isExpanded ? 0.55f : 0.30f));
        }

        suggestionsCard.measure(
                View.MeasureSpec.makeMeasureSpec(parentWidth, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(maxHeight + 1, View.MeasureSpec.AT_MOST)
        );
        int desiredHeight = suggestionsCard.getMeasuredHeight();
        int targetHeight = desiredHeight > maxHeight
                ? maxHeight
                : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
        android.view.ViewGroup.LayoutParams lp = suggestionsCard.getLayoutParams();
        if (lp.height != targetHeight) {
            lp.height = targetHeight;
            suggestionsCard.setLayoutParams(lp);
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

    private void updateAssistUriChip() {
        if (assistUriChip == null || assistUriChipText == null) {
            return;
        }
        if (assistWebUri == null || assistWebUri.isEmpty()) {
            assistUriChip.setVisibility(View.GONE);
            return;
        }
        assistUriChipText.setText(formatAssistUriLabel(assistWebUri));
        assistUriChip.setVisibility(View.VISIBLE);
    }

    private static String formatAssistUriLabel(String uriString) {
        try {
            Uri uri = Uri.parse(uriString);
            String host = uri.getHost();
            if (host != null && !host.isEmpty()) {
                return host.startsWith("www.") ? host.substring(4) : host;
            }
        } catch (Exception ignored) {
        }
        return uriString;
    }

    private void showAssistUriMenu(View anchor) {
        if (assistWebUri == null || assistWebUri.isEmpty()) {
            return;
        }
        androidx.appcompat.widget.PopupMenu popup = new androidx.appcompat.widget.PopupMenu(this, anchor);
        final int menuAsk = 1;
        final int menuCopy = 2;
        final int menuShare = 3;
        final int menuOpen = 4;
        popup.getMenu().add(android.view.Menu.NONE, menuAsk, 0, "Ask Miqu about this link");
        popup.getMenu().add(android.view.Menu.NONE, menuCopy, 1, "Copy link");
        popup.getMenu().add(android.view.Menu.NONE, menuShare, 2, "Share link");
        popup.getMenu().add(android.view.Menu.NONE, menuOpen, 3, "Open in browser");
        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == menuAsk) {
                if (inputEditText != null) {
                    String current = inputEditText.getText() != null ? inputEditText.getText().toString() : "";
                    String next = current.isEmpty()
                            ? assistWebUri + " "
                            : (current.contains(assistWebUri) ? current : assistWebUri + " " + current);
                    inputEditText.setText(next);
                    inputEditText.setSelection(next.length());
                    deCompressSearchView(inputEditText);
                    inputEditText.requestFocus();
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) {
                        imm.showSoftInput(inputEditText, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                    }
                }
                return true;
            } else if (id == menuCopy) {
                android.content.ClipboardManager clipboard =
                        (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (clipboard != null) {
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Link", assistWebUri));
                    Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show();
                }
                return true;
            } else if (id == menuShare) {
                Intent shareIntent = new Intent(Intent.ACTION_SEND);
                shareIntent.setType("text/plain");
                shareIntent.putExtra(Intent.EXTRA_TEXT, assistWebUri);
                startActivity(Intent.createChooser(shareIntent, "Share link"));
                return true;
            } else if (id == menuOpen) {
                try {
                    Intent viewIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(assistWebUri));
                    startActivity(viewIntent);
                } catch (android.content.ActivityNotFoundException e) {
                    Toast.makeText(this, "No browser found to open link", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            return false;
        });
        popup.show();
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