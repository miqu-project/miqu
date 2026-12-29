package com.miqu.android.recitation.ui.more;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.PlaybackService;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.ActivityTestBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.ui.reader.PlaybackBarController;
import com.miqu.android.recitation.ui.reader.ReaderActivity;
import com.miqu.android.recitation.ui.reader.VerseActionsSheetHelper;
import com.miqu.android.recitation.ui.settings.SettingsActivity;

public class MushafActivity extends AppCompatActivity {

    public static final int TOTAL_PAGES_INDOPAK = 610;
    public static final int TOTAL_PAGES_KING_FAHAD = 604;
    public static final double ASPECT_INDOPAK = 500.0 / 820.0;
    public static final double ASPECT_KING_FAHAD = 345.0 / 550.0;
    private static final String PREFS_NAME = "test_quran_mushaf_prefs";
    private static final String KEY_LAST_PAGE = "key_last_page";

    public static final String EXTRA_MUSHAF_ID = "extra_mushaf_id";
    public static final String MUSHAF_INDOPAK_15_HIFZ = "indopak_15_hifz";
    public static final String MUSHAF_MADANI_KING_FAHAD = "madani_15_king_fahad";
    public static final String EXTRA_PAGE_NUMBER = "extra_page_number";
    public static final String EXTRA_SURAH_ID = "extra_surah_id";
    public static final String EXTRA_VERSE_NUMBER = "extra_verse_number";

    private ActivityTestBinding binding;
    private QuranPageAdapter pageAdapter;
    private UserSettings userSettings;
    private PlaybackBarController playbackBarController;
    private VerseActionsSheetHelper verseActionsSheet;
    private BottomSheetDialog activeOptionsSheet;

    private String mushafId = MUSHAF_INDOPAK_15_HIFZ;
    private int totalPages = TOTAL_PAGES_INDOPAK;
    private double targetAspectRatio = ASPECT_INDOPAK;
    private int lastObservedPlaybackKey = -1;

