package com.miqu.android.reader.pdfreader.activity;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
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
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import com.miqu.android.reader.R;
import com.miqu.android.reader.home.utils.HistoryManager;
import com.miqu.android.reader.home.dataclass.HistoryItem;
import com.miqu.android.reader.home.utils.PdfIndexRepository;
import com.miqu.android.reader.pdfreader.dataclass.Matches;
import com.miqu.android.reader.pdfreader.services.Say;
import com.miqu.android.reader.pdfreader.utils.DateUtils;
import com.miqu.android.reader.pdfreader.utils.FileUtils;
import com.miqu.android.reader.pdfreader.utils.PositionAwarePDFTextStripper;
import com.miqu.android.reader.pdfreader.viewercomponent.CustomScrollHandle;
import com.github.barteksc.pdfviewer.PDFView;
import com.github.barteksc.pdfviewer.link.LinkHandler;
import com.github.barteksc.pdfviewer.listener.OnDrawListener;
import com.github.barteksc.pdfviewer.listener.OnErrorListener;
import com.github.barteksc.pdfviewer.listener.OnLoadCompleteListener;
import com.github.barteksc.pdfviewer.listener.OnLongPressListener;
import com.github.barteksc.pdfviewer.model.LinkTapEvent;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.navigation.NavigationView;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textview.MaterialTextView;
import com.shockwave.pdfium.PdfDocument;
import com.shockwave.pdfium.PdfPasswordException;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;


