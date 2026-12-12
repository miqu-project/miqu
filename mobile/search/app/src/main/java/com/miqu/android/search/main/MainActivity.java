package com.miqu.android.search.main;
import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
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
import android.view.MenuItem;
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
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import android.os.Environment;
import android.widget.Toast;

import com.miqu.android.search.EdgeToEdgeHelper;
import com.miqu.android.search.ai.AiChatActivity;
import com.miqu.android.search.news.NewsAdapter;
import com.miqu.android.search.news.NewsArticle;
import com.miqu.android.search.news.NewsFetcher;
import com.miqu.android.search.news.NewsLoadFooterAdapter;
import com.miqu.android.search.R;
import com.miqu.android.search.lens.LensActivity;
import com.miqu.android.search.textprocessors.define.Define;
import com.miqu.android.search.textprocessors.translate.Translate;
import com.miqu.android.search.websearch.SearchResultsActivity;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.search.SearchBar;
import com.google.android.material.search.SearchView;


public class MainActivity extends AppCompatActivity {
    private static final int RECORD_AUDIO_PERMISSION_REQUEST_CODE = 200;
    private static final int MESSAGE_PERMISSION_REQUEST_CODE = 555;
    private static final int READ_CONTACTS_PERMISSION_REQUEST_CODE = 655;
    private static final int STORAGE_PERMISSION_REQUEST_CODE = 656;
    private final int LOADING_DELAY_AFTER_TEXT_CHANGED=450;
    private List<Suggestion> suggestions;
    private SuggestionAdapter suggestionAdapter;
    private Handler debounceHandler;
    private Runnable debounceRunnable;
    private LinearProgressIndicator progressBar;
    private com.google.android.material.bottomnavigation.BottomNavigationView bottomNav;
    private View moreContainer;
    private SearchBar searchBar;
    private SearchView searchView;
    private EditText inputEditText;
    private SwipeRefreshLayout homeSwipeRefresh;
    private HomeHeaderAdapter homeHeaderAdapter;
    private NewsAdapter homeNewsAdapter;
    private NewsLoadFooterAdapter homeNewsFooterAdapter;
    private NewsFetcher homeNewsFetcher;
    private int newsCurrentPage = 1;
    private boolean isNewsLoading = false;
    private boolean hasMoreNewsPages = true;
    private String loadedNewsSourcesKey = null;
    private Chip chipApps, chipContacts, chipMessages, chipFiles;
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
    private static final String KEY_WIDGET_DIRECT_SEARCH_FOCUS = "widget_direct_search_focus";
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
    private final AtomicInteger searchSeq = new AtomicInteger(0);




