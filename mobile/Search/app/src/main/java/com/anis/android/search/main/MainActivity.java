package com.anis.android.search.main;
import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.FileNotFoundException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import android.os.Environment;
import android.widget.Toast;

import com.anis.android.search.ai.AiChatActivity;
import com.anis.android.search.news.NewsActivity;
import com.anis.android.search.R;
import com.anis.android.search.lens.LensActivity;
import com.anis.android.search.textprocessors.define.Define;
import com.anis.android.search.websearch.SearchResultsActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.checkbox.MaterialCheckBox;
import com.google.android.material.imageview.ShapeableImageView;
import com.google.android.material.progressindicator.LinearProgressIndicator;


public class MainActivity extends AppCompatActivity {
    private static final int RECORD_AUDIO_PERMISSION_REQUEST_CODE = 200;
    private static final int MESSAGE_PERMISSION_REQUEST_CODE = 555;
    private static final int READ_CONTACTS_PERMISSION_REQUEST_CODE = 655;
    private final int LOADING_DELAY_AFTER_TEXT_CHANGED=450;
    private List<Suggestion> suggestions;
    private SuggestionAdapter suggestionAdapter;
    private Handler debounceHandler;
    private Runnable debounceRunnable;
    private LinearProgressIndicator progressBar;
    private com.google.android.material.textfield.TextInputEditText inputEditText;
    private ShapeableImageView searchFilterImageView, micImage, translateImage,aiIcon;
    private MaterialButton lensButton, settingsButton, newsButton,ollamaButton;
    private RecyclerView suggestionsRecyclerView;
    private boolean includeApps;
    private boolean includeMessages;
    private boolean includeContacts;
    private boolean includeFiles;
    private FileIndexer fileIndexer;
    private static final String FILTER_PREFS_NAME = "SearchFilterPreferences";
    private static final String KEY_INCLUDE_APPS = "include_apps";
    private static final String KEY_INCLUDE_MESSAGES = "include_messages";
    private static final String KEY_INCLUDE_CONTACTS = "include_contacts";
    private static final String KEY_INCLUDE_FILES = "include_files";
    private static final String SETTINGS_PREFS_NAME = "SettingsPrefs";
    private static SharedPreferences settingsPreferences;
    private static final String KEY_DIRECT_SEARCH_FOCUS = "direct_search_focus";
    private static final String KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER = "open_search_in_default_browser";
    private static final String KEY_OPEN_SEARCH_IN_SELF_ACTIVITY = "open_search_in_self_activity";
    private static final String KEY_CREATE_CUSTOM_LINK_FOR_SEARCH = "create_custom_link_for_search";
    private static final String KEY_SELECTED_SEARCH_ENGINE_BROWSER = "selected_search_engine_browser";
    private static final String KEY_CUSTOM_TEMPLATE_URL = "custom_url_template";
    private static final String KEY_API_KEY = "api_key";//google
    private static final String KEY_ENGINE_ID = "engine_key";//google
    private boolean openInBrowser;
    private boolean openInSelfActivity;
    private boolean createCustomUrlForSearch;
    private String savedWebEngine;
    private String savedApiKey;
    private String savedEngineId;
    private String savedCustomUrl;
    private SpeechRecognizer speechRecognizer;




    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        fileIndexer = new FileIndexer(this);
        inputEditText = findViewById(R.id.input_edit_text);
        searchFilterImageView = findViewById(R.id.search_filter);
        progressBar = findViewById(R.id.progress_bar);
        searchFilterImageView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showFilterPopup();
            }
        });


        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
        speechRecognizer.setRecognitionListener(new RecognitionListener() {
            @Override
            public void onReadyForSpeech(Bundle params) {

            }

            @Override
            public void onBeginningOfSpeech() {

            }

            @Override
            public void onRmsChanged(float rmsdB) {

            }

            @Override
            public void onBufferReceived(byte[] buffer) {

            }

            @Override
            public void onEndOfSpeech() {

            }

            @Override
            public void onError(int error) {

            }

            @Override
            public void onResults(Bundle results) {
                ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && matches.size() > 0) {
                    String recognizedText = matches.get(0);
                    inputEditText.setText(recognizedText);
                    inputEditText.setSelection(recognizedText.length());
                }

            }

            @Override
            public void onPartialResults(Bundle partialResults) {

            }
            @Override
            public void onEvent(int eventType, Bundle params) {

            }
        });

        suggestionsRecyclerView = findViewById(R.id.suggestions_recycler_view);
        suggestions = new ArrayList<>();
        suggestionAdapter = new SuggestionAdapter(MainActivity.this, suggestions);
        suggestionsRecyclerView.setAdapter(suggestionAdapter);
        suggestionsRecyclerView.setLayoutManager(new LinearLayoutManager(this));
        debounceHandler = new Handler(Looper.getMainLooper());
        setupTextWatcher(inputEditText);
        inputEditText.setImeOptions(EditorInfo.IME_ACTION_GO);
        inputEditText.setOnEditorActionListener((TextView v, int actionId, KeyEvent event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO) {
                String query = inputEditText.getText().toString();
                startWebSearch(query);
            }
            return true;
        });
        micImage = findViewById(R.id.mic_image_view);
        micImage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(MainActivity.this, new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_PERMISSION_REQUEST_CODE);
                } else {
                    startListening();
                }
            }
        });


        settingsButton = findViewById(R.id.settings_button);
        lensButton = findViewById(R.id.lens_button);
        newsButton = findViewById(R.id.news_button);
        translateImage = findViewById(R.id.translate_icon);
        aiIcon = findViewById(R.id.ai_icon);
        ollamaButton = findViewById(R.id.ollama_button);
        ollamaButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
            Toast.makeText(MainActivity.this, "To run go to Assistant and ask with @ai.", Toast.LENGTH_LONG).show();
            }
        });
        settingsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchAppSettingsActivity();
            }
        });
        lensButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchLensActivity();
            }
        });
        newsButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchNewsActivity();
            }
        });
        translateImage.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchTranslateActivity(inputEditText.getText().toString());

            }
        });
        aiIcon.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAiChatActivity(inputEditText.getText().toString());
            }
        });

        translateImage.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                openDefineActivity(inputEditText.getText().toString());
                return true;
            }
        });





        OnBackPressedCallback onBackPressedCallback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (!inputEditText.getText().toString().isEmpty()) {
                    inputEditText.clearFocus();
                    inputEditText.setText("");
                } else if (inputEditText.getText().toString().isEmpty() & inputEditText.hasFocus()) {
                    inputEditText.clearFocus();
                } else {
                    finish();
                }
            }
        };

        getOnBackPressedDispatcher().addCallback(this, onBackPressedCallback);
        loadSettingsPreferences();
        loadFilterPreferences();

        if((getIntent().hasExtra("WIDGET_ACTION"))){
            if (Objects.equals(getIntent().getStringExtra("WIDGET_ACTION"), "WIDGET_ACTION_LENS")) {
                Log.d("MainActivity", "Launching lens");
                launchLensActivity();
            }
        }


        if (Objects.equals(getIntent().getAction(), "android.speech.action.WEB_SEARCH")) {
            Log.d("MainActivity", "Searching web");
            if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(MainActivity.this, new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_PERMISSION_REQUEST_CODE);
            } else {
                startListening();
            }

        }
    }

    private void openDefineActivity(String string) {
        Intent defineIntent = new Intent(MainActivity.this, Define.class);
        defineIntent.putExtra(Intent.EXTRA_PROCESS_TEXT,string);
        startActivity(defineIntent);
    }

    private void openAiChatActivity(String input) {
        Intent intent = new Intent(MainActivity.this, AiChatActivity.class);
        intent.putExtra("INPUT",input);
        startActivity(intent);
    }

    private void launchTranslateActivity(String input) {
        Intent translateIntent = new Intent();
        translateIntent.setAction(Intent.ACTION_TRANSLATE);
        translateIntent.putExtra(Intent.EXTRA_TEXT,input);
        startActivity(translateIntent);

    }


    private void startListening() {
        Intent recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US"); // Change language if needed
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        speechRecognizer.startListening(recognizerIntent);
    }


    private void loadSettingsPreferences() {
        settingsPreferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        boolean directSearchFocus = settingsPreferences.getBoolean(KEY_DIRECT_SEARCH_FOCUS, false);
        if (directSearchFocus) {
            if (!inputEditText.hasFocus()) {
                inputEditText.requestFocus();
            }
        }
        openInBrowser = settingsPreferences.getBoolean(KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER, true);
        openInSelfActivity = settingsPreferences.getBoolean(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY, false);
        createCustomUrlForSearch = settingsPreferences.getBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false);
        savedWebEngine = settingsPreferences.getString(KEY_SELECTED_SEARCH_ENGINE_BROWSER, "duck");
        savedApiKey = settingsPreferences.getString(KEY_API_KEY, null);
        savedEngineId = settingsPreferences.getString(KEY_ENGINE_ID, null);
        savedCustomUrl = settingsPreferences.getString(KEY_CUSTOM_TEMPLATE_URL, null);
    }

    private void launchAppSettingsActivity() {
        Intent launchSettings = new Intent(MainActivity.this, SettingsActivity.class);
        startActivity(launchSettings);
    }

    private void loadFilterPreferences() {
        SharedPreferences preferences = getSharedPreferences(FILTER_PREFS_NAME, MODE_PRIVATE);
        includeApps = preferences.getBoolean(KEY_INCLUDE_APPS, true);
        includeMessages = preferences.getBoolean(KEY_INCLUDE_MESSAGES, false);
        includeContacts = preferences.getBoolean(KEY_INCLUDE_CONTACTS, false);
        includeFiles = preferences.getBoolean(KEY_INCLUDE_FILES, false);
    }


    private void showFilterPopup() {
        View filterView = LayoutInflater.from(this).inflate(R.layout.dialog_search_filter, null);
        PopupWindow filterPopup = new PopupWindow(filterView,
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                true);
        MaterialCheckBox switchApps = filterView.findViewById(R.id.switch_apps);
        MaterialCheckBox switchMessages = filterView.findViewById(R.id.switch_messages);
        MaterialCheckBox switchContacts = filterView.findViewById(R.id.switch_contacts);
        MaterialCheckBox switchFiles = filterView.findViewById(R.id.switch_files);
        switchApps.setChecked(includeApps);
        switchMessages.setChecked(includeMessages);
        switchContacts.setChecked(includeContacts);
        switchFiles.setChecked(includeFiles);

        switchApps.setOnCheckedChangeListener((buttonView, isChecked) -> includeApps = isChecked);
        switchMessages.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                    filterPopup.dismiss();
                    ActivityCompat.requestPermissions(MainActivity.this, new String[]{Manifest.permission.READ_SMS}, MESSAGE_PERMISSION_REQUEST_CODE);
                } else {
                    includeMessages = isChecked;
                }
            }
        });
        switchContacts.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                    filterPopup.dismiss();
                    ActivityCompat.requestPermissions(MainActivity.this, new String[]{Manifest.permission.READ_CONTACTS}, READ_CONTACTS_PERMISSION_REQUEST_CODE);
                } else {
                    includeContacts = isChecked;
                }
            }
        });
        switchFiles.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (!Environment.isExternalStorageManager()) {
                    Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                    Uri uri = Uri.fromParts("package", getPackageName(), null);
                    intent.setData(uri);
                    startActivity(intent);
                    finish();
                } else {
                    if (fileIndexer.getFileCount() < 2) {
                        Toast.makeText(MainActivity.this, "Indexing files.", Toast.LENGTH_SHORT).show();
                        fileIndexer.startIndexing();
                        includeFiles = isChecked;
                    } else {
                        includeFiles = isChecked;
                        saveFilterPreferences();
                    }
                }
            }
        });

        MaterialButton btnSave = filterView.findViewById(R.id.btn_save_this_session);
        MaterialButton btnSavePersisting = filterView.findViewById(R.id.btn_save_persisting);

        btnSave.setOnClickListener(v -> {
            String input = String.valueOf(inputEditText.getText());
            inputEditText.setText(input);
            inputEditText.clearFocus();
            filterPopup.dismiss();
        });

        btnSavePersisting.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveFilterPreferences();
                String input = String.valueOf(inputEditText.getText());
                inputEditText.setText(input);
                inputEditText.clearFocus();
                filterPopup.dismiss();

            }
        });
        filterPopup.showAtLocation(searchFilterImageView, Gravity.CENTER, 0, 0);
        filterPopup.setElevation(10);