import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class PdfReaderActivity extends AppCompatActivity {
    private MaterialToolbar toolbar;
    private PDFView pdfView;
    private LinearProgressIndicator progressIndicator;
    private ExecutorService executorService;
    private Handler mainHandler;
    private Uri pdfUri;
    private String password;
    private boolean isSinglePage = false;
    private boolean isNightMode = false;
    private String fileName,fileSize,title, subject,lastModified, keywords,  creator,creationDate,authorName;
    private int pageCount;


    private static final String MY_FILE_PROVIDER_AUTHORITY = "com.miqu.android.reader.fileprovider";
    private static final long SEARCH_DEBOUNCE_MS = 350L;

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

    private final Paint highlightPaint = new Paint();
    private final Paint currentHighlightPaint = new Paint();
    private final Paint currentHighlightBorderPaint = new Paint();

    private boolean isSpeaking = false;
    private MenuItem speakMenuItem;
    private PDDocument document;
    private PDFTextStripper stripper;
    private DrawerLayout drawerLayout;
    private NavigationView navigationView;

    private MaterialTextView emptyToc;


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setUpUi();

        setupExecutor();
        obtainUri(getIntent());
        SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        isNightMode = prefs.getBoolean("page_theme_mode", false);



        executorService.execute(() -> {
            try {
                runOnUiThread(() -> {
                    runOnUiThread(() -> showLoading(true));
                    if (pdfUri != null) {
                        loadIntoViewer();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    runOnUiThread(() -> showLoading(false));
                    showToast("Loading error: " + e.getMessage());
                });
            }
        });

        int renderMode = prefs.getInt("page_render_mode", 0);
        isSinglePage = renderMode == 1;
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

        initHighlightPaints();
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

    private void initHighlightPaints() {
        highlightPaint.setColor(Color.argb(95, 255, 235, 59));
        highlightPaint.setStyle(Paint.Style.FILL);
        highlightPaint.setAntiAlias(true);

        currentHighlightPaint.setColor(Color.argb(140, 255, 152, 0));
        currentHighlightPaint.setStyle(Paint.Style.FILL);
        currentHighlightPaint.setAntiAlias(true);

        currentHighlightBorderPaint.setColor(Color.rgb(230, 81, 0));
        currentHighlightBorderPaint.setStyle(Paint.Style.STROKE);
        currentHighlightBorderPaint.setStrokeWidth(2.5f);
        currentHighlightBorderPaint.setAntiAlias(true);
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
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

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
    private void showLoading(boolean loading){
        if(loading){
            progressIndicator.setVisibility(View.VISIBLE);
        } else {
            progressIndicator.setVisibility(View.GONE);
        }
    }
    private void obtainUri(Intent intent) {
        if (intent.hasExtra("file_uri")) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pdfUri = intent.getParcelableExtra("file_uri", Uri.class);
            } else {
                pdfUri = intent.getParcelableExtra("file_uri");
            }
        } else if (Intent.ACTION_VIEW.equals(intent.getAction())){
            pdfUri = intent.getData();

        }
    }





    private void loadIntoViewer() {
        pdfView.fromUri(pdfUri)
                .defaultPage(0)
                .password(password)
                .spacing(10)
                .nightMode(isNightMode)
                .linkHandler(new LinkHandler() {
                    @Override
                    public void handleLinkEvent(LinkTapEvent event) {
                        handleLinkClick(event);
                    }
                })

                .onError(new OnErrorListener() {
                    @Override
                    public void onError(Throwable t) {
                        if (t instanceof PdfPasswordException) {
                            promptForPassword();
                        } else {
                            Toast.makeText(PdfReaderActivity.this, "An error occurred: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    }
                })

                .onTap(e -> {
                    if (isSearchMode) {
                        return false;
                    }
                    Window window = getWindow();
                    runOnUiThread(() -> {
                        if (toolbar.getVisibility() == View.VISIBLE) {
                            toolbar.animate()
                                    .alpha(0f)
                                    .setDuration(300)
                                    .withEndAction(() -> toolbar.setVisibility(View.GONE))
                                    .start();


                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    window.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                                }
                            }

                            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                            window.clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
                        } else {
                            toolbar.setVisibility(View.VISIBLE);
                            toolbar.setAlpha(0f);
                            toolbar.animate()
                                    .alpha(1f)
                                    .setDuration(300)
                                    .start();

                            // Show status bar
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                window.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
                            }
                            window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                            window.addFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
                        }
                    });
                    return true;
                })


                .swipeHorizontal(isSinglePage)
                .pageFling(isSinglePage)
                .pageSnap(isSinglePage)
                .autoSpacing(isSinglePage)
                .scrollHandle(new CustomScrollHandle(this, new CustomScrollHandle.OnScrollHandleClickListener() {
                    @Override
                    public void onScrollHandleClick() {
                        showJumpToPageDialog();
                    }
                }))
                .onLoad(new OnLoadCompleteListener() {
                    @Override
                    public void loadComplete(int nbPages) {
                        runOnUiThread(() -> showLoading(false));
                        setupPdfBox();
                        setupFileInfo();
                        String uriAuthority = pdfUri.getAuthority();
                        if (!MY_FILE_PROVIDER_AUTHORITY.equals(uriAuthority)) {
                            Log.d("PdfReaderActivity", "Opening file sent from another app: " + pdfUri.toString());

                            PdfIndexRepository repository = new PdfIndexRepository(PdfReaderActivity.this);
                            String localPath = repository.getSavedFilePathByName(fileName);

                            if (localPath != null) {
                                File existingFile = new File(localPath);
                                if (existingFile.exists()) {
                                    Uri savedFileUri = FileProvider.getUriForFile(
                                            PdfReaderActivity.this,
                                            MY_FILE_PROVIDER_AUTHORITY,
                                            existingFile
                                    );

                                    HistoryManager.saveFileToHistory(
                                            PdfReaderActivity.this,
                                            new HistoryItem(fileName, savedFileUri.toString())
                                    );

                                    Log.d("PdfReaderActivity", "Used existing file from DB and saved to history: " + savedFileUri);
                                    return;
                                }
                            }

                            // File not in DB, try to take persistable URI permission
                            int takeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                            try {
                                Log.d("PdfReaderActivity", "Trying to take persistable URI permission...");
                                getContentResolver().takePersistableUriPermission(pdfUri, takeFlags);

                                HistoryManager.saveFileToHistory(PdfReaderActivity.this, new HistoryItem(fileName, pdfUri.toString()));
                                Log.d("PdfReaderActivity", "Persistable permission granted and file saved to history: " + pdfUri.toString());
                            } catch (SecurityException e) {
                                Log.e("PdfReaderActivity", "Persistable permission denied, saving to internal storage: " + e.getMessage());

                                // Attempt to save the file to internal storage
                                try (InputStream inputStream = getContentResolver().openInputStream(pdfUri)) {
                                    if (inputStream != null) {
                                        File cacheDir = new File(getExternalFilesDir(null), "caches");
                                        if (!cacheDir.exists()) cacheDir.mkdirs();

                                        File outFile = new File(cacheDir, fileName);

                                        try (OutputStream outputStream = new FileOutputStream(outFile)) {
                                            byte[] buffer = new byte[4096];
                                            int bytesRead;
                                            while ((bytesRead = inputStream.read(buffer)) != -1) {
                                                outputStream.write(buffer, 0, bytesRead);
                                            }

                                            Uri savedFileUri = FileProvider.getUriForFile(
                                                    PdfReaderActivity.this,
                                                    MY_FILE_PROVIDER_AUTHORITY,
                                                    outFile
                                            );

                                            HistoryManager.saveFileToHistory(
                                                    PdfReaderActivity.this,
                                                    new HistoryItem(fileName, savedFileUri.toString())
                                            );

                                            Log.d("PdfReaderActivity", "File saved to caches and added to history: " + savedFileUri);
                                        }
                                    }
                                } catch (Exception saveException) {
                                    Log.e("PdfReaderActivity", "Failed to save file to caches: " + saveException.getMessage());
                                    runOnUiThread(() ->
                                            Toast.makeText(PdfReaderActivity.this, "Failed to save PDF to external storage", Toast.LENGTH_LONG).show()
                                    );
                                }
                            }
                        } else {
                            HistoryManager.saveFileToHistory(PdfReaderActivity.this, new HistoryItem(fileName, pdfUri.toString()));
                            Log.d("PdfReaderActivity", "Saved to history: " + pdfUri.toString());
                        }

                    }
                })
                .enableAnnotationRendering(true)
                .onLongPress(new OnLongPressListener() {
                    @Override
                    public void onLongPress(MotionEvent e) {
//                      select text if any under the click.

                    }
                })
                // Then update your onDraw method:
                .onDraw(new OnDrawListener() {
                    @Override
                    public void onLayerDrawn(Canvas canvas, float pageWidth, float pageHeight, int displayedPage) {
                        List<Matches> matchesSnapshot = allMatches;
                        int activeIndex = currentMatchIndex;
                        if (matchesSnapshot.isEmpty() || currentSearchQuery == null) return;

                        for (int i = 0; i < matchesSnapshot.size(); i++) {
                            Matches match = matchesSnapshot.get(i);
                            if (match.page != displayedPage) continue;

                            float originalPageWidth = match.originalPageWidth > 0 ? match.originalPageWidth : 612f;
                            float originalPageHeight = match.originalPageHeight > 0 ? match.originalPageHeight : 792f;

                            float scaleX = pageWidth / originalPageWidth;
                            float scaleY = pageHeight / originalPageHeight;

                            for (RectF rect : match.textRects) {
                                float left = rect.left * scaleX;
                                float top = rect.top * scaleY;
                                float right = rect.right * scaleX;
                                float bottom = rect.bottom * scaleY;

                                RectF screenRect = new RectF(left, top, right, bottom);
                                float radius = Math.max(2f, Math.min(screenRect.height() * 0.15f, 6f));

                                if (i == activeIndex) {
                                    canvas.drawRoundRect(screenRect, radius, radius, currentHighlightPaint);
                                    canvas.drawRoundRect(screenRect, radius, radius, currentHighlightBorderPaint);
                                } else {
                                    canvas.drawRoundRect(screenRect, radius, radius, highlightPaint);
                                }
                            }
                        }
                    }
                })


                .load();




    }


    private void handleLinkClick(LinkTapEvent event) {
        String rawLink = event.getLink().getUri();
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData clip = ClipData.newPlainText("Link Copied", rawLink);
        clipboard.setPrimaryClip(clip);

        if (rawLink.startsWith("mailto:")) {
            Intent emailIntent = new Intent(Intent.ACTION_SENDTO);
            emailIntent.setData(Uri.parse(rawLink));
            emailIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(emailIntent);

        } else {
            // Assume it's a web link (http, https, or plain domain)
            if (!rawLink.startsWith("http://") && !rawLink.startsWith("https://")) {
                rawLink = "https://" + rawLink;
            }

            Uri linkUri = Uri.parse(rawLink);
            Intent browserIntent = new Intent(Intent.ACTION_VIEW, linkUri);
            browserIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(browserIntent);

        }

    }
    private void promptForPassword() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this);
        builder.setTitle("Password");
        final AppCompatEditText passwordInput = new AppCompatEditText(this);
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT);
        builder.setView(passwordInput);
        builder.setPositiveButton("OK", (dialog, which) -> {
            password = Objects.requireNonNull(passwordInput.getText()).toString();
            loadIntoViewer();
        });

        builder.setNegativeButton("Cancel", (dialog, which) -> {
            dialog.dismiss();
            finish();
        });
        builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface dialog) {
                finish();
            }
        });

        builder.show();

    }





    private void showJumpToPageDialog() {
        LayoutInflater inflater = LayoutInflater.from(this);
        View dialogView = inflater.inflate(R.layout.dialog_jump_to_page, null);
        TextInputEditText pageNumberInput = dialogView.findViewById(R.id.pageNumberInput);
        MaterialButton jumpButton = dialogView.findViewById(R.id.jumpButton);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setView(dialogView)
                .create();

        jumpButton.setOnClickListener(v -> {
            String inputText = pageNumberInput.getText().toString();
            if (!inputText.isEmpty()) {
                try {
                    int pageNumber = Integer.parseInt(inputText);
                    if (pageNumber >= 1 && pageNumber <= pdfView.getPageCount()) {
                        pdfView.jumpTo(pageNumber - 1);
                        dialog.dismiss();
                    } else {
                        showToast("Invalid page number");
                    }
                } catch (NumberFormatException e) {
                    showToast("Invalid input");
                }
            } else {
                showToast("Please enter a page number");
            }
        });
        dialog.show();
    }
    private void showToast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void setupPdfBox() {
        PDFBoxResourceLoader.init(getApplicationContext());
        InputStream input = null;
        try {
            stripper = new PDFTextStripper();
            input = getContentResolver().openInputStream(pdfUri);
            document = PDDocument.load(input, password, MemoryUsageSetting.setupTempFileOnly());



        } catch (Exception e) {
            String errorMessage = e.getMessage();
            mainHandler.post(() -> showToast("PDFBox error: " + errorMessage));
        } finally {
            try {
                if (input != null) input.close();
            } catch (Exception ignored) {}
        }


    }
    private void setupFileInfo() {
        pageCount = pdfView.getPageCount();
        title = pdfView.getDocumentMeta().getTitle();
        subject = pdfView.getDocumentMeta().getSubject();
        lastModified = pdfView.getDocumentMeta().getModDate();
        keywords = pdfView.getDocumentMeta().getKeywords();
        creator = pdfView.getDocumentMeta().getCreator();
        creationDate = pdfView.getDocumentMeta().getCreationDate();
        authorName = pdfView.getDocumentMeta().getAuthor();

        if(!authorName.isEmpty()){
            if(getSupportActionBar()!=null) {
                getSupportActionBar().setSubtitle("Author: " + authorName);
            }
        }

        try (Cursor cursor = getContentResolver().query(pdfUri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int displayNameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (displayNameIndex != -1) {
                    fileName = cursor.getString(displayNameIndex);
                    if (fileName != null) {
                        if(getSupportActionBar()!=null){
                            getSupportActionBar().setTitle(fileName);
                        }
                    }
                }

                if (sizeIndex != -1) {
                    long unformattedFileSize = cursor.getLong(sizeIndex);
                    fileSize = FileUtils.getFileSizeString(unformattedFileSize);
                }

            }
        } catch (Exception e) {
            e.printStackTrace();
        }



    }
    private void showFileInfo() {
        if (pdfUri == null) {
            Toast.makeText(this, "File not loaded", Toast.LENGTH_SHORT).show();
            return;
        }

        LayoutInflater inflater = LayoutInflater.from(this);
        View dialogView = inflater.inflate(R.layout.dialog_file_info, null);
        LinearLayout container = dialogView.findViewById(R.id.infoContainer);



        addInfoRow(container,"File Name", fileName);
        addInfoRow(container, "File Size", fileSize);
        addInfoRow(container, "Title", title);
        addInfoRow(container, "Author", authorName);
        addInfoRow(container, "Subject", subject);
        addInfoRow(container, "Creator", creator);
        addInfoRow(container, "Creation Date", DateUtils.formatPdfDate(creationDate));
        addInfoRow(container, "Keywords", keywords);
        addInfoRow(container, "Last Modified", DateUtils.formatPdfDate(lastModified));
        addInfoRow(container, "Pages", String.valueOf(pageCount));



        if (container.getChildCount() > 0) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("File Info")
                    .setView(dialogView)
                    .setPositiveButton("OK", null)
                    .show();
        } else {
            Toast.makeText(this, "No file information available", Toast.LENGTH_SHORT).show();
        }
    }




    private void addInfoRow(LinearLayout container, String label, String value) {
        if (value == null || value.trim().isEmpty()) return;

        // Create a horizontal row
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        row.setPadding(0, 8, 0, 8);

        // Label TextView
        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTypeface(Typeface.DEFAULT_BOLD);
        labelView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        // Value TextView
        TextView valueView = new TextView(this);
        valueView.setText(value);
        valueView.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2));
        row.addView(labelView);
        row.addView(valueView);
        container.addView(row);
    }


















    /// Menu


    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.pdf_reader_menu, menu);
        speakMenuItem = menu.findItem(R.id.action_speak);
        return true;
    }
    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem item = menu.findItem(R.id.switch_single_page);
        if (item != null) {
            item.setTitle(isSinglePage ? "Continuous Page" : "Page by Page");
            item.setIcon(isSinglePage ? R.drawable.ic_continuous_page_view : R.drawable.ic_single_page_view);
        }
        return super.onPrepareOptionsMenu(menu);
    }
    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.switch_single_page) {
            togglePageMode(item);
            return true;
        } else if (id==R.id.action_file_info) {
            showFileInfo();
            return  true;
        }  else if (item.getItemId() == android.R.id.home) {
            getOnBackPressedDispatcher().onBackPressed();
            return true;
        } else if (id==R.id.switch_night_mode) {
            toggleNightMode(item);
            return  true;
        } else if (id == R.id.action_share) {
            shareFile();
            return true;
        } else if (id == R.id.action_search) {
            openSearchBar();
            return true;
        } else if (id == R.id.action_speak) {
            if (!isSpeaking) {
                speakTextOnPage();
            } else {
                stopSpeaking();
            }
            return true;
        } else if (id == R.id.action_contents) {
            showTableOfContents();
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    private void togglePageMode(MenuItem item) {
        isSinglePage = !isSinglePage;
        invalidateOptionsMenu();
        executorService.execute(() -> {
            try {
                runOnUiThread(() -> {
                    runOnUiThread(() -> showLoading(true));
                    if (pdfUri != null) {
                        loadIntoViewer();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    runOnUiThread(() -> showLoading(false));
                    showToast("Loading error: " + e.getMessage());
                });
            }
        });

    }


    private void toggleNightMode(MenuItem item) {
        isNightMode = !isNightMode;
        item.setIcon(isNightMode ? R.drawable.ic_sun : R.drawable.ic_moon);
        item.setTitle(isNightMode ? "Light Mode" : "Night Mode");
        pdfView.setNightMode(isNightMode);
        pdfView.invalidate();

    }
    private void shareFile() {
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
        updateSearchNavigationState();
        pdfView.invalidate();
    }

    private void updateSearchNavigationState() {
        boolean hasMatches = !allMatches.isEmpty();
        btnSearchPrev.setEnabled(hasMatches);
        btnSearchNext.setEnabled(hasMatches);
        btnSearchPrev.setAlpha(hasMatches ? 1f : 0.35f);
        btnSearchNext.setAlpha(hasMatches ? 1f : 0.35f);
    }

    private void showKeyboard(View view) {
        view.post(() -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    private void hideKeyboard(View view) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    void searchQuery(String query, boolean advanceIfSame) {
        if (pdfUri == null || query == null) return;

        String newQuery = query.trim().toLowerCase();
        if (newQuery.isEmpty()) {
            clearSearchResults();
            return;
        }

        if (newQuery.equals(currentSearchQuery) && !allMatches.isEmpty()) {
            if (advanceIfSame) {
                navigateToNextMatch();
            } else {
                jumpToMatch(currentMatchIndex == -1 ? 0 : currentMatchIndex);
            }
            return;
        }

        final int myGen = searchGeneration.incrementAndGet();
        currentSearchQuery = newQuery;
        allMatches = Collections.emptyList();
        currentMatchIndex = -1;
        updateSearchNavigationState();
        tvSearchCount.setText("...");
        tvSearchCount.setVisibility(View.VISIBLE);
        showLoading(true);
        pdfView.invalidate();

        executorService.execute(() -> {
            try {
                if (document == null) {
                    setupPdfBox();
                }
                if (document == null) {
                    mainHandler.post(() -> {
                        if (searchGeneration.get() != myGen) return;
                        showLoading(false);
                        tvSearchCount.setText("0 / 0");
                        showToast("Document is not ready for search");
                    });
                    return;
                }

                int totalPages = pageCount > 0 ? pageCount : document.getNumberOfPages();
                PositionAwarePDFTextStripper positionStripper = new PositionAwarePDFTextStripper();
                List<Matches> found = new ArrayList<>();

                for (int page = 0; page < totalPages; page++) {
                    if (searchGeneration.get() != myGen) {
                        return;
                    }
                    List<Matches> pageMatches = positionStripper.findMatches(document, newQuery, page);
                    found.addAll(pageMatches);
                }

                if (searchGeneration.get() != myGen) {
                    return;
                }

                final List<Matches> immutableResults = Collections.unmodifiableList(found);
                mainHandler.post(() -> {
                    if (searchGeneration.get() != myGen) return;
                    showLoading(false);
                    allMatches = immutableResults;
                    updateSearchNavigationState();

                    if (!allMatches.isEmpty()) {
                        jumpToMatch(0);
                    } else {
                        currentMatchIndex = -1;
                        tvSearchCount.setText("0 / 0");
                        tvSearchCount.setVisibility(View.VISIBLE);
                        pdfView.invalidate();
                    }
                });
            } catch (Exception e) {
                Log.e("SearchDebug", "Search error", e);
                mainHandler.post(() -> {
                    if (searchGeneration.get() != myGen) return;
                    showLoading(false);
                    tvSearchCount.setText("0 / 0");
                    showToast("Search error: " + e.getMessage());
                });
            }
        });
    }

    void navigateToNextMatch() {
        if (allMatches.isEmpty()) return;

        int nextIndex = currentMatchIndex + 1;
        if (nextIndex >= allMatches.size()) {
            nextIndex = 0;
        }
        jumpToMatch(nextIndex);
    }

    void navigateToPreviousMatch() {
        if (allMatches.isEmpty()) return;

        int prevIndex = currentMatchIndex - 1;
        if (prevIndex < 0) {
            prevIndex = allMatches.size() - 1;
        }
        jumpToMatch(prevIndex);
    }

    private void jumpToMatch(int matchIndex) {
        if (matchIndex < 0 || matchIndex >= allMatches.size()) return;

        currentMatchIndex = matchIndex;
        Matches match = allMatches.get(matchIndex);
        tvSearchCount.setText((matchIndex + 1) + " / " + allMatches.size());
        tvSearchCount.setVisibility(View.VISIBLE);
        pdfView.jumpTo(match.page, true);
        pdfView.invalidate();
    }

    // In the class


    private void speakTextOnPage() {
        String text = extractTextFromCurrentPage();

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

        // Update menu icon and title
        if (speakMenuItem != null) {
            speakMenuItem.setIcon(R.drawable.ic_stop); // Replace with your stop icon
            speakMenuItem.setTitle("Stop Speak");
        }
    }

    private void stopSpeaking() {
        Intent stopIntent = new Intent(getApplicationContext(), Say.class);
        stopService(stopIntent);
        isSpeaking = false;
        if (speakMenuItem != null) {
            speakMenuItem.setIcon(R.drawable.ic_speak); // Replace with your speak icon
            speakMenuItem.setTitle("Speak Aloud");
        }
    }
    private String extractTextFromCurrentPage() {
        try {
            stripper.setStartPage(pdfView.getCurrentPage() + 1); // pages are 1-based
            stripper.setEndPage(pdfView.getCurrentPage() + 1);
            return stripper.getText(document);
        } catch (Exception e) {
            e.printStackTrace();
            return "";
        }
    }


    private void showTableOfContents() {
        List<PdfDocument.Bookmark> bookmarks = pdfView.getTableOfContents();

        Menu menu = navigationView.getMenu();
        menu.clear();

        if (bookmarks == null || bookmarks.isEmpty()) {
            emptyToc.setVisibility(View.VISIBLE);
        } else {
            emptyToc.setVisibility(View.GONE);
            addBookmarksToMenu(menu, bookmarks, 0);
        }
        drawerLayout.openDrawer(navigationView);
    }

    private void addBookmarksToMenu(Menu menu, List<PdfDocument.Bookmark> bookmarks, int groupId) {
        for (PdfDocument.Bookmark bookmark : bookmarks) {
            MenuItem item = menu.add(groupId, Menu.NONE, Menu.NONE, bookmark.getTitle());
            item.setOnMenuItemClickListener(menuItem -> {
                pdfView.jumpTo((int) bookmark.getPageIdx(), true);
                drawerLayout.closeDrawer(navigationView);
                return true;
            });

            // Recursively add child bookmarks as sub-items
            if (bookmark.hasChildren()) {
                addBookmarksToMenu(menu, bookmark.getChildren(), groupId + 1);
            }
        }
    }




    // Clean up
    @Override
    protected void onDestroy() {
        super.onDestroy();
        searchGeneration.incrementAndGet();
        cancelPendingSearch();
        if (executorService != null) {
            executorService.shutdownNow();
        }
        try {
            if (document != null) {
                document.close();
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }


}