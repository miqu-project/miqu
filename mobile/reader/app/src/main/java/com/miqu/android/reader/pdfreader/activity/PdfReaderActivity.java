package com.miqu.android.reader.pdfreader.activity;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;
import com.miqu.android.reader.R;
import com.miqu.android.reader.home.dataclass.HistoryItem;
import com.miqu.android.reader.home.utils.HistoryManager;
import com.miqu.android.reader.home.utils.PdfIndexRepository;
import com.miqu.android.reader.pdf.MiquPdfDocument;
import com.miqu.android.reader.pdfreader.dataclass.Matches;
import com.miqu.android.reader.pdfreader.services.Say;
import com.miqu.android.reader.pdfreader.utils.DateUtils;
import com.miqu.android.reader.pdfreader.utils.FileUtils;
import com.miqu.android.reader.pdfreader.viewercomponent.MiquPdfView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class PdfReaderActivity extends AppCompatActivity {
    private static final String TAG = "PdfReaderActivity";
    private static final String MY_FILE_PROVIDER_AUTHORITY = "com.miqu.android.reader.fileprovider";
    private static final long SEARCH_DEBOUNCE_MS = 350L;

    private MaterialToolbar toolbar;
    private MiquPdfView pdfView;
    private LinearProgressIndicator progressIndicator;
    private DrawerLayout drawerLayout;
    private NavigationView navigationView;
    private MaterialTextView emptyToc;

    private ExecutorService executorService;
    private Handler mainHandler;
    private SharedPreferences prefs;

    private Uri pdfUri;
    private String password;
    private boolean isSinglePage = false;
    private boolean isNightMode = false;

    private volatile MiquPdfDocument miquDocument;
    private MiquPdfDocument.Metadata metadata;
    private MiquPdfDocument.Bookmark[] bookmarks = new MiquPdfDocument.Bookmark[0];
    private String fileName = "";
    private String fileSize = "";
    private int pageCount = 0;

    // Search UI & state
    private View searchBar;
    private ImageButton btnSearchBack;
    private ImageButton btnSearchClear;
    private ImageButton btnSearchPrev;
    private ImageButton btnSearchNext;
    private EditText etSearchQuery;
    private TextView tvSearchCount;
    private boolean isSearchMode = false;
    private String currentSearchQuery = null;
    private final AtomicInteger searchGeneration = new AtomicInteger(0);
    private volatile List<Matches> allMatches = Collections.emptyList();
    private int currentMatchIndex = -1;
    private Runnable pendingSearchRunnable;

    private boolean isSpeaking = false;
    private MenuItem speakMenuItem;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        isNightMode = prefs.getBoolean("page_theme_mode", false);
        isSinglePage = prefs.getInt("page_render_mode", 0) == 1;

        setUpUi();
        setupExecutor();
        obtainUri(getIntent());

        pdfView.setNightMode(isNightMode);
        pdfView.setSinglePageMode(isSinglePage);

        if (pdfUri != null) {
            openDocument();
        } else {
            showToast("No PDF provided");
        }
    }

    private void setUpUi() {
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_pdf_reader);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayShowHomeEnabled(true);
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        progressIndicator = findViewById(R.id.progress_indicator);
        pdfView = findViewById(R.id.pdfView);
        drawerLayout = findViewById(R.id.drawerLayout);
        navigationView = findViewById(R.id.navigationView);
        emptyToc = findViewById(R.id.emptyTocMessage);

        pdfView.setOnLinkClickListener(this::handleLinkClick);
        pdfView.setOnTapListener(this::toggleFullscreenChrome);
        pdfView.setOnScrollHandleClickListener(this::showJumpToPageDialog);
        pdfView.setOnTextSelectedListener(this::onWordSelected);

        setupSearchBar();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (drawerLayout.isDrawerOpen(GravityCompat.END)) {
                    drawerLayout.closeDrawer(GravityCompat.END);
                    return;
                }
                if (isSearchMode) {
                    closeSearchBar();
                    return;
                }
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
            }
        });
    }

    private void setupSearchBar() {
        searchBar = findViewById(R.id.search_bar);
        btnSearchBack = findViewById(R.id.btn_search_back);
        btnSearchClear = findViewById(R.id.btn_search_clear);
        btnSearchPrev = findViewById(R.id.btn_search_prev);
        btnSearchNext = findViewById(R.id.btn_search_next);
        etSearchQuery = findViewById(R.id.et_search_query);
        tvSearchCount = findViewById(R.id.tv_search_count);

        btnSearchBack.setOnClickListener(v -> closeSearchBar());
        btnSearchClear.setOnClickListener(v -> {
            etSearchQuery.setText("");
            etSearchQuery.requestFocus();
            showKeyboard(etSearchQuery);
        });
        btnSearchPrev.setOnClickListener(v -> navigateToPreviousMatch());
        btnSearchNext.setOnClickListener(v -> navigateToNextMatch());

        etSearchQuery.setOnEditorActionListener((v, actionId, event) -> {
            boolean isSearchAction = actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN);
            if (isSearchAction) {
                cancelPendingSearch();
                hideKeyboard(etSearchQuery);
                String query = etSearchQuery.getText() != null ? etSearchQuery.getText().toString() : "";
                searchQuery(query, true);
                return true;
            }
            return false;
        });

        etSearchQuery.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String raw = s != null ? s.toString() : "";
                btnSearchClear.setVisibility(raw.isEmpty() ? View.GONE : View.VISIBLE);
                cancelPendingSearch();

                String trimmed = raw.trim();
                if (trimmed.isEmpty()) {
                    clearSearchResults();
                    return;
                }
                if (trimmed.length() >= 2) {
                    pendingSearchRunnable = () -> searchQuery(trimmed, false);
                    mainHandler.postDelayed(pendingSearchRunnable, SEARCH_DEBOUNCE_MS);
                }
            }
        });

        updateSearchNavigationState();
    }

    private void setupExecutor() {
        executorService = Executors.newSingleThreadExecutor();
        mainHandler = new Handler(Looper.getMainLooper());
    }

    private void showLoading(boolean loading) {
        progressIndicator.setVisibility(loading ? View.VISIBLE : View.GONE);
    }

    private void obtainUri(Intent intent) {
        if (intent.hasExtra("file_uri")) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pdfUri = intent.getParcelableExtra("file_uri", Uri.class);
            } else {
                pdfUri = intent.getParcelableExtra("file_uri");
            }
        } else if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            pdfUri = intent.getData();
        }
    }

    private void openDocument() {
        showLoading(true);
        final Uri uri = this.pdfUri;
        final String pw = this.password;

        executorService.execute(() -> {
            MiquPdfDocument opened = null;
            try {
                // Zero-copy open straight from ContentResolver file descriptor.
                try (ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r")) {
                    if (pfd != null) {
                        opened = MiquPdfDocument.openFd(pfd.getFd(), pw);
                    }
                } catch (MiquPdfDocument.PdfException pdfEx) {
                    throw pdfEx;
                } catch (Exception ignored) {
                    // Fall through to cached copy if provider cannot return a seekable FD.
                }

                if (opened == null) {
                    File cached = copyUriToTempFile(uri);
                    if (cached == null) {
                        throw new MiquPdfDocument.PdfException(
                                MiquPdfDocument.ERROR_IO, "Unable to read PDF stream");
                    }
                    opened = MiquPdfDocument.openPath(cached.getAbsolutePath(), pw);
                }

                final MiquPdfDocument finalDoc = opened;
                final float[] sizes = finalDoc.getPageSizes();
                final MiquPdfDocument.Metadata meta = finalDoc.getMetadata();
                final MiquPdfDocument.Bookmark[] bms = finalDoc.getBookmarks();
                final int count = finalDoc.getPageCount();

                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        finalDoc.close();
                        return;
                    }
                    MiquPdfDocument previous = miquDocument;
                    miquDocument = finalDoc;
                    metadata = meta;
                    bookmarks = bms;
                    pageCount = count;

                    pdfView.setDocument(finalDoc, sizes);
                    if (previous != null) {
                        executorService.execute(previous::close);
                    }
                    queryDisplayNameAndSize(uri);
                    if (getSupportActionBar() != null) {
                        if (fileName != null && !fileName.isEmpty()) {
                            getSupportActionBar().setTitle(fileName);
                        }
                        if (!meta.author.isEmpty()) {
                            getSupportActionBar().setSubtitle("Author: " + meta.author);
                        }
                    }
                    showLoading(false);
                    persistHistoryForUri(uri);
                });
            } catch (MiquPdfDocument.PdfException e) {
                if (opened != null) opened.close();
                mainHandler.post(() -> {
                    showLoading(false);
                    if (e.errorCode == MiquPdfDocument.ERROR_INVALID_PASSWORD) {
                        promptForPassword();
                    } else {
                        showToast("An error occurred: " + e.getMessage());
                    }
                });
            } catch (Exception e) {
                if (opened != null) opened.close();
                mainHandler.post(() -> {
                    showLoading(false);
                    showToast("An error occurred: " + e.getMessage());
                });
            }
        });
    }

    private File copyUriToTempFile(Uri uri) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            File outFile = File.createTempFile("miqupdf_", ".pdf", getCacheDir());
            try (OutputStream out = new FileOutputStream(outFile)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                }
            }
            return outFile;
        } catch (Exception e) {
            Log.e(TAG, "Failed to copy URI to temp file", e);
            return null;
        }
    }

    private void queryDisplayNameAndSize(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx != -1) {
                    String n = cursor.getString(nameIdx);
                    if (n != null) fileName = n;
                }
                if (sizeIdx != -1) {
                    fileSize = FileUtils.getFileSizeString(cursor.getLong(sizeIdx));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to query PDF metadata cursor", e);
        }
    }

    private void persistHistoryForUri(Uri uri) {
        String uriAuthority = uri.getAuthority();
        if (!MY_FILE_PROVIDER_AUTHORITY.equals(uriAuthority)) {
            PdfIndexRepository repository = new PdfIndexRepository(this);
            String localPath = repository.getSavedFilePathByName(fileName);
            if (localPath != null) {
                File existingFile = new File(localPath);
                if (existingFile.exists()) {
                    Uri savedFileUri = FileProvider.getUriForFile(this, MY_FILE_PROVIDER_AUTHORITY, existingFile);
                    HistoryManager.saveFileToHistory(this, new HistoryItem(fileName, savedFileUri.toString()));
                    return;
                }
            }

            int takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
            try {
                getContentResolver().takePersistableUriPermission(uri, takeFlags);
                HistoryManager.saveFileToHistory(this, new HistoryItem(fileName, uri.toString()));
            } catch (SecurityException e) {
                Log.e(TAG, "Persistable permission denied, saving copy to internal storage", e);
                executorService.execute(() -> saveCopyToExternalCaches(uri, fileName));
            }
        } else {
            HistoryManager.saveFileToHistory(this, new HistoryItem(fileName, uri.toString()));
        }
    }

    private void saveCopyToExternalCaches(Uri uri, String targetName) {
        try (InputStream inputStream = getContentResolver().openInputStream(uri)) {
            if (inputStream == null) return;
            File cacheDir = new File(getExternalFilesDir(null), "caches");
            if (!cacheDir.exists()) cacheDir.mkdirs();
            File outFile = new File(cacheDir, targetName.isEmpty() ? "document.pdf" : targetName);
            try (OutputStream outputStream = new FileOutputStream(outFile)) {
                byte[] buffer = new byte[4096];
                int bytesRead;
                while ((bytesRead = inputStream.read(buffer)) != -1) {
                    outputStream.write(buffer, 0, bytesRead);
                }
            }
            Uri savedFileUri = FileProvider.getUriForFile(this, MY_FILE_PROVIDER_AUTHORITY, outFile);
            HistoryManager.saveFileToHistory(this, new HistoryItem(targetName, savedFileUri.toString()));
        } catch (Exception saveException) {
            Log.e(TAG, "Failed to save file to caches", saveException);
            mainHandler.post(() -> showToast("Failed to save PDF to external storage"));
        }
    }

    private void toggleFullscreenChrome() {
        if (isSearchMode) return;
        Window window = getWindow();
        if (toolbar.getVisibility() == View.VISIBLE) {
            toolbar.animate()
                    .alpha(0f)
                    .setDuration(260)
                    .withEndAction(() -> toolbar.setVisibility(View.GONE))
                    .start();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.getAttributes().layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
        } else {
            toolbar.setVisibility(View.VISIBLE);
            toolbar.setAlpha(0f);
            toolbar.animate().alpha(1f).setDuration(260).start();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.getAttributes().layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
            }
            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            window.addFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
        }
    }

    private void handleLinkClick(MiquPdfDocument.Link link) {
        if (link.destPage >= 0) {
            pdfView.jumpTo(link.destPage);
            return;
        }
        String rawLink = link.uri;
        if (rawLink == null || rawLink.isEmpty()) return;

        if (rawLink.startsWith("mailto:")) {
            Intent emailIntent = new Intent(Intent.ACTION_SENDTO, Uri.parse(rawLink));
            emailIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(emailIntent);
        } else {
            Intent browserIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(rawLink));
            browserIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(browserIntent);
        }
    }

    private void onWordSelected(MiquPdfDocument.Selection selection) {
        Snackbar.make(findViewById(R.id.root), "Selected: " + selection.text, Snackbar.LENGTH_LONG)
                .setAction("Copy", v -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("PDF Text", selection.text));
                        showToast("Copied");
                    }
                    pdfView.clearSelection();
                })
                .show();
    }

    private void promptForPassword() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_password, null);
        TextInputEditText passwordInput = dialogView.findViewById(R.id.password_input);
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        builder.setView(dialogView)
                .setTitle("Password Required")
                .setPositiveButton("OK", (dialog, which) -> {
                    password = Objects.requireNonNull(passwordInput.getText()).toString();
                    openDocument();
                })
                .setNegativeButton("Cancel", (dialog, which) -> finish())
                .setOnCancelListener(dialog -> finish())
                .show();
    }

    private void showJumpToPageDialog() {
        if (pageCount <= 0) return;
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_jump_to_page, null);
        TextInputEditText pageNumberInput = dialogView.findViewById(R.id.pageNumberInput);
        MaterialButton jumpButton = dialogView.findViewById(R.id.jumpButton);

        AlertDialog dialog = builder.setView(dialogView).create();
        jumpButton.setOnClickListener(v -> {
            String pageStr = Objects.requireNonNull(pageNumberInput.getText()).toString().trim();
            if (!pageStr.isEmpty()) {
                try {
                    int page = Integer.parseInt(pageStr) - 1;
                    if (page >= 0 && page < pageCount) {
                        pdfView.jumpTo(page);
                        dialog.dismiss();
                    } else {
                        showToast("Invalid page number");
                    }
                } catch (NumberFormatException e) {
                    showToast("Please enter a valid number");
                }
            }
        });
        dialog.show();
    }

    private void showFileInfo() {
        if (pdfUri == null || metadata == null) {
            showToast("File not loaded");
            return;
        }
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_file_info, null);
        LinearLayout container = dialogView.findViewById(R.id.infoContainer);

        addInfoRow(container, "File Name", fileName);
        addInfoRow(container, "File Size", fileSize);
        addInfoRow(container, "Title", metadata.title);
        addInfoRow(container, "Author", metadata.author);
        addInfoRow(container, "Subject", metadata.subject);
        addInfoRow(container, "Creator", metadata.creator);
        addInfoRow(container, "Creation Date", DateUtils.formatPdfDate(metadata.creationDate));
        addInfoRow(container, "Keywords", metadata.keywords);
        addInfoRow(container, "Last Modified", DateUtils.formatPdfDate(metadata.modDate));
        addInfoRow(container, "Pages", String.valueOf(pageCount));

        if (container.getChildCount() > 0) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("File Info")
                    .setView(dialogView)
                    .setPositiveButton("OK", null)
                    .show();
        } else {
            showToast("No file information available");
        }
    }

    private void addInfoRow(LinearLayout container, String label, String value) {
        if (value == null || value.trim().isEmpty()) return;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setPadding(0, 8, 0, 8);

        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTypeface(Typeface.DEFAULT_BOLD);
        labelView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));

        row.addView(labelView);
        row.addView(valueView);
        container.addView(row);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.pdf_reader_menu, menu);
        speakMenuItem = menu.findItem(R.id.action_speak);
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem pageItem = menu.findItem(R.id.switch_single_page);
        if (pageItem != null) {
            pageItem.setTitle(isSinglePage ? "Continuous Page" : "Page by Page");
            pageItem.setIcon(isSinglePage ? R.drawable.ic_continuous_page_view : R.drawable.ic_single_page_view);
        }
        MenuItem nightItem = menu.findItem(R.id.switch_night_mode);
        if (nightItem != null) {
            nightItem.setIcon(isNightMode ? R.drawable.ic_sun : R.drawable.ic_moon);
            nightItem.setTitle(isNightMode ? "Light Mode" : "Night Mode");
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.switch_single_page) {
            togglePageMode();
            return true;
        } else if (id == R.id.action_file_info) {
            showFileInfo();
            return true;
        } else if (id == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        } else if (id == R.id.switch_night_mode) {
            toggleNightMode(item);
            return true;
        } else if (id == R.id.action_share) {
            shareFile();
            return true;
        } else if (id == R.id.action_search) {
            openSearchBar();
            return true;
        } else if (id == R.id.action_speak) {
            if (!isSpeaking) speakTextOnPage();
            else stopSpeaking();
            return true;
        } else if (id == R.id.action_contents) {
            showTableOfContents();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void togglePageMode() {
        isSinglePage = !isSinglePage;
        prefs.edit().putInt("page_render_mode", isSinglePage ? 1 : 0).apply();
        pdfView.setSinglePageMode(isSinglePage);
        invalidateOptionsMenu();
    }

    private void toggleNightMode(MenuItem item) {
        isNightMode = !isNightMode;
        prefs.edit().putBoolean("page_theme_mode", isNightMode).apply();
        item.setIcon(isNightMode ? R.drawable.ic_sun : R.drawable.ic_moon);
        item.setTitle(isNightMode ? "Light Mode" : "Night Mode");
        pdfView.setNightMode(isNightMode);
    }

    private void shareFile() {
        if (pdfUri == null) return;
        Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType("application/pdf");
        shareIntent.putExtra(Intent.EXTRA_STREAM, pdfUri);
        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(shareIntent, "Share PDF"));
    }

    private void openSearchBar() {
        isSearchMode = true;
        toolbar.setVisibility(View.GONE);
        searchBar.setVisibility(View.VISIBLE);
        etSearchQuery.requestFocus();
        if (etSearchQuery.getText() != null && etSearchQuery.getText().length() > 0) {
            etSearchQuery.selectAll();
        }
        showKeyboard(etSearchQuery);
    }

    private void closeSearchBar() {
        isSearchMode = false;
        cancelPendingSearch();
        hideKeyboard(etSearchQuery);
        searchBar.setVisibility(View.GONE);
        toolbar.setVisibility(View.VISIBLE);
        toolbar.setAlpha(1f);
        etSearchQuery.setText("");
        clearSearchResults();
        showLoading(false);
    }

    private void cancelPendingSearch() {
        if (pendingSearchRunnable != null) {
            mainHandler.removeCallbacks(pendingSearchRunnable);
            pendingSearchRunnable = null;
        }
    }

    private void clearSearchResults() {
        searchGeneration.incrementAndGet();
        currentSearchQuery = null;
        allMatches = Collections.emptyList();
        currentMatchIndex = -1;
        tvSearchCount.setVisibility(View.GONE);
        tvSearchCount.setText("");
        pdfView.clearSearchMatches();
        updateSearchNavigationState();
    }

    private void updateSearchNavigationState() {
        boolean hasMatches = !allMatches.isEmpty();
        btnSearchPrev.setEnabled(hasMatches);
        btnSearchNext.setEnabled(hasMatches);
        btnSearchPrev.setAlpha(hasMatches ? 1f : 0.35f);
        btnSearchNext.setAlpha(hasMatches ? 1f : 0.35f);
    }

    private void searchQuery(String query, boolean advanceIfSame) {
        if (query == null) return;
        String newQuery = query.trim();
        if (newQuery.isEmpty()) {
            clearSearchResults();
            return;
        }
        if (newQuery.equalsIgnoreCase(currentSearchQuery) && !allMatches.isEmpty()) {
            if (advanceIfSame) navigateToNextMatch();
            else jumpToMatch(currentMatchIndex == -1 ? 0 : currentMatchIndex);
            return;
        }

        final MiquPdfDocument doc = miquDocument;
        if (doc == null) {
            showToast("Document is not ready for search");
            return;
        }

        final int myGen = searchGeneration.incrementAndGet();
        currentSearchQuery = newQuery;
        allMatches = Collections.emptyList();
        currentMatchIndex = -1;
        pdfView.clearSearchMatches();
        updateSearchNavigationState();
        tvSearchCount.setText("...");
        tvSearchCount.setVisibility(View.VISIBLE);
        showLoading(true);

        executorService.execute(() -> {
            List<Matches> found = new ArrayList<>();
            int total = pageCount > 0 ? pageCount : doc.getPageCount();
            for (int page = 0; page < total; page++) {
                if (searchGeneration.get() != myGen || doc.isClosed()) return;
                Matches[] pageMatches = doc.searchPage(page, newQuery);
                if (pageMatches != null && pageMatches.length > 0) {
                    found.addAll(Arrays.asList(pageMatches));
                }
            }
            if (searchGeneration.get() != myGen) return;

            final List<Matches> immutableResults = Collections.unmodifiableList(found);
            mainHandler.post(() -> {
                if (searchGeneration.get() != myGen) return;
                showLoading(false);
                allMatches = immutableResults;
                updateSearchNavigationState();
                if (!allMatches.isEmpty()) {
                    pdfView.setSearchMatches(allMatches, 0);
                    jumpToMatch(0);
                } else {
                    currentMatchIndex = -1;
                    tvSearchCount.setText("0 / 0");
                    tvSearchCount.setVisibility(View.VISIBLE);
                    pdfView.clearSearchMatches();
                }
            });
        });
    }

    private void navigateToNextMatch() {
        if (allMatches.isEmpty()) return;
        int next = currentMatchIndex + 1;
        if (next >= allMatches.size()) next = 0;
        jumpToMatch(next);
    }

    private void navigateToPreviousMatch() {
        if (allMatches.isEmpty()) return;
        int prev = currentMatchIndex - 1;
        if (prev < 0) prev = allMatches.size() - 1;
        jumpToMatch(prev);
    }

    private void jumpToMatch(int matchIndex) {
        if (matchIndex < 0 || matchIndex >= allMatches.size()) return;
        currentMatchIndex = matchIndex;
        Matches match = allMatches.get(matchIndex);
        tvSearchCount.setText((matchIndex + 1) + " / " + allMatches.size());
        tvSearchCount.setVisibility(View.VISIBLE);
        pdfView.setActiveMatchIndex(matchIndex);
        pdfView.scrollToMatch(match);
    }

    private void speakTextOnPage() {
        final MiquPdfDocument doc = miquDocument;
        if (doc == null) {
            showToast("Document is not ready");
            return;
        }
        final int page = pdfView.getCurrentPage();
        executorService.execute(() -> {
            String text = doc.extractPageText(page);
            mainHandler.post(() -> {
                if (text == null || text.trim().isEmpty()) {
                    showToast("No text found on this page");
                    return;
                }
                Intent sayIntent = new Intent(getApplicationContext(), Say.class);
                sayIntent.putExtra("SayService", text);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(sayIntent);
                } else {
                    startService(sayIntent);
                }
                isSpeaking = true;
                if (speakMenuItem != null) {
                    speakMenuItem.setIcon(R.drawable.ic_stop);
                    speakMenuItem.setTitle("Stop Speak");
                }
            });
        });
    }

    private void stopSpeaking() {
        stopService(new Intent(getApplicationContext(), Say.class));
        isSpeaking = false;
        if (speakMenuItem != null) {
            speakMenuItem.setIcon(R.drawable.ic_speak);
            speakMenuItem.setTitle("Speak Aloud");
        }
    }

    private void showTableOfContents() {
        Menu menu = navigationView.getMenu();
        menu.clear();
        if (bookmarks == null || bookmarks.length == 0) {
            emptyToc.setVisibility(View.VISIBLE);
        } else {
            emptyToc.setVisibility(View.GONE);
            addBookmarksToMenu(menu, bookmarks, 0);
        }
        drawerLayout.openDrawer(navigationView);
    }

    private void addBookmarksToMenu(Menu menu, MiquPdfDocument.Bookmark[] items, int groupId) {
        for (MiquPdfDocument.Bookmark bookmark : items) {
            MenuItem item = menu.add(groupId, Menu.NONE, Menu.NONE, bookmark.title);
            final int targetPage = bookmark.pageIndex;
            item.setOnMenuItemClickListener(menuItem -> {
                if (targetPage >= 0) {
                    pdfView.jumpTo(targetPage);
                }
                drawerLayout.closeDrawer(navigationView);
                return true;
            });
            if (bookmark.hasChildren()) {
                addBookmarksToMenu(menu, bookmark.children, groupId + 1);
            }
        }
    }

    private void showKeyboard(View view) {
        view.post(() -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        searchGeneration.incrementAndGet();
        cancelPendingSearch();
        if (pdfView != null) {
            pdfView.shutdown();
        }
        if (executorService != null) {
            executorService.shutdownNow();
            try {
                executorService.awaitTermination(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        MiquPdfDocument doc = miquDocument;
        miquDocument = null;
        if (doc != null) {
            doc.close();
        }
    }
}
