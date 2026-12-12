package com.miqu.android.search.assistant;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.PorterDuff;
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
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.search.EdgeToEdgeHelper;
import com.miqu.android.search.R;
import com.miqu.android.search.lens.LensActivity;
import com.google.android.material.textfield.TextInputEditText;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class VoicePlateActivity extends AppCompatActivity {
    public static final String EXTRA_ARGS = "AssistData";
    public static final String EXTRA_SETUP_ONLY = "com.miqu.android.search.EXTRA_ASSISTANT_SETUP_ONLY";
    private static final int RECORD_AUDIO_PERMISSION_REQUEST_CODE = 700;
    private  Uri imageUri;
    private long currentSessionToken = -1L;
    private BroadcastReceiver broadcastReceiver;
    private String broadcastName = "com.miqu.android.search.assistant.RESPONSE_TO_ASSIST";
    private String myPackageName ="com.miqu.android.search";
    private AppCompatImageButton decompressSearchViewButton,voiceIconButton,circleToSearchIcon,submitIcon,expandButton;
    private KeyguardManager keyguardManager;
    private TextInputEditText inputEditText;
    private List<Message> messageList = new ArrayList<>();
    private ChatAdapter adapter;
    //    private SearchView searchView;
    private boolean voiceMode = false;
    private boolean isExpanded = false;
    private ValueAnimator blinkAnimator;
    private PowerManager powerManager;
    private String welcomeMessageIfScreenIsOn = "Hi";
    private String TAG ="Voice Plate Activity";
    private TextToSpeech textToSpeech;
    private RecyclerView recyclerView;
    private View rootLayout, scrimView, sheetContainer, voiceModeSpacer;
    private android.widget.ScrollView compactReplyScroll;
    private TextView compactReplyTv;
    private int streamingMessageIndex = -1;



    @Override
    protected void onCreate(Bundle savedInstanceState) {
        broadcastReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || intent.getAction() == null || isFinishing() || isDestroyed()) {
                    return;
                }
                if (AssistInteractionSession.ACTION_ASSIST_SCREENSHOT_READY.equals(intent.getAction())) {
                    long token = intent.getLongExtra(AssistInteractionSession.EXTRA_SESSION_TOKEN, -1L);
                    String uriString = intent.getStringExtra(AssistInteractionSession.EXTRA_SCREENSHOT_URI);
                    if (uriString != null && (currentSessionToken <= 0 || token == currentSessionToken)) {
                        imageUri = Uri.parse(uriString);
                    }
                    return;
                }
                if (intent.getAction().equals(broadcastName)) {
                    String updatedText = intent.getStringExtra("RESPONSE");
                    String command = intent.getStringExtra("COMMAND");
                    String userMesssage = intent.getStringExtra("VOICE_QUERY");
                    if(userMesssage!=null){
                        addNewSentMessage(userMesssage);
                    }


                    if (updatedText != null) {
                        if (updatedText.contains("@stream_off")) {
                            streamingMessageIndex = -1;
                            return;
                        }

                        if (updatedText.contains("@stream_on")) {
                            updatedText = updatedText.replace("@stream_on", "").trim();
                            if (streamingMessageIndex == -1) {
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
        handleIntent();
    }

    private void clearChat() {
        messageList.clear();
        adapter.notifyDataSetChanged();
        if (compactReplyTv != null) {
            compactReplyTv.setText("");
        }
        if (compactReplyScroll != null) {
            compactReplyScroll.setVisibility(View.GONE);
        }
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        Log.d("VoicePlateActivity","OnNewIntent fired");
        handleIntent();
    }
    private void handleIntent() {
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_SETUP_ONLY, false)) {
            Toast.makeText(this, "Miqu launched for headset voice setup", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        if (!powerManager.isInteractive()) {
            speakWelcomeMessageAndGetVoice(true);
            finish();
            Log.d("VoicePlateActivity","PowerManager is not interactive hence getting SpeakWelcomeMessage and get voice and finish VPA");
        } else {
            Log.d("VoicePlateActivity","PowerManager is interactive hence showing UI");
            if (getIntent() != null && Objects.equals(getIntent().getAction(), broadcastName)) {
                String responseToAssist = getIntent().getStringExtra("RESPONSE");
                Log.d("VoicePlateActivity","Assist broadcast received.");
            } else {
                mainViewOnCreateCodesHere();
            }
        }


    }



    private void mainViewOnCreateCodesHere() {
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
        circleToSearchIcon = findViewById(R.id.circle_to_search_icon);
        rootLayout = rootView;
        scrimView = findViewById(R.id.voice_plate_scrim);
        sheetContainer = findViewById(R.id.assistant_sheet_container);
        voiceModeSpacer = findViewById(R.id.voice_mode_spacer);
        expandButton = findViewById(R.id.btn_expand_assistant);
        compactReplyScroll = findViewById(R.id.compact_reply_scroll);
        compactReplyTv = findViewById(R.id.compact_reply_tv);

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
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setAdapter(adapter);


//        if(Objects.equals(getIntent().getAction(), Intent.ACTION_VOICE_COMMAND)){
//            voiceMode = true;
//            VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, true);
//            //we can also take it to if powermanager not interactive. for now lets keep here. lets see the UI.if you directly want to to invisible mode
//            //theen no need to modify voice mode.
//
//        }

        addNewStatusMessage(welcomeMessageIfScreenIsOn);



        decompressSearchViewButton.setVisibility(View.GONE);
        if (voiceMode) {
            String welcomeMessageIfVoiceModeOn = "Speak Now";

            addNewStatusMessage(welcomeMessageIfVoiceModeOn);
//            outputBox.setText(welcomeMessageIfVoiceModeOn);
            inputEditText.clearFocus();
            speakWelcomeMessageAndGetVoice(false);
            compressSearchView(inputEditText);
        }
        voiceIconButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ContextCompat.checkSelfPermission(VoicePlateActivity.this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(VoicePlateActivity.this, new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_PERMISSION_REQUEST_CODE);
                } else {
                    Intent getVoiceIntent = new Intent(VoicePlateActivity.this, GetVoice.class);
                    getVoiceIntent.putExtra("INTERACTION_MODE", false);
                    startService(getVoiceIntent);
                    String messageIfVoiceIconClicked = "Listening";
                    addNewStatusMessage(messageIfVoiceIconClicked);
                    VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, true);
                    inputEditText.clearFocus();
                    compressSearchView(inputEditText);
                }
            }
        });
        decompressSearchViewButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, false);
                stopService(new Intent(VoicePlateActivity.this, GetVoice.class));
                if (textToSpeech != null) {
                    try {
                        textToSpeech.stop();
                    } catch (Exception ignored) {
                    }
                }
                if (voiceIconButton != null) {
                    voiceIconButton.clearColorFilter();
                }
                deCompressSearchView(inputEditText);
                if (inputEditText != null) {
                    inputEditText.requestFocus();
                }
            }
        });