    private final BroadcastReceiver playbackReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed() || intent == null) return;
            if (!PlaybackService.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            String err = intent.getStringExtra(PlaybackService.EXTRA_ERROR);
            if (err != null && !err.isEmpty()) {
                Toast.makeText(MushafActivity.this, err, Toast.LENGTH_SHORT).show();
            }
            syncPlaybackUi(true);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityTestBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        userSettings = new UserSettings(this);
        playbackBarController = new PlaybackBarController(this, binding.playbackBar, userSettings);
        verseActionsSheet = new VerseActionsSheetHelper(this, userSettings);

        String requestedMushaf = getIntent().getStringExtra(EXTRA_MUSHAF_ID);
        if (requestedMushaf != null && !requestedMushaf.isEmpty()) {
            mushafId = requestedMushaf;
        }
        if (MUSHAF_MADANI_KING_FAHAD.equals(mushafId)) {
            totalPages = TOTAL_PAGES_KING_FAHAD;
            targetAspectRatio = ASPECT_KING_FAHAD;
        } else {
            totalPages = TOTAL_PAGES_INDOPAK;
            targetAspectRatio = ASPECT_INDOPAK;
        }

        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }

        final float density = getResources().getDisplayMetrics().density;
        final int baseMarginPx = Math.round(16 * density);
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer, (v, insets) -> {
            Insets cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout());
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());

            ViewGroup.LayoutParams topLp = binding.layoutTopControls.getLayoutParams();
            if (topLp instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) topLp;
                int topMargin = cutout.top + baseMarginPx;
                int endMargin = cutout.right + baseMarginPx;
                if (mlp.topMargin != topMargin || mlp.getMarginEnd() != endMargin) {
                    mlp.topMargin = topMargin;
                    mlp.setMarginEnd(endMargin);
                    binding.layoutTopControls.setLayoutParams(mlp);
                }
            }

            playbackBarController.applyBottomInset(navBars.bottom, baseMarginPx);
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        setupPlaybackControls();
        setupViewPager();
        binding.btnJumpTo.setOnClickListener(v -> showJumpDialog());
        binding.btnSurahOptions.setOnClickListener(v -> showMushafOptionsSheet());

        binding.rootContainer.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                updateAspectRatio());
        binding.rootContainer.post(this::updateAspectRatio);
    }

    private void setupPlaybackControls() {
        playbackBarController.bindControls(new PlaybackBarController.ContextProvider() {
            @Override
            public int getSurahId() {
                VerseHighlightView.VerseSegment seg = getCurrentPageVerse();
                return seg != null ? seg.surah : Math.max(1, PlaybackService.sSurahId);
            }

            @Override
            public int getFallbackVerseNumber() {
                VerseHighlightView.VerseSegment seg = getCurrentPageVerse();
                return seg != null ? seg.ayah : 1;
            }

            @NonNull
            @Override
            public String getSurahName() {
                VerseHighlightView.VerseSegment seg = getCurrentPageVerse();
                int sid = seg != null ? seg.surah : PlaybackService.sSurahId;
                return sid > 0 ? resolveSurahTransliteration(sid) : "";
            }
        }, () -> pageAdapter.setPlaybackVerse(-1, -1));
    }

    private void setupViewPager() {
        pageAdapter = new QuranPageAdapter(this, totalPages, mushafId);
        pageAdapter.setOnVerseSelectedListener(verse -> {
            if (verse != null) {
                verseActionsSheet.showForReference(
                        verse.surah,
                        verse.ayah,
                        getPrintDifferenceNote(verse.surah, verse.ayah),
                        pageAdapter::clearSelection);
            }
        });

        binding.viewPager.setAdapter(pageAdapter);
        binding.viewPager.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        binding.viewPager.setOffscreenPageLimit(1);
        binding.viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                super.onPageSelected(position);
                saveLastPage(position + 1);
                pageAdapter.clearSelection();
            }
        });

        int fallbackDefault = MUSHAF_MADANI_KING_FAHAD.equals(mushafId) ? 1 : 4;
        int defaultPage = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getInt(lastPageKey(), fallbackDefault);
        int rawPage = getIntent().getIntExtra(EXTRA_PAGE_NUMBER, defaultPage);
        int initialPage = Math.max(1, Math.min(totalPages, rawPage));

        int targetSurah = getIntent().getIntExtra(EXTRA_SURAH_ID, -1);
        int targetVerse = getIntent().getIntExtra(EXTRA_VERSE_NUMBER, -1);
        if (targetSurah >= 1 && targetSurah <= 114 && !getIntent().hasExtra(EXTRA_PAGE_NUMBER)) {
            pageAdapter.setOnSegmentsLoadedListener(() -> {
                if (isFinishing() || isDestroyed()) return;
                int targetPage = resolveTargetPage(targetSurah, targetVerse);
                int resolvedPage = (targetPage >= 1 && targetPage <= totalPages) ? targetPage : initialPage;
                binding.viewPager.setCurrentItem(resolvedPage - 1, false);
                saveLastPage(resolvedPage);
                syncPlaybackUi(false);
            });
        } else {
            binding.viewPager.setCurrentItem(initialPage - 1, false);
            saveLastPage(initialPage);
            pageAdapter.setOnSegmentsLoadedListener(() -> {
                if (isFinishing() || isDestroyed()) return;
                syncPlaybackUi(false);
            });
        }
    }

    private void syncPlaybackUi(boolean allowAutoTurn) {
        int activeSurah = PlaybackService.sSurahId;
        int activeVerse = PlaybackService.sVerseNumber;
        boolean isPlayingOrBuffering = PlaybackService.sIsPlaying || PlaybackService.sIsBuffering;
        boolean anyActive = activeSurah > 0 && activeVerse > 0;

        int currentKey = anyActive ? (activeSurah * 1000 + activeVerse) : -1;
        boolean verseChanged = currentKey > 0 && lastObservedPlaybackKey > 0 && currentKey != lastObservedPlaybackKey;
        lastObservedPlaybackKey = currentKey;

        if (anyActive) {
            pageAdapter.setPlaybackVerse(activeSurah, activeVerse);
        } else {
            pageAdapter.setPlaybackVerse(-1, -1);
        }

        VerseHighlightView.VerseSegment pageVerse = getCurrentPageVerse();
        int fallbackSurahId = pageVerse != null ? pageVerse.surah : activeSurah;
        String fallbackSurahName = fallbackSurahId > 0 ? resolveSurahTransliteration(fallbackSurahId) : "";
        playbackBarController.update(anyActive, fallbackSurahId, fallbackSurahName);

        if (allowAutoTurn && isPlayingOrBuffering && verseChanged && pageAdapter.isSegmentsLoaded()) {
            int targetPage = resolveTargetPage(activeSurah, activeVerse);
            int currentPage = getCurrentPage();
            if (targetPage >= 1 && targetPage <= totalPages && targetPage != currentPage) {
                binding.viewPager.setCurrentItem(targetPage - 1, true);
            }
        }
    }

    private void showMushafOptionsSheet() {
        if (isFinishing() || isDestroyed()) return;
        if (activeOptionsSheet != null && activeOptionsSheet.isShowing()) return;

        BottomSheetDialog dialog = new BottomSheetDialog(this);
        activeOptionsSheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeOptionsSheet == dialog) activeOptionsSheet = null;
        });

        View sheetView = getLayoutInflater().inflate(R.layout.bottom_sheet_reader_settings, null);
        dialog.setContentView(sheetView);

        TextView title = sheetView.findViewById(R.id.textReaderSheetTitle);
        TextView subtitle = sheetView.findViewById(R.id.textReaderSheetSubtitle);
        MaterialButton btnPlaySurah = sheetView.findViewById(R.id.btnReaderPlaySurah);
        MaterialButton btnOpenReader = sheetView.findViewById(R.id.btnReaderOpenMushaf);
        MaterialButton btnAllSettings = sheetView.findViewById(R.id.btnReaderAllSettings);
        MaterialButton btnJumpDialog = sheetView.findViewById(R.id.btnReaderJumpDialog);
        View cardJumpAyah = sheetView.findViewById(R.id.cardReaderJumpAyah);

        title.setText("Mushaf Options");
        cardJumpAyah.setVisibility(View.GONE);
        btnJumpDialog.setVisibility(View.VISIBLE);

        int currentPage = getCurrentPage();
        VerseHighlightView.VerseSegment pageVerse = getCurrentPageVerse();
        int surahId = pageVerse != null ? pageVerse.surah : -1;
        int startAyah = pageVerse != null ? pageVerse.ayah : 1;
        Surah surah = surahId > 0 ? new SurahRepository(this).getSurahById(surahId) : null;
        String surahTransliteration = (surah != null && surah.transliteration != null && !surah.transliteration.isEmpty())
                ? surah.transliteration
                : (surahId > 0 ? "Surah " + surahId : "");

        if (surahId > 0) {
            String surahLabel = surahTransliteration.startsWith("Surah ")
                    ? surahTransliteration
                    : "Surah " + surahTransliteration;
            subtitle.setText(surahLabel + " " + surahId + "/114 · Page " + currentPage);
        } else {
            subtitle.setText("Page " + currentPage + " / " + totalPages);
        }

        boolean isThisSurah = surahId > 0 && PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0;
        if (isThisSurah && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
            btnPlaySurah.setIconResource(R.drawable.ic_pause);
            btnPlaySurah.setText("Pause Surah");
        } else if (isThisSurah) {
            btnPlaySurah.setIconResource(R.drawable.ic_play_arrow);
            btnPlaySurah.setText("Resume Surah");
        } else {
            btnPlaySurah.setIconResource(R.drawable.ic_play_arrow);
            btnPlaySurah.setText("Play Surah");
        }
        btnPlaySurah.setEnabled(surahId > 0);
        btnPlaySurah.setOnClickListener(v -> {
            dialog.dismiss();
            if (surahId <= 0) return;
            if (isThisSurah && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
                PlaybackBarController.sendPlaybackAction(
                        this, PlaybackService.ACTION_PAUSE, surahId, PlaybackService.sVerseNumber, surahTransliteration);
            } else if (isThisSurah) {
                PlaybackBarController.sendPlaybackAction(
                        this, PlaybackService.ACTION_RESUME, surahId, PlaybackService.sVerseNumber, surahTransliteration);
            } else {
                PlaybackBarController.sendPlaybackAction(
                        this, PlaybackService.ACTION_PLAY_SURAH, surahId, startAyah, surahTransliteration);
            }
        });

        btnOpenReader.setText("Open in Reader");
        btnOpenReader.setIconResource(R.drawable.ic_text_format);
        btnOpenReader.setEnabled(surahId > 0);
        btnOpenReader.setOnClickListener(v -> {
            dialog.dismiss();
            if (surahId <= 0) return;
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, surahId);
            if (surah != null) {
                intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, surah.name);
                intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, surah.transliteration);
                intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, surah.totalVerses);
            }
            intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, startAyah);
            startActivity(intent);
        });

        btnJumpDialog.setOnClickListener(v -> {
            dialog.dismiss();
            showJumpDialog();
        });

        btnAllSettings.setOnClickListener(v -> {
            dialog.dismiss();
            startActivity(new Intent(this, SettingsActivity.class));
        });

        dialog.show();
    }

    private void updateAspectRatio() {
        View container = binding.rootContainer;
        if (container.getWidth() <= 0 || container.getHeight() <= 0) return;

        int marginPx = (int) (8 * getResources().getDisplayMetrics().density) * 2;
        int availableW = container.getWidth() - marginPx;
        int availableH = container.getHeight() - marginPx;

        if (availableW <= 0 || availableH <= 0) return;

        int frameW;
        int frameH;
        if ((double) availableW / availableH > targetAspectRatio) {
            frameH = availableH;
            frameW = (int) (frameH * targetAspectRatio);
        } else {
            frameW = availableW;
            frameH = (int) (frameW / targetAspectRatio);
        }

        if (pageAdapter.targetFrameWidth != frameW || pageAdapter.targetFrameHeight != frameH) {
            pageAdapter.targetFrameWidth = frameW;
            pageAdapter.targetFrameHeight = frameH;
            pageAdapter.notifyDataSetChanged();
        }
    }

    private void showJumpDialog() {
        float density = getResources().getDisplayMetrics().density;
        int padH = (int) (20 * density);
        int padV = (int) (8 * density);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padV, padH, 0);

        EditText etSurah = new EditText(this);
        etSurah.setHint("Surah number (1–114)");
        etSurah.setInputType(InputType.TYPE_CLASS_NUMBER);
        container.addView(etSurah);

        EditText etAyah = new EditText(this);
        etAyah.setHint("Verse number (optional)");
        etAyah.setInputType(InputType.TYPE_CLASS_NUMBER);
        container.addView(etAyah);

        EditText etPage = new EditText(this);
        etPage.setHint("Or page (1–" + totalPages + ")");
        etPage.setInputType(InputType.TYPE_CLASS_NUMBER);
        container.addView(etPage);

        new MaterialAlertDialogBuilder(this)
                .setTitle("Jump to")
                .setView(container)
                .setPositiveButton("Go", (dialog, which) -> {
                    String surahStr = etSurah.getText().toString().trim();
                    String ayahStr = etAyah.getText().toString().trim();
                    String pageStr = etPage.getText().toString().trim();

                    if (!surahStr.isEmpty()) {
                        int surah = parseIntSafe(surahStr, -1);
                        int ayah = parseIntSafe(ayahStr, -1);
                        int targetPage = resolveTargetPage(surah, ayah);
                        if (targetPage >= 1 && targetPage <= totalPages) {
                            binding.viewPager.setCurrentItem(targetPage - 1, false);
                            binding.btnJumpTo.setText("P" + targetPage);
                        } else {
                            Toast.makeText(this, "Surah/verse not found", Toast.LENGTH_SHORT).show();
                        }
                    } else if (!pageStr.isEmpty()) {
                        int p = Math.max(1, Math.min(totalPages, parseIntSafe(pageStr, 1)));
                        binding.viewPager.setCurrentItem(p - 1, false);
                        binding.btnJumpTo.setText("P" + p);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String getPrintDifferenceNote(int surah, int ayah) {
        if (!MUSHAF_INDOPAK_15_HIFZ.equals(mushafId) || surah != 57) {
            return null;
        }
        if (ayah == 13) {
            return "Merged with Ayah 14 in this print";
        }
        if (ayah >= 14 && ayah <= 29) {
            return "Printed as Ayah " + (ayah - 1) + " in this print";
        }
        return null;
    }

    private int getCurrentPage() {
        return binding != null ? binding.viewPager.getCurrentItem() + 1 : 1;
    }

    private VerseHighlightView.VerseSegment getCurrentPageVerse() {
        return pageAdapter != null ? pageAdapter.getFirstVerseOnPage(getCurrentPage()) : null;
    }

    private String resolveSurahTransliteration(int surahId) {
        Surah surah = new SurahRepository(this).getSurahById(surahId);
        return (surah != null && surah.transliteration != null && !surah.transliteration.isEmpty())
                ? surah.transliteration
                : "Surah " + surahId;
    }

    private int resolveTargetPage(int surah, int ayah) {
        if (ayah > 0) {
            int page = pageAdapter.findPageForVerse(surah, ayah);
            if (page >= 1 && page <= totalPages) {
                return page;
            }
        }
        return pageAdapter.findPageForSurah(surah);
    }

    private String lastPageKey() {
        return MUSHAF_INDOPAK_15_HIFZ.equals(mushafId)
                ? KEY_LAST_PAGE
                : KEY_LAST_PAGE + "_" + mushafId;
    }

    private static int parseIntSafe(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void saveLastPage(int pageNum) {
        if (binding != null) {
            binding.btnJumpTo.setText("P" + pageNum);
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(lastPageKey(), pageNum)
                .apply();
    }

    @Override
    protected void onStart() {
        super.onStart();
        lastObservedPlaybackKey = (PlaybackService.sSurahId > 0 && PlaybackService.sVerseNumber > 0)
                ? (PlaybackService.sSurahId * 1000 + PlaybackService.sVerseNumber)
                : -1;
        ContextCompat.registerReceiver(
                this,
                playbackReceiver,
                new IntentFilter(PlaybackService.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        syncPlaybackUi(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        syncPlaybackUi(false);
    }

    @Override
    protected void onStop() {
        super.onStop();
        try {
            unregisterReceiver(playbackReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (verseActionsSheet != null) {
            verseActionsSheet.dismiss();
        }
        if (activeOptionsSheet != null && activeOptionsSheet.isShowing()) {
            activeOptionsSheet.dismiss();
        }
    }
}