//        filterPopup.showAsDropDown(searchFilterImageView, 0, 15, Gravity.CENTER_HORIZONTAL);
        if (inputEditText.hasFocus()) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            imm.hideSoftInputFromWindow(inputEditText.getWindowToken(), 0);

        }
    }

    private void saveFilterPreferences() {
        SharedPreferences preferences = getSharedPreferences(FILTER_PREFS_NAME, MODE_PRIVATE);
        SharedPreferences.Editor editor = preferences.edit();
        editor.putBoolean(KEY_INCLUDE_APPS, includeApps);
        editor.putBoolean(KEY_INCLUDE_MESSAGES, includeMessages);
        editor.putBoolean(KEY_INCLUDE_CONTACTS, includeContacts);
        editor.putBoolean(KEY_INCLUDE_FILES, includeFiles);
        editor.apply(); // Save changes
    }

    private void setupTextWatcher(EditText inputEditText) {
        inputEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void afterTextChanged(Editable s) {
                SharedPreferences preferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
                if (s.toString().isEmpty()) {
                    suggestions.clear();
                    suggestionAdapter.notifyDataSetChanged();
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    debounceHandler.removeCallbacks(debounceRunnable);
                    debounceRunnable = () -> updateSuggestions(s.toString());
                    debounceHandler.postDelayed(debounceRunnable, LOADING_DELAY_AFTER_TEXT_CHANGED);
                }
            }

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }
        });
    }


    private void updateSuggestions(final String query) {
        if (query.isEmpty()) {
            progressBar.setVisibility(View.GONE);
            return;
        }
        new Thread(() -> {
            List<Suggestion> newSuggestions = new ArrayList<>();
            Set<String> uniqueSuggestions = new HashSet<>();

            if (query.matches("[+]?\\d+([\\+\\-\\*/]\\d+)*")) {
                if (query.matches("\\+?\\d+")) {
                    newSuggestions.add(new Suggestion("Call " + query,
                            AppCompatResources.getDrawable(this, R.drawable.ic_phone), query, null, SuggestionType.PHONE_NUMBER));
                } else {
                    double result = evaluateExpression(query);
                    newSuggestions.add(new Suggestion(result +" (Math)",
                            AppCompatResources.getDrawable(this, R.drawable.ic_equals),
                            String.valueOf(result), null, SuggestionType.MATH_RESULT));
                }
            }

            //Custom predefined suggestion
            String[] custom_predefined_suggestions = getResources().getStringArray(R.array.custom_predefined_suggestions);
            for (String suggestion : custom_predefined_suggestions) {
                if (suggestion.toLowerCase().contains(query.toLowerCase())) {
                    newSuggestions.add(new Suggestion(suggestion, AppCompatResources.getDrawable(this, R.drawable.ic_pen), null, null, SuggestionType.CUSTOM_PREDEFINED_SUGGESTION));
                }
            }

            if (includeApps) {
                List<AppSuggestion> appSuggestions = getAppSuggestions(query);
                for (AppSuggestion app : appSuggestions) {
                    Drawable appIcon = getAppIcon(app.getAppName());
                    String suggestionText = app.getAppName();
                    if (uniqueSuggestions.add(suggestionText)) {
                        newSuggestions.add(new Suggestion(suggestionText, appIcon != null ? appIcon : AppCompatResources.getDrawable(this, R.drawable.ic_app), null, null, SuggestionType.APP));
                    }
                }
            }

            if (includeContacts) {
                try {
                    Cursor contacts = null;
                    if (isPhoneNumber(query)) {
                        // Query for contacts based on phone number
                        contacts = getContentResolver().query(
                                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                                new String[]{
                                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                                        ContactsContract.Contacts.LOOKUP_KEY,
                                        ContactsContract.Contacts.PHOTO_URI
                                },
                                ContactsContract.CommonDataKinds.Phone.NUMBER + " LIKE ?",
                                new String[]{"%" + query + "%"},  // Match query as part of the phone number
                                null);
                    } else {
                        // Query for contacts based on name
                        contacts = getContentResolver().query(
                                ContactsContract.Contacts.CONTENT_URI,
                                new String[]{
                                        ContactsContract.Contacts.DISPLAY_NAME,
                                        ContactsContract.Contacts.LOOKUP_KEY,
                                        ContactsContract.Contacts.PHOTO_URI
                                },
                                ContactsContract.Contacts.DISPLAY_NAME + " LIKE ?",
                                new String[]{"%" + query + "%"},  // Match query as part of the contact name
                                null);
                    }

                    if (contacts != null) {
                        while (contacts.moveToNext()) {
                            int nameIndex = contacts.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME);
                            int lookupKeyIndex = contacts.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY);
                            int photoUriIndex = contacts.getColumnIndex(ContactsContract.Contacts.PHOTO_URI);

                            if (nameIndex != -1 && lookupKeyIndex != -1) {
                                String name = contacts.getString(nameIndex);
                                String photoUri = photoUriIndex != -1 ? contacts.getString(photoUriIndex) : null;
                                Drawable contactPhoto = photoUri != null ? getContactPhoto(photoUri) : AppCompatResources.getDrawable(this, R.drawable.ic_contact);
                                Uri contactUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, contacts.getString(lookupKeyIndex));

                                // Add unique contact suggestions based on the name or phone number match
                                if (uniqueSuggestions.add(name)) {
                                    newSuggestions.add(new Suggestion(name, contactPhoto, contactUri.toString(), null, SuggestionType.CONTACT));
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }

            }
            if (includeFiles) {
                List<Suggestion> fileSuggestions = getFileSuggestions(query);
                for (Suggestion fileSuggestion : fileSuggestions) {
                    if (uniqueSuggestions.add(fileSuggestion.getText())) {
                        newSuggestions.add(fileSuggestion);
                    }
                }
            }


            if (includeMessages) {
                try (Cursor messages = getMessageSuggestions(query)) {
                    while (messages != null && messages.moveToNext()) {
                        int bodyIndex = messages.getColumnIndex("body");
                        int addressIndex = messages.getColumnIndex("address");
                        if (bodyIndex != -1 && addressIndex != -1) {
                            String messageSnippet = messages.getString(bodyIndex);
                            String address = messages.getString(addressIndex);
                            if (uniqueSuggestions.add(messageSnippet)) {
                                newSuggestions.add(new Suggestion(messageSnippet,AppCompatResources.getDrawable(this, R.drawable.ic_message), address, messageSnippet, SuggestionType.MESSAGE));
                            }
                        }
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }

            runOnUiThread(() -> {
                suggestions.clear();
                suggestions.addAll(newSuggestions);
                suggestionAdapter.notifyDataSetChanged();
                progressBar.setVisibility(View.GONE);

            });
        }).start();
    }



    private boolean isPhoneNumber(String query) {
        return query != null && query.matches("\\d+");
    }
    @Override
    protected void onResume() {
        super.onResume();
        loadSettingsPreferences();
    }

    private Drawable getAppIcon(String appName) {
        PackageManager packageManager = getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN, null);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo resolveInfo : packageManager.queryIntentActivities(intent, 0)) {
            if (resolveInfo.loadLabel(packageManager).toString().equalsIgnoreCase(appName)) {
                return resolveInfo.loadIcon(packageManager);
            }
        }
        return null;
    }

    private Drawable getContactPhoto(String photoUri) {
        try {
            return Drawable.createFromStream(getContentResolver().openInputStream(Uri.parse(photoUri)), "contactPhoto");
        } catch (FileNotFoundException e) {
            e.printStackTrace();
            return null;
        }
    }


    private Cursor getMessageSuggestions(String query) {
        return getContentResolver().query(Uri.parse("content://sms/"), new String[]{"_id", "body", "address"}, "body LIKE ?", new String[]{"%" + query + "%"}, null);
    }

    private List<AppSuggestion> getAppSuggestions(String query) {
        List<AppSuggestion> appSuggestions = new ArrayList<>();
        PackageManager packageManager = getPackageManager();
        for (ResolveInfo resolveInfo : packageManager.queryIntentActivities(new Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String appName = resolveInfo.loadLabel(packageManager).toString();
            if (appName.toLowerCase().contains(query.toLowerCase())) {
                appSuggestions.add(new AppSuggestion(appName));
            }
        }
        return appSuggestions;
    }


    private List<Suggestion> getFileSuggestions(String query) {
        List<Suggestion> fileSuggestions = new ArrayList<>();
        String searchQuery = "%" + query.toLowerCase() + "%";
        try (Cursor cursor = fileIndexer.getSuggestions(searchQuery)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String name = cursor.getString(cursor.getColumnIndex(FileIndexer.COLUMN_NAME));
                    String path = cursor.getString(cursor.getColumnIndex(FileIndexer.COLUMN_PATH));
                    Drawable fileIcon = AppCompatResources.getDrawable(this, R.drawable.ic_file); // Placeholder icon for files
                    fileSuggestions.add(new Suggestion(name, fileIcon, path, null, SuggestionType.FILE));
                }
            }
        } catch (Exception e) {
            Log.e("MainActivity", "Error retrieving file suggestions: " + e.getMessage());
        }

        return fileSuggestions;
    }




    @Override
    protected void onPause() {
        super.onPause();


    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
        }

    }

    private void launchLensActivity() {
        Intent lensIntent = new Intent(MainActivity.this, LensActivity.class);
        lensIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(lensIntent);
    }

    private void launchNewsActivity() {
        Intent newsIntent = new Intent(MainActivity.this, NewsActivity.class);
        newsIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(newsIntent);
    }


    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == RECORD_AUDIO_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startListening();
            } else {
                Toast.makeText(this, "Record audio permission is required to use this feature.", Toast.LENGTH_SHORT).show();
            }
        }
        if (requestCode == MESSAGE_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                includeMessages = true;
                saveFilterPreferences();
            } else {
                Toast.makeText(this, "Message permission is required to use this feature.", Toast.LENGTH_SHORT).show();
            }
        }
        if (requestCode == READ_CONTACTS_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                includeContacts = true;
                saveFilterPreferences();
            } else {
                Toast.makeText(this, "Contacts permission is required to use this feature.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void startWebSearch(String query) {


        if (openInBrowser) {
            String url = "";
            if (savedWebEngine.equals("google")) {
                url = "https://www.google.com/search?q=" + query;
            }
            if (savedWebEngine.equals("duck")) {
                url = "https://duckduckgo.com/?hps=1&q=" + query;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            if (intent.resolveActivity(getPackageManager()) != null) {
                startActivity(intent);
            }
        }
        if (openInSelfActivity) {
            Intent searchIntent = new Intent(this, SearchResultsActivity.class);
            searchIntent.putExtra("QUERY", query);
            searchIntent.putExtra("API_KEY", savedApiKey);
            searchIntent.putExtra("ENGINE_ID", savedEngineId);
            startActivity(searchIntent);
        }
        if (createCustomUrlForSearch) {
            String url = savedCustomUrl.replace("%query", query);
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            if (intent.resolveActivity(getPackageManager()) != null) {
                startActivity(intent);
            }
        }
    }


    private double evaluateExpression(String expression) {
        // Evaluate the expression and return the result
        return new Object() {
            int pos = -1, ch;

            void nextChar() {
                ch = (++pos < expression.length()) ? expression.charAt(pos) : -1;
            }

            boolean isDigit(char c) {
                return Character.isDigit(c);
            }

            double parse() {
                nextChar();
                double x = parseExpression();
                if (pos < expression.length()) throw new RuntimeException("Unexpected: " + (char) ch);
                return x;
            }

            double parseExpression() {
                double x = parseTerm();
                for (;;) {
                    if (eat('+')) x += parseTerm(); // addition
                    else if (eat('-')) x -= parseTerm(); // subtraction
                    else return x;
                }
            }

            double parseTerm() {
                double x = parseFactor();
                for (;;) {
                    if (eat('*')) x *= parseFactor(); // multiplication
                    else if (eat('/')) {
                        double divisor = parseFactor();
                        if (divisor == 0) throw new ArithmeticException("Division by zero");
                        x /= divisor; // division
                    }
                    else return x;
                }
            }


            double parseFactor() {
                if (eat('+')) return parseFactor(); // unary plus
                if (eat('-')) return -parseFactor(); // unary minus

                double x;
                int startPos = this.pos;
                if (eat('(')) { // parentheses
                    x = parseExpression();
                    eat(')');
                } else if (isDigit((char) ch) || ch == '.') { // numbers (including decimal point)
                    while (isDigit((char) ch) || ch == '.') nextChar();
                    x = Double.parseDouble(expression.substring(startPos, this.pos));
                } else {
                    throw new RuntimeException("Unexpected: " + (char) ch);
                }

                return x;
            }

            boolean eat(int charToEat) {
                while (ch == ' ') nextChar();
                if (ch == charToEat) {
                    nextChar();
                    return true;
                }
                return false;
            }
        }.parse();
    }
}