    private static final String KEY_ACTIVE_TAB = "active_tab";
    private int activeNavTabId = R.id.nav_home;

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_ACTIVE_TAB, bottomNav != null ? bottomNav.getSelectedItemId() : activeNavTabId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            activeNavTabId = savedInstanceState.getInt(KEY_ACTIVE_TAB, R.id.nav_home);
        }
        setContentView(R.layout.activity_main);
        fileIndexer = new FileIndexer(this);
        bottomNav = findViewById(R.id.bottom_nav);
        moreContainer = findViewById(R.id.more_container);
        searchBar = findViewById(R.id.search_bar);
        searchView = findViewById(R.id.search_view);
        EdgeToEdgeHelper.applyFloatingSearchBarWithScrim(
                this,
                findViewById(R.id.main),
                findViewById(R.id.status_bar_scrim),
                findViewById(R.id.search_bar_container),
                findViewById(R.id.home_recycler_view),
                findViewById(R.id.suggestions_recycler_view)
        );
        searchView.setupWithSearchBar(searchBar);
        searchView.inflateMenu(R.menu.search_view_menu);
        inputEditText = searchView.getEditText();
        progressBar = findViewById(R.id.progress_bar);
        setupBottomNavigation();
        setupHomeFeed();
        searchBar.setOnMenuItemClickListener(this::handleMenuAction);
        searchView.setOnMenuItemClickListener(this::handleMenuAction);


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
                if (matches != null && !matches.isEmpty()) {
                    String recognizedText = matches.get(0);
                    if (!searchView.isShowing()) {
                        searchView.show();
                    }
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
        inputEditText.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        inputEditText.setOnEditorActionListener((TextView v, int actionId, KeyEvent event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                startWebSearch(getCurrentQuery());
                return true;
            }
            return false;
        });

        OnBackPressedCallback onBackPressedCallback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (searchView.isShowing()) {
                    searchView.hide();
                } else if (bottomNav != null && bottomNav.getSelectedItemId() == R.id.nav_more) {
                    bottomNav.setSelectedItemId(R.id.nav_home);
                } else {
                    finish();
                }
            }
        };

        getOnBackPressedDispatcher().addCallback(this, onBackPressedCallback);
        loadSettingsPreferences();
        loadFilterPreferences();
        setupFilterChips();
        handleLaunchIntent(getIntent());
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
    }

    private void handleLaunchIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        if (intent.getBooleanExtra(com.miqu.android.search.assistant.VoicePlateActivity.EXTRA_SETUP_ONLY, false)) {
            Toast.makeText(this, "Miqu launched for headset search setup", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if (intent.hasExtra("WIDGET_ACTION")) {
            String widgetAction = intent.getStringExtra("WIDGET_ACTION");
            if (Objects.equals(widgetAction, "WIDGET_ACTION_LENS")) {
                Log.d("MainActivity", "Launching lens");
                launchLensActivity();
            } else if (Objects.equals(widgetAction, "WIDGET_ACTION_SEARCH")) {
                if (settingsPreferences == null) {
                    settingsPreferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
                }
                if (settingsPreferences.getBoolean(KEY_WIDGET_DIRECT_SEARCH_FOCUS, true)) {
                    searchView.show();
                }
            } else if (Objects.equals(widgetAction, "WIDGET_ACTION_VOICE")) {
                if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(MainActivity.this, new String[]{Manifest.permission.RECORD_AUDIO}, RECORD_AUDIO_PERMISSION_REQUEST_CODE);
                } else {
                    startListening();
                }
            }
        }
        if (Objects.equals(intent.getAction(), "android.speech.action.WEB_SEARCH")) {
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
        Intent translateIntent = new Intent(MainActivity.this, Translate.class);
        translateIntent.setAction(Intent.ACTION_TRANSLATE);
        translateIntent.putExtra(Intent.EXTRA_PROCESS_TEXT, input);
        translateIntent.putExtra(Intent.EXTRA_TEXT, input);
        startActivity(translateIntent);
    }


    private void startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this) || speechRecognizer == null) {
            Toast.makeText(this, "Speech recognition is not available on this device.", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent recognizerIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US"); // Change language if needed
        recognizerIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        speechRecognizer.startListening(recognizerIntent);
    }


    private void loadSettingsPreferences() {
        settingsPreferences = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        boolean directSearchFocus = settingsPreferences.getBoolean(KEY_DIRECT_SEARCH_FOCUS, false);
        if (directSearchFocus && !searchView.isShowing()) {
            searchView.show();
        }
        openInBrowser = settingsPreferences.getBoolean(KEY_OPEN_SEARCH_IN_DEFAULT_BROWSER, true);
        openInSelfActivity = settingsPreferences.getBoolean(KEY_OPEN_SEARCH_IN_SELF_ACTIVITY, false);
        createCustomUrlForSearch = settingsPreferences.getBoolean(KEY_CREATE_CUSTOM_LINK_FOR_SEARCH, false);
        savedWebEngine = settingsPreferences.getString(KEY_SELECTED_SEARCH_ENGINE_BROWSER, "duck");
        savedApiKey = settingsPreferences.getString(KEY_API_KEY, null);
        savedEngineId = settingsPreferences.getString(KEY_ENGINE_ID, null);
        savedCustomUrl = settingsPreferences.getString(KEY_CUSTOM_TEMPLATE_URL, null);
        boolean showNews = settingsPreferences.getBoolean("show_home_news_feed", true);
        if (!showNews) {
            hasMoreNewsPages = false;
            if (homeNewsAdapter != null) {
                homeNewsAdapter.setArticles(new ArrayList<>());
            }
            if (homeHeaderAdapter != null) {
                homeHeaderAdapter.setShowNewsHeader(false);
            }
            if (homeSwipeRefresh != null) {
                homeSwipeRefresh.setEnabled(false);
                homeSwipeRefresh.setRefreshing(false);
            }
        } else {
            if (homeSwipeRefresh != null) {
                homeSwipeRefresh.setEnabled(true);
            }
            String currentSourcesKey = NewsFetcher.getEnabledSourcesKey(this);
            if (loadedNewsSourcesKey != null
                    && !loadedNewsSourcesKey.equals(currentSourcesKey)
                    && homeNewsFetcher != null
                    && !isNewsLoading) {
                newsCurrentPage = 1;
                hasMoreNewsPages = true;
                loadHomeNewsPage(1, false);
            }
        }
    }

    private void setupBottomNavigation() {
        View swipeRefresh = findViewById(R.id.home_swipe_refresh);
        View homeRecycler = findViewById(R.id.home_recycler_view);
        if (bottomNav != null) {
            bottomNav.post(() -> {
                int h = bottomNav.getHeight();
                if (homeRecycler != null) {
                    homeRecycler.setPadding(
                            homeRecycler.getPaddingLeft(),
                            homeRecycler.getPaddingTop(),
                            homeRecycler.getPaddingRight(),
                            h);
                }
                if (moreContainer != null) {
                    moreContainer.setPadding(0, 0, 0, h);
                }
            });
            bottomNav.setOnItemSelectedListener(item -> {
                int id = item.getItemId();
                activeNavTabId = id;
                boolean showMore = id == R.id.nav_more;
                if (swipeRefresh != null) {
                    swipeRefresh.setVisibility(showMore ? View.GONE : View.VISIBLE);
                }
                if (moreContainer != null) {
                    moreContainer.setVisibility(showMore ? View.VISIBLE : View.GONE);
                }
                slideUpBottomNav();
                return id == R.id.nav_home || id == R.id.nav_more;
            });
            bottomNav.setSelectedItemId(activeNavTabId);
        }

        TextView versionText = findViewById(R.id.drawer_app_version);
        if (versionText != null) {
            try {
                String versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                if (versionName != null && !versionName.isEmpty()) {
                    versionText.setText("Version " + versionName);
                }
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }

        View drawerSettings = findViewById(R.id.drawer_settings);
        if (drawerSettings != null) {
            drawerSettings.setOnClickListener(v -> launchAppSettingsActivity());
        }

        View drawerNewsSettings = findViewById(R.id.drawer_news_settings);
        if (drawerNewsSettings != null) {
            drawerNewsSettings.setOnClickListener(v -> {
                Intent intent = new Intent(MainActivity.this, SettingsActivity.class);
                intent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_NEWS);
                startActivity(intent);
            });
        }

        View drawerAbout = findViewById(R.id.drawer_about);
        if (drawerAbout != null) {
            drawerAbout.setOnClickListener(v -> startActivity(new Intent(MainActivity.this, com.miqu.android.search.about.AboutActivity.class)));
        }

        View drawerExit = findViewById(R.id.drawer_exit);
        if (drawerExit != null) {
            drawerExit.setOnClickListener(v -> finishAffinity());
        }
    }

    private void slideUpBottomNav() {
        if (bottomNav == null) return;
        android.view.ViewGroup.LayoutParams lp = bottomNav.getLayoutParams();
        if (lp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            androidx.coordinatorlayout.widget.CoordinatorLayout.Behavior<?> behavior =
                    ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) lp).getBehavior();
            if (behavior instanceof com.google.android.material.behavior.HideBottomViewOnScrollBehavior) {
                @SuppressWarnings("unchecked")
                com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View> hideBehavior =
                        (com.google.android.material.behavior.HideBottomViewOnScrollBehavior<View>) behavior;
                hideBehavior.slideUp(bottomNav);
            }
        }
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


    private String getCurrentQuery() {
        Editable text = inputEditText.getText();
        return text != null ? text.toString() : "";
    }

    private boolean handleMenuAction(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_voice) {
            if (ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                        MainActivity.this,
                        new String[]{Manifest.permission.RECORD_AUDIO},
                        RECORD_AUDIO_PERMISSION_REQUEST_CODE
                );
            } else {
                startListening();
            }
            return true;
        } else if (id == R.id.action_filter) {
            showFilterPopup(searchView.isShowing() ? searchView : searchBar);
            return true;
        }
        return false;
    }

    private void setupFilterChips() {
        chipApps = findViewById(R.id.chip_apps);
        chipContacts = findViewById(R.id.chip_contacts);
        chipMessages = findViewById(R.id.chip_messages);
        chipFiles = findViewById(R.id.chip_files);
        syncFilterChips();

        chipApps.setOnCheckedChangeListener((btn, checked) -> {
            includeApps = checked;
            saveFilterPreferences();
            refreshCurrentQuery();
        });
        chipContacts.setOnCheckedChangeListener((btn, checked) -> {
            if (checked && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS)
                    != PackageManager.PERMISSION_GRANTED) {
                btn.setChecked(false);
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_CONTACTS},
                        READ_CONTACTS_PERMISSION_REQUEST_CODE);
                return;
            }
            includeContacts = checked;
            saveFilterPreferences();
            refreshCurrentQuery();
        });
        chipMessages.setOnCheckedChangeListener((btn, checked) -> {
            if (checked && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS)
                    != PackageManager.PERMISSION_GRANTED) {
                btn.setChecked(false);
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_SMS},
                        MESSAGE_PERMISSION_REQUEST_CODE);
                return;
            }
            includeMessages = checked;
            saveFilterPreferences();
            refreshCurrentQuery();
        });
        chipFiles.setOnCheckedChangeListener((btn, checked) -> {
            if (checked && !fileIndexer.hasStoragePermission()) {
                btn.setChecked(false);
                promptAllFilesPermission();
                return;
            }
            if (checked && fileIndexer.getFileCount() < 2) {
                Toast.makeText(this, "Indexing files.", Toast.LENGTH_SHORT).show();
                fileIndexer.startIndexing();
            }
            includeFiles = checked;
            saveFilterPreferences();
            refreshCurrentQuery();
        });
    }

    private void promptAllFilesPermission() {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("All files access required")
                .setMessage("To search and index files on your device, grant All files access.")
                .setPositiveButton("Grant", (dialog, which) -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                        intent.setData(Uri.fromParts("package", getPackageName(), null));
                        startActivity(intent);
                    } else {
                        ActivityCompat.requestPermissions(
                                this,
                                new String[]{Manifest.permission.READ_EXTERNAL_STORAGE},
                                STORAGE_PERMISSION_REQUEST_CODE
                        );
                    }
                })
                .setNeutralButton("Permissions", (dialog, which) -> {
                    Intent intent = new Intent(this, SettingsActivity.class);
                    intent.putExtra(SettingsActivity.EXTRA_SECTION, SettingsActivity.SECTION_PERMISSIONS);
                    startActivity(intent);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void syncFilterChips() {
        if (chipApps != null) chipApps.setChecked(includeApps);
        if (chipContacts != null) chipContacts.setChecked(includeContacts);
        if (chipMessages != null) chipMessages.setChecked(includeMessages);
        if (chipFiles != null) chipFiles.setChecked(includeFiles);
    }

    private void setupHomeFeed() {
        homeSwipeRefresh = findViewById(R.id.home_swipe_refresh);
        RecyclerView homeRecyclerView = findViewById(R.id.home_recycler_view);

        homeHeaderAdapter = new HomeHeaderAdapter(new HomeHeaderAdapter.Listener() {
            @Override
            public void onAiChatClick() {
                openAiChatActivity(getCurrentQuery());
            }

            @Override
            public void onLensClick() {
                launchLensActivity();
            }

            @Override
            public void onTranslateClick() {
                launchTranslateActivity(getCurrentQuery());
            }

            @Override
            public void onDefineClick() {
                openDefineActivity(getCurrentQuery());
            }
        });
        homeNewsAdapter = new NewsAdapter(new ArrayList<>());
        homeNewsFooterAdapter = new NewsLoadFooterAdapter();

        if (homeRecyclerView != null) {
            homeRecyclerView.setLayoutManager(new LinearLayoutManager(this));
            homeRecyclerView.setAdapter(
                    new ConcatAdapter(homeHeaderAdapter, homeNewsAdapter, homeNewsFooterAdapter));
            homeRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    if (dy > 0 && hasMoreNewsPages && !isNewsLoading
                            && !recyclerView.canScrollVertically(1)) {
                        loadHomeNewsPage(++newsCurrentPage, false);
                    }
                }
            });
        }

        if (homeSwipeRefresh != null) {
            homeSwipeRefresh.setOnRefreshListener(() -> {
                newsCurrentPage = 1;
                hasMoreNewsPages = true;
                loadHomeNewsPage(newsCurrentPage, true);
            });
        }

        homeNewsFetcher = new NewsFetcher(this);
        loadHomeNewsPage(newsCurrentPage, false);
    }

    private void loadHomeNewsPage(int page, boolean forceRefresh) {
        if (homeNewsFetcher == null) {
            return;
        }
        SharedPreferences prefs = getSharedPreferences(SETTINGS_PREFS_NAME, MODE_PRIVATE);
        if (!prefs.getBoolean("show_home_news_feed", true)) {
            if (homeSwipeRefresh != null) {
                homeSwipeRefresh.setRefreshing(false);
            }
            return;
        }
        isNewsLoading = true;
        loadedNewsSourcesKey = NewsFetcher.getEnabledSourcesKey(this);
        if (page > 1 && homeNewsFooterAdapter != null) {
            homeNewsFooterAdapter.setLoadingMore(true);
        }

        homeNewsFetcher.fetchNewsAsync(page, forceRefresh, new NewsFetcher.NewsFetchCallback() {
            @Override
            public void onNewsFetched(List<NewsArticle> articles, boolean hasMore, boolean fromCache) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                isNewsLoading = false;
                hasMoreNewsPages = hasMore;
                if (homeSwipeRefresh != null) {
                    homeSwipeRefresh.setRefreshing(false);
                }
                if (homeNewsFooterAdapter != null) {
                    homeNewsFooterAdapter.setLoadingMore(false);
                }
                if (articles != null && !articles.isEmpty()) {
                    if (page == 1) {
                        homeNewsAdapter.setArticles(articles);
                    } else {
                        homeNewsAdapter.addArticles(articles);
                    }
                    if (homeHeaderAdapter != null) {
                        homeHeaderAdapter.setShowNewsHeader(true);
                    }
                } else if (page == 1) {
                    homeNewsAdapter.setArticles(new ArrayList<>());
                    if (homeHeaderAdapter != null) {
                        homeHeaderAdapter.setShowNewsHeader(false);
                    }
                }
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                isNewsLoading = false;
                if (homeSwipeRefresh != null) {
                    homeSwipeRefresh.setRefreshing(false);
                }
                if (homeNewsFooterAdapter != null) {
                    homeNewsFooterAdapter.setLoadingMore(false);
                }
                if ((forceRefresh || page > 1) && message != null && !message.isEmpty()) {
                    Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void refreshCurrentQuery() {
        String query = getCurrentQuery();
        if (!query.isEmpty()) {
            updateSuggestions(query);
        }
    }

    private void showFilterPopup(View anchor) {
        BottomSheetDialog filterSheet = new BottomSheetDialog(this);
        View filterView = LayoutInflater.from(this).inflate(R.layout.dialog_search_filter, null);
        filterSheet.setContentView(filterView);

        MaterialSwitch switchApps = filterView.findViewById(R.id.switch_apps);
        MaterialSwitch switchMessages = filterView.findViewById(R.id.switch_messages);
        MaterialSwitch switchContacts = filterView.findViewById(R.id.switch_contacts);
        MaterialSwitch switchFiles = filterView.findViewById(R.id.switch_files);
        switchApps.setChecked(includeApps);
        switchMessages.setChecked(includeMessages);
        switchContacts.setChecked(includeContacts);
        switchFiles.setChecked(includeFiles);

        switchApps.setOnCheckedChangeListener((buttonView, isChecked) -> includeApps = isChecked);
        switchMessages.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked && ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
                buttonView.setChecked(false);
                filterSheet.dismiss();
                ActivityCompat.requestPermissions(MainActivity.this, new String[]{Manifest.permission.READ_SMS}, MESSAGE_PERMISSION_REQUEST_CODE);
            } else {
                includeMessages = isChecked;
            }
        });
        switchContacts.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked && ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                buttonView.setChecked(false);
                filterSheet.dismiss();
                ActivityCompat.requestPermissions(MainActivity.this, new String[]{Manifest.permission.READ_CONTACTS}, READ_CONTACTS_PERMISSION_REQUEST_CODE);
            } else {
                includeContacts = isChecked;
            }
        });
        switchFiles.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked && !fileIndexer.hasStoragePermission()) {
                buttonView.setChecked(false);
                filterSheet.dismiss();
                promptAllFilesPermission();
            } else {
                if (isChecked && fileIndexer.getFileCount() < 2) {
                    Toast.makeText(MainActivity.this, "Indexing files.", Toast.LENGTH_SHORT).show();
                    fileIndexer.startIndexing();
                    includeFiles = true;
                } else {
                    includeFiles = isChecked;
                    saveFilterPreferences();
                }
            }
        });

        MaterialButton btnSave = filterView.findViewById(R.id.btn_save_this_session);
        MaterialButton btnSavePersisting = filterView.findViewById(R.id.btn_save_persisting);

        btnSave.setOnClickListener(v -> {
            syncFilterChips();
            refreshCurrentQuery();
            filterSheet.dismiss();
        });

        btnSavePersisting.setOnClickListener(v -> {
            saveFilterPreferences();
            syncFilterChips();
            refreshCurrentQuery();
            filterSheet.dismiss();
        });

        filterSheet.show();
        if (inputEditText.hasFocus()) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(inputEditText.getWindowToken(), 0);
            }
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
            searchSeq.incrementAndGet();
            progressBar.setVisibility(View.GONE);
            return;
        }
        final int seq = searchSeq.incrementAndGet();
        new Thread(() -> {
            List<Suggestion> newSuggestions = new ArrayList<>();
            Set<String> uniqueSuggestions = new HashSet<>();

            if (query.matches("[+]?\\d+([\\+\\-\\*/]\\d+)*")) {
                if (query.matches("\\+?\\d+")) {
                    newSuggestions.add(new Suggestion("Call " + query,
                            AppCompatResources.getDrawable(this, R.drawable.ic_phone), query, null, SuggestionType.PHONE_NUMBER));
                } else {
                    try {
                        double result = evaluateExpression(query);
                        newSuggestions.add(new Suggestion(result + " (Math)",
                                AppCompatResources.getDrawable(this, R.drawable.ic_equals),
                                String.valueOf(result), null, SuggestionType.MATH_RESULT));
                    } catch (Exception ignored) {
                    }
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
                Uri contactQueryUri = isPhoneNumber(query)
                        ? ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                        : ContactsContract.Contacts.CONTENT_URI;
                String[] projection = isPhoneNumber(query)
                        ? new String[]{
                                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                                ContactsContract.Contacts.LOOKUP_KEY,
                                ContactsContract.Contacts.PHOTO_URI
                        }
                        : new String[]{
                                ContactsContract.Contacts.DISPLAY_NAME,
                                ContactsContract.Contacts.LOOKUP_KEY,
                                ContactsContract.Contacts.PHOTO_URI
                        };
                String selection = (isPhoneNumber(query)
                        ? ContactsContract.CommonDataKinds.Phone.NUMBER
                        : ContactsContract.Contacts.DISPLAY_NAME) + " LIKE ?";

                try (Cursor contacts = getContentResolver().query(
                        contactQueryUri,
                        projection,
                        selection,
                        new String[]{"%" + query + "%"},
                        null)) {
                    if (contacts != null) {
                        while (contacts.moveToNext()) {
                            int nameIndex = contacts.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME);
                            int lookupKeyIndex = contacts.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY);
                            int photoUriIndex = contacts.getColumnIndex(ContactsContract.Contacts.PHOTO_URI);

                            if (nameIndex != -1 && lookupKeyIndex != -1) {
                                String name = contacts.getString(nameIndex);
                                String lookupKey = contacts.getString(lookupKeyIndex);
                                if (name == null || lookupKey == null) {
                                    continue;
                                }
                                String photoUri = photoUriIndex != -1 ? contacts.getString(photoUriIndex) : null;
                                Drawable contactPhoto = photoUri != null ? getContactPhoto(photoUri) : AppCompatResources.getDrawable(this, R.drawable.ic_contact);
                                Uri contactUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, lookupKey);

                                if (uniqueSuggestions.add(name)) {
                                    newSuggestions.add(new Suggestion(name, contactPhoto, contactUri.toString(), null, SuggestionType.CONTACT));
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    Log.e("MainActivity", "Error querying contacts", e);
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
                if (seq != searchSeq.get() || isFinishing() || isDestroyed()) {
                    return;
                }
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
        if (homeNewsAdapter != null && homeNewsAdapter.getItemCount() == 0 && !isNewsLoading) {
            newsCurrentPage = 1;
            hasMoreNewsPages = true;
            loadHomeNewsPage(1, false);
        }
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
        try (InputStream is = getContentResolver().openInputStream(Uri.parse(photoUri))) {
            return is != null ? Drawable.createFromStream(is, "contactPhoto") : null;
        } catch (IOException e) {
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
                int nameCol = cursor.getColumnIndex(FileIndexer.COLUMN_NAME);
                int pathCol = cursor.getColumnIndex(FileIndexer.COLUMN_PATH);
                if (nameCol >= 0 && pathCol >= 0) {
                    while (cursor.moveToNext()) {
                        String name = cursor.getString(nameCol);
                        String path = cursor.getString(pathCol);
                        Drawable fileIcon = AppCompatResources.getDrawable(this, R.drawable.ic_file);
                        fileSuggestions.add(new Suggestion(name, fileIcon, path, null, SuggestionType.FILE));
                    }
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
        if (debounceHandler != null) {
            debounceHandler.removeCallbacksAndMessages(null);
        }
        if (speechRecognizer != null) {
            speechRecognizer.destroy();
        }
        if (homeNewsFetcher != null) {
            homeNewsFetcher.shutdown();
        }
    }

    private void launchLensActivity() {
        Intent lensIntent = new Intent(MainActivity.this, LensActivity.class);
        lensIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(lensIntent);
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
                syncFilterChips();
            } else {
                Toast.makeText(this, "Message permission is required to use this feature.", Toast.LENGTH_SHORT).show();
            }
        }
        if (requestCode == READ_CONTACTS_PERMISSION_REQUEST_CODE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                includeContacts = true;
                saveFilterPreferences();
                syncFilterChips();
            } else {
                Toast.makeText(this, "Contacts permission is required to use this feature.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void startWebSearch(String query) {
        if (query == null || query.trim().isEmpty()) {
            return;
        }
        String encodedQuery = Uri.encode(query.trim());

        if (openInBrowser) {
            String url = "https://duckduckgo.com/?hps=1&q=" + encodedQuery;
            if ("google".equals(savedWebEngine)) {
                url = "https://www.google.com/search?q=" + encodedQuery;
            }
            openSearchUrl(url);
        }
        if (openInSelfActivity) {
            Intent searchIntent = new Intent(this, SearchResultsActivity.class);
            searchIntent.putExtra("QUERY", query.trim());
            searchIntent.putExtra("API_KEY", savedApiKey);
            searchIntent.putExtra("ENGINE_ID", savedEngineId);
            startActivity(searchIntent);
        }
        if (createCustomUrlForSearch) {
            if (savedCustomUrl == null || savedCustomUrl.trim().isEmpty()) {
                Toast.makeText(this, "Custom search URL is not configured.", Toast.LENGTH_SHORT).show();
                return;
            }
            String url = savedCustomUrl.replace("%query", encodedQuery);
            openSearchUrl(url);
        }
    }

    private void openSearchUrl(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No browser found to open search.", Toast.LENGTH_SHORT).show();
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