//        inputEditText.setOnEditorActionListener((TextView v, int actionId, KeyEvent event) -> {
//            if (actionId == EditorInfo.IME_ACTION_SEND) {
//                String query = inputEditText.getText().toString();
//                // Base64 encode the query
//                String encodedQuery = Base64.encodeToString(query.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
//                inputEditText.setText("");
//                launchServiceProcessInput(encodedQuery);
//                VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, false);
//            }
//            return true;
//        });


        submitIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String query = inputEditText.getText() != null ? inputEditText.getText().toString().trim() : "";
                if (query.isEmpty()) {
                    return;
                }
                addNewSentMessage(query);
                Log.d("Sent query:", query);
                String encodedQuery = Base64.encodeToString(query.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
                if (inputEditText.getText() != null) {
                    inputEditText.getText().clear();
                }
                inputEditText.requestFocus();
                launchServiceProcessInput(encodedQuery);
                VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, false);
            }
        });
//        inputEditText.setOnEditorActionListener((TextView v, int actionId, KeyEvent event) -> {
//            if (actionId == EditorInfo.IME_ACTION_GO) {
//                String query = inputEditText.getText().toString();
//                inputEditText.setText("");
//                launchServiceProcessInput(query);
//                VoiceModePreferenceManager.setVoiceMode(VoicePlateActivity.this, false);
//
//            }
//            return true;
//        });




        imageUri = null;
        currentSessionToken = -1L;
        Bundle args = getIntent().getBundleExtra(EXTRA_ARGS);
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
        circleToSearchIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (imageUri == null && currentSessionToken > 0) {
                    java.io.File fallbackFile = AssistInteractionSession.getScreenshotFile(VoicePlateActivity.this, currentSessionToken);
                    if (fallbackFile.exists() && fallbackFile.length() > 0) {
                        imageUri = Uri.fromFile(fallbackFile);
                    }
                }
                if (imageUri == null) {
                    Toast.makeText(VoicePlateActivity.this, "No screen capture available.", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent sendUriToLens = new Intent(VoicePlateActivity.this, LensActivity.class);
                sendUriToLens.putExtra("IMAGE_URI_RECEVIED_FROM_ASSIST", imageUri.toString());
                startActivity(sendUriToLens);
            }
        });


    }


    private void launchServiceProcessInput(String query) {
        Intent serviceIntent = new Intent(this, ProcessInput.class);
        serviceIntent.putExtra("MAIN_QUERY", query);
        this.startService(serviceIntent);
    }


    private void compressSearchView(TextInputEditText editText) {
        if (decompressSearchViewButton != null) {
            decompressSearchViewButton.setVisibility(View.VISIBLE);
        }
        if (voiceModeSpacer != null) {
            voiceModeSpacer.setVisibility(View.VISIBLE);
        }
        if (editText != null) {
            editText.setVisibility(View.GONE);
        }
        if (submitIcon != null) {
            submitIcon.setVisibility(View.GONE);
        }
    }

    private void deCompressSearchView(TextInputEditText editText) {
        if (decompressSearchViewButton != null) {
            decompressSearchViewButton.setVisibility(View.GONE);
        }
        if (voiceModeSpacer != null) {
            voiceModeSpacer.setVisibility(View.GONE);
        }
        if (editText != null) {
            editText.setVisibility(View.VISIBLE);
        }
        if (submitIcon != null) {
            submitIcon.setVisibility(View.VISIBLE);
        }
    }


    private void speakWelcomeMessageAndGetVoice(boolean startEvenIfFinishing) {
        say("Hi");
        if (ContextCompat.checkSelfPermission(VoicePlateActivity.this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(VoicePlateActivity.this, new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_PERMISSION_REQUEST_CODE);
        } else {
            Looper looper = Looper.myLooper();
            if (looper == null) {
                looper = Looper.getMainLooper();
            }
            Handler handler = new Handler(looper);
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!startEvenIfFinishing && (isFinishing() || isDestroyed())) {
                        return;
                    }
                    try {
                        Intent getVoiceIntent = new Intent(getApplicationContext(), GetVoice.class);
                        getVoiceIntent.putExtra("INTERACTION_MODE", false);
                        startService(getVoiceIntent);
                    } catch (IllegalStateException e) {
                        Log.e(TAG, "Unable to start GetVoice service", e);
                    }
                }
            }, 2000);
        }

    }

    private void handleVoiceIconState(String state) {
        if (state.equals("READY")) {
            int color = ContextCompat.getColor(this, R.color.very_dark_blue);
            voiceIconButton.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
        if (state.equals("SUCCESS")) {
            int color = ContextCompat.getColor(this, R.color.very_dark_green);
            voiceIconButton.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
        if (state.equals("ERROR")) {
            int color = ContextCompat.getColor(this, R.color.very_dark_red);
            voiceIconButton.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        }
    }

//    private void updateTextWithAnimation(final String text) {
//        final int delayMillis = 15; // Adjust the delay for text reveal speed
//        final int blinkDuration = 300; // Duration of blinking effect in milliseconds
//        final int length = text.length();
//        final Handler handler = new Handler(Looper.getMainLooper());
//        final Runnable revealRunnable = new Runnable() {
//            private int index = 0;
//            @Override
//            public void run() {
//                if (index <= length) {
//                    outputBox.setText(text.substring(0, index));
//                    index++;
//                    handler.postDelayed(this, delayMillis);
//                } else {
//                    stopBlinking(outputBox);
//                }
//            }
//        };
//        handler.post(revealRunnable);
//        startBlinking(outputBox, blinkDuration);
//    }

    private void startBlinking(final TextView textView, int duration) {
        blinkAnimator = ValueAnimator.ofFloat(0.2f, 1); // Adjust alpha range
        blinkAnimator.setDuration(duration); // Duration of blinking animation
        blinkAnimator.setRepeatCount(ValueAnimator.INFINITE);
        blinkAnimator.setRepeatMode(ValueAnimator.REVERSE);
        blinkAnimator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float alpha = (Float) animation.getAnimatedValue();
                textView.setAlpha(alpha);
            }
        });
        blinkAnimator.start();
    }

    private void stopBlinking(TextView textView) {
        if (blinkAnimator != null) {
            blinkAnimator.cancel();
            blinkAnimator = null;
        }
        textView.setAlpha(1);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (broadcastReceiver != null) {
            unregisterReceiver(broadcastReceiver);
            broadcastReceiver = null;
        }
        if (textToSpeech != null) {
            textToSpeech.stop();
            textToSpeech.shutdown();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == RECORD_AUDIO_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {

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
            compactReplyScroll.setVisibility(!expanded && hasCompactContent ? View.VISIBLE : View.GONE);
        }
        if (expandButton != null) {
            expandButton.setImageResource(expanded ? R.drawable.ic_collapse_sheet : R.drawable.ic_expand_full);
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

    private void addNewSentMessage(String message){
        messageList.add(new Message(message, true)); // Sent
        adapter.notifyItemInserted(messageList.size() - 1);
        recyclerView.scrollToPosition(messageList.size() - 1);
        if (compactReplyTv != null) {
            compactReplyTv.setText("");
        }
        if (compactReplyScroll != null && !isExpanded) {
            android.view.ViewGroup.LayoutParams lp = compactReplyScroll.getLayoutParams();
            lp.height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
            compactReplyScroll.setLayoutParams(lp);
            compactReplyScroll.setVisibility(View.GONE);
        }
    }
    private void addNewReceivedMessage(String message){
        messageList.add(new Message(message, false)); // Received
        adapter.notifyItemInserted(messageList.size() - 1);
        recyclerView.scrollToPosition(messageList.size() - 1);
        updateCompactReply(message);
    }

}