package com.miqu.android.recitation.ui.reader;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.PlaybackService;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.ActivityReaderBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;

import java.util.Collections;
import java.util.List;

public class ReaderActivity extends AppCompatActivity {

    public static final String EXTRA_SURAH_ID = "extra_surah_id";
    public static final String EXTRA_SURAH_NAME = "extra_surah_name";
    public static final String EXTRA_SURAH_TRANSLITERATION = "extra_surah_transliteration";
    public static final String EXTRA_TOTAL_VERSES = "extra_total_verses";
    public static final String EXTRA_TARGET_VERSE = "extra_target_verse";
    public static final String EXTRA_OVERRIDE_TRANSLATION = "extra_override_translation";
    public static final String EXTRA_FORCE_SHOW_TRANSLATION = "extra_force_show_translation";
    public static final String EXTRA_FORCE_SHOW_ARABIC = "extra_force_show_arabic";
    public static final String EXTRA_FORCE_HIDE_ARABIC = "extra_force_hide_arabic";

    private ActivityReaderBinding binding;
    private QuranDatabaseHelper quranDbHelper;
    private UserSettings userSettings;
    private VerseAdapter adapter;

    private int surahId = 1;
    private int totalVerses = 0;
    private String surahTransliteration = "";
    private List<Verse> verses = Collections.emptyList();
    private WindowInsetsControllerCompat insetsController;
    private boolean isFullscreen = false;
    private int loadGeneration = 0;
    private PlaybackBarController playbackBarController;
    private VerseActionsSheetHelper verseActionsSheet;
    private BottomSheetDialog activeReaderSheet;
    private int lastObservedPlaybackSurahId = -1;
    private int lastPromptedSurahId = -1;
    private Snackbar surahMovedSnackbar;

    private final BroadcastReceiver playbackReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed() || intent == null) return;
            if (!PlaybackService.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            String err = intent.getStringExtra(PlaybackService.EXTRA_ERROR);
            if (err != null && !err.isEmpty()) {
                Toast.makeText(ReaderActivity.this, err, Toast.LENGTH_SHORT).show();
            }
            syncPlaybackUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityReaderBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        userSettings = new UserSettings(this);
        quranDbHelper = QuranDatabaseHelper.getInstance(this);
        playbackBarController = new PlaybackBarController(this, binding.playbackBar, userSettings);
        verseActionsSheet = new VerseActionsSheetHelper(this, userSettings);

        final float density = getResources().getDisplayMetrics().density;
        final int scrimFadePx = Math.round(14 * density);
        int bgColor = com.google.android.material.color.MaterialColors.getColor(
                binding.statusBarScrim,
                com.google.android.material.R.attr.colorSurface,
                android.graphics.Color.BLACK);
        int topAlpha = androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, 220);
        int midAlpha = androidx.core.graphics.ColorUtils.setAlphaComponent(bgColor, 140);
        binding.statusBarScrim.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{topAlpha, midAlpha, android.graphics.Color.TRANSPARENT}
        ));

        insetsController = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (insetsController != null) {
            insetsController.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.readerCoordinator, (v, insets) -> {
            Insets statusBars = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.statusBars());
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());

            android.view.ViewGroup.LayoutParams scrimLp = binding.statusBarScrim.getLayoutParams();
            scrimLp.height = statusBars.top + scrimFadePx;
            binding.statusBarScrim.setLayoutParams(scrimLp);

            if (binding.toolbar.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams toolbarLp =
                        (android.view.ViewGroup.MarginLayoutParams) binding.toolbar.getLayoutParams();
                if (toolbarLp.topMargin != statusBars.top) {
                    toolbarLp.topMargin = statusBars.top;
                    binding.toolbar.setLayoutParams(toolbarLp);
                }
            }

            int baseMarginPx = (int) (16 * density);
            playbackBarController.applyBottomInset(navBars.bottom, baseMarginPx);

            int listBottomPadding = navBars.bottom + (int) (100 * density);
            binding.recyclerViewVerses.setPadding(
                    binding.recyclerViewVerses.getPaddingLeft(),
                    binding.recyclerViewVerses.getPaddingTop(),
                    binding.recyclerViewVerses.getPaddingRight(),
                    listBottomPadding);

            return insets;
        });

        binding.appBarLayout.addOnOffsetChangedListener((appBarLayout, verticalOffset) -> {
            int totalScrollRange = appBarLayout.getTotalScrollRange();
            if (totalScrollRange <= 0) return;
            boolean collapsed = Math.abs(verticalOffset) >= totalScrollRange;
            setFullscreen(collapsed);
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_reader);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_reader_settings) {
                showReaderSettingsSheet();
                return true;
            }
            return false;
        });

        surahId = getIntent().getIntExtra(EXTRA_SURAH_ID, 1);
        String nameExtra = getIntent().getStringExtra(EXTRA_SURAH_NAME);
        String surahName = nameExtra != null ? nameExtra : "";
        String transExtra = getIntent().getStringExtra(EXTRA_SURAH_TRANSLITERATION);
        String transliteration = transExtra != null ? transExtra : "Surah " + surahId;
        this.surahTransliteration = transliteration;
        this.totalVerses = getIntent().getIntExtra(EXTRA_TOTAL_VERSES, 0);
        int targetVerse = getIntent().getIntExtra(EXTRA_TARGET_VERSE, -1);
        if (savedInstanceState != null) {
            targetVerse = savedInstanceState.getInt("saved_verse", targetVerse);
        }
        String transSubtitle = applyTranslationAndDisplaySettings(getIntent());

        binding.toolbar.setTitle(transliteration);
        binding.toolbar.setSubtitle(transSubtitle);
        binding.textToolbarArabic.setText(surahName);
        binding.textToolbarArabic.setVisibility(surahName.isEmpty() ? View.GONE : View.VISIBLE);

        playbackBarController.bindControls(new PlaybackBarController.ContextProvider() {
            @Override
            public int getSurahId() {
                return surahId;
            }

            @Override
            public int getFallbackVerseNumber() {
                return getFirstVisibleVerseNumber();
            }

            @NonNull
            @Override
            public String getSurahName() {
                return surahTransliteration;
            }
        }, () -> {
            if (adapter != null) {
                adapter.setPlaybackState(null, false);
            }
        });

        boolean forceShowArabic = getIntent().getBooleanExtra(EXTRA_FORCE_SHOW_ARABIC, false);
        adapter = new VerseAdapter(
                this,
                userSettings,
                null,
                false,
                forceShowArabic,
                verse -> {
                    boolean isSameVerse = PlaybackService.sSurahId == surahId
                            && PlaybackService.sVerseNumber == verse.verseNumber;
                    if (isSameVerse && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
                        PlaybackBarController.sendPlaybackAction(
                                this, PlaybackService.ACTION_PAUSE, surahId, verse.verseNumber, surahTransliteration);
                    } else if (isSameVerse) {
                        PlaybackBarController.sendPlaybackAction(
                                this, PlaybackService.ACTION_RESUME, surahId, verse.verseNumber, surahTransliteration);
                    } else {
                        PlaybackBarController.sendPlaybackAction(
                                this, PlaybackService.ACTION_PLAY_SINGLE, surahId, verse.verseNumber, surahTransliteration);
                    }
                },
                verse -> {
                    Intent intent = new Intent(this, MorphologyActivity.class);
                    intent.putExtra(MorphologyActivity.EXTRA_SURAH, verse.surahNumber);
                    intent.putExtra(MorphologyActivity.EXTRA_VERSE, verse.verseNumber);
                    startActivity(intent);
                },
                verse -> {
                    Intent intent = new Intent(this, TafsirActivity.class);
                    intent.putExtra(TafsirActivity.EXTRA_SURAH, verse.surahNumber);
                    intent.putExtra(TafsirActivity.EXTRA_VERSE, verse.verseNumber);
                    intent.putExtra(TafsirActivity.EXTRA_GLOBAL_ID, verse.id);
                    startActivity(intent);
                },
                verse -> verseActionsSheet.show(verse, surahTransliteration, totalVerses > 0 ? totalVerses : verses.size())
        );

        binding.recyclerViewVerses.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerViewVerses.setAdapter(adapter);

        loadSurahVerses(targetVerse);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String transSubtitle = applyTranslationAndDisplaySettings(intent);
        boolean forceShowArabic = intent.getBooleanExtra(EXTRA_FORCE_SHOW_ARABIC, false);
        if (adapter != null) {
            adapter.overrideTranslation = null;
            adapter.forceShowTranslation = false;
            adapter.forceShowArabic = forceShowArabic;
        }
        int newSurahId = intent.getIntExtra(EXTRA_SURAH_ID, surahId);
        int targetVerse = intent.getIntExtra(EXTRA_TARGET_VERSE, -1);

        if (newSurahId != surahId) {
            String nameExtra = intent.getStringExtra(EXTRA_SURAH_NAME);
            String transExtra = intent.getStringExtra(EXTRA_SURAH_TRANSLITERATION);
            int totalExtra = intent.getIntExtra(EXTRA_TOTAL_VERSES, 0);
            switchToSurah(newSurahId, targetVerse, nameExtra, transExtra, totalExtra);
            if (transSubtitle != null) {
                binding.toolbar.setSubtitle(transSubtitle);
            }
        } else {
            binding.toolbar.setSubtitle(transSubtitle);
            if (adapter != null) {
                adapter.notifyDataSetChanged();
            }
            if (targetVerse > 0) {
                scrollToVerse(targetVerse);
            }
        }
        syncPlaybackUi();
    }

    private String applyTranslationAndDisplaySettings(Intent intent) {
        if (intent == null) return null;
        String overrideTranslation = intent.getStringExtra(EXTRA_OVERRIDE_TRANSLATION);
        boolean forceShowTranslation = intent.getBooleanExtra(EXTRA_FORCE_SHOW_TRANSLATION, false);
        boolean forceHideArabic = intent.getBooleanExtra(EXTRA_FORCE_HIDE_ARABIC, false);

        String transSubtitle = null;
        if (overrideTranslation != null && !overrideTranslation.isEmpty()) {
            userSettings.setTranslation(overrideTranslation);
            transSubtitle = UserSettings.getTranslationDisplayName(overrideTranslation);
        }
        if (forceShowTranslation) {
            userSettings.setShowTranslation(true);
        }
        if (forceHideArabic) {
            userSettings.setShowArabic(false);
        }
        return transSubtitle;
    }

    private void switchToSurah(int targetSurahId, int targetVerse,
                               String nameExtra, String transExtra, int totalExtra) {
        Surah surah = (nameExtra == null || transExtra == null || totalExtra <= 0)
                ? new SurahRepository(this).getSurahById(targetSurahId)
                : null;
        surahId = targetSurahId;
        String surahName = nameExtra != null ? nameExtra : (surah != null ? surah.name : "");
        surahTransliteration = transExtra != null
                ? transExtra
                : (surah != null ? surah.transliteration : "Surah " + surahId);
        this.totalVerses = totalExtra > 0 ? totalExtra : (surah != null ? surah.totalVerses : 0);
        binding.toolbar.setTitle(surahTransliteration);
        binding.toolbar.setSubtitle(null);
        binding.textToolbarArabic.setText(surahName);
        binding.textToolbarArabic.setVisibility(surahName.isEmpty() ? View.GONE : View.VISIBLE);
        lastPromptedSurahId = -1;
        loadSurahVerses(targetVerse);
    }

    private void loadSurahVerses(int targetVerse) {
        final int gen = ++loadGeneration;
        final int requestedSurah = surahId;
        new Thread(() -> {
            List<Verse> loaded = quranDbHelper.getVersesForSurah(requestedSurah);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || gen != loadGeneration || requestedSurah != surahId) return;
                verses = loaded;
                if (totalVerses <= 0 && !loaded.isEmpty()) {
                    totalVerses = loaded.size();
                }
                adapter.submitList(verses);
                scrollToVerse(targetVerse);
            });
        }, "verses-loader").start();
    }

    private void scrollToVerse(int targetVerse) {
        if (targetVerse <= 0) return;
        for (int i = 0; i < verses.size(); i++) {
            if (verses.get(i).verseNumber == targetVerse) {
                binding.recyclerViewVerses.scrollToPosition(i);
                break;
            }
        }
    }

    private int getFirstVisibleVerseNumber() {
        LinearLayoutManager lm = (LinearLayoutManager) binding.recyclerViewVerses.getLayoutManager();
        int firstVisiblePos = lm != null ? lm.findFirstVisibleItemPosition() : 0;
        return (firstVisiblePos >= 0 && firstVisiblePos < verses.size())
                ? verses.get(firstVisiblePos).verseNumber
                : 1;
    }

    private void toggleSurahPlayback() {
        boolean isThisSurah = PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0;
        if (isThisSurah && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
            PlaybackBarController.sendPlaybackAction(
                    this, PlaybackService.ACTION_PAUSE, surahId, PlaybackService.sVerseNumber, surahTransliteration);
        } else if (isThisSurah) {
            PlaybackBarController.sendPlaybackAction(
                    this, PlaybackService.ACTION_RESUME, surahId, PlaybackService.sVerseNumber, surahTransliteration);
        } else {
            PlaybackBarController.sendPlaybackAction(
                    this, PlaybackService.ACTION_PLAY_SURAH, surahId, getFirstVisibleVerseNumber(), surahTransliteration);
        }
    }

    private void syncPlaybackUi() {
        int activePlaybackSurah = PlaybackService.sSurahId;
        boolean isPlayingOrBuffering = PlaybackService.sIsPlaying || PlaybackService.sIsBuffering;
        int promptSurahId = -1;
        if (activePlaybackSurah > 0
                && activePlaybackSurah != surahId
                && isPlayingOrBuffering
                && lastObservedPlaybackSurahId > 0
                && lastObservedPlaybackSurahId != activePlaybackSurah
                && lastPromptedSurahId != activePlaybackSurah) {
            lastPromptedSurahId = activePlaybackSurah;
            promptSurahId = activePlaybackSurah;
        }
        if (activePlaybackSurah > 0) {
            lastObservedPlaybackSurahId = activePlaybackSurah;
        } else {
            lastObservedPlaybackSurahId = -1;
            lastPromptedSurahId = -1;
        }
        if (activePlaybackSurah == surahId && surahMovedSnackbar != null) {
            surahMovedSnackbar.dismiss();
            surahMovedSnackbar = null;
        }

        boolean activeHere = PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0;
        boolean anyActive = PlaybackService.sVerseNumber > 0
                && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering || activeHere);

        if (activeHere) {
            adapter.setPlaybackState(PlaybackService.sVerseNumber, PlaybackService.sIsPlaying);
        } else {
            adapter.setPlaybackState(null, false);
        }

        playbackBarController.update(anyActive, surahId, surahTransliteration);

        if (promptSurahId > 0) {
            showSurahMovedPrompt(promptSurahId);
        }
    }

    private void showSurahMovedPrompt(int targetSurahId) {
        if (isFinishing() || isDestroyed() || binding == null) return;
        Surah s = new SurahRepository(this).getSurahById(targetSurahId);
        String label = (s != null && s.transliteration != null && !s.transliteration.isEmpty())
                ? s.transliteration
                : (PlaybackService.sSurahName != null && !PlaybackService.sSurahName.isEmpty()
                        ? PlaybackService.sSurahName
                        : "Surah " + targetSurahId);
        String message = "Audio moved to " + label + ". Go to surah?";
        if (surahMovedSnackbar != null) {
            surahMovedSnackbar.dismiss();
        }
        Snackbar snackbar = Snackbar.make(binding.getRoot(), message, Snackbar.LENGTH_LONG);
        snackbar.setDuration(10000);
        if (playbackBarController.isVisible()) {
            snackbar.setAnchorView(playbackBarController.getView());
        }
        Runnable navigate = () -> {
            int targetVerse = PlaybackService.sSurahId == targetSurahId && PlaybackService.sVerseNumber > 0
                    ? PlaybackService.sVerseNumber
                    : 1;
            switchToSurah(targetSurahId, targetVerse, null, null, 0);
            syncPlaybackUi();
        };
        snackbar.setAction("Go", v -> navigate.run());
        snackbar.getView().setOnClickListener(v -> {
            snackbar.dismiss();
            navigate.run();
        });
        surahMovedSnackbar = snackbar;
        snackbar.show();
    }

    private void showReaderSettingsSheet() {
        if (isFinishing() || isDestroyed()) return;
        if (activeReaderSheet != null && activeReaderSheet.isShowing()) return;
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        activeReaderSheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeReaderSheet == dialog) activeReaderSheet = null;
        });
        View sheetView = getLayoutInflater().inflate(R.layout.bottom_sheet_reader_settings, null);
        dialog.setContentView(sheetView);

        TextView subtitle = sheetView.findViewById(R.id.textReaderSheetSubtitle);
        MaterialButton btnPlaySurah = sheetView.findViewById(R.id.btnReaderPlaySurah);
        MaterialButton btnOpenMushaf = sheetView.findViewById(R.id.btnReaderOpenMushaf);
        MaterialButton btnAllSettings = sheetView.findViewById(R.id.btnReaderAllSettings);
        TextInputEditText editJump = sheetView.findViewById(R.id.editReaderJumpAyah);
        MaterialButton btnJumpGo = sheetView.findViewById(R.id.btnReaderJumpGo);

        String surahLabel = surahTransliteration.startsWith("Surah ")
                ? surahTransliteration
                : "Surah " + surahTransliteration;
        subtitle.setText(surahLabel + " " + surahId + "/114");

        boolean isThisSurah = PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0;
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
        btnPlaySurah.setOnClickListener(v -> {
            dialog.dismiss();
            toggleSurahPlayback();
        });

        btnOpenMushaf.setOnClickListener(v -> {
            dialog.dismiss();
            LinearLayoutManager lm = (LinearLayoutManager) binding.recyclerViewVerses.getLayoutManager();
            int firstVisiblePos = lm != null ? lm.findFirstVisibleItemPosition() : 0;
            int verseNum = (firstVisiblePos >= 0 && firstVisiblePos < verses.size())
                    ? verses.get(firstVisiblePos).verseNumber
                    : 1;
            Intent intent = new Intent(this, com.miqu.android.recitation.ui.more.MushafActivity.class);
            intent.putExtra(com.miqu.android.recitation.ui.more.MushafActivity.EXTRA_SURAH_ID, surahId);
            intent.putExtra(com.miqu.android.recitation.ui.more.MushafActivity.EXTRA_VERSE_NUMBER, verseNum);
            startActivity(intent);
        });

        btnAllSettings.setOnClickListener(v -> {
            dialog.dismiss();
            startActivity(new Intent(this, com.miqu.android.recitation.ui.settings.SettingsActivity.class));
        });

        Runnable performJump = () -> {
            String raw = editJump.getText() != null ? editJump.getText().toString().trim() : "";
            if (raw.isEmpty()) return;
            try {
                int target = Integer.parseInt(raw);
                for (int i = 0; i < verses.size(); i++) {
                    if (verses.get(i).verseNumber == target) {
                        binding.recyclerViewVerses.scrollToPosition(i);
                        dialog.dismiss();
                        return;
                    }
                }
                Toast.makeText(this, "Ayah " + target + " not found in this Surah", Toast.LENGTH_SHORT).show();
            } catch (NumberFormatException ignored) {
            }
        };

        btnJumpGo.setOnClickListener(v -> performJump.run());
        editJump.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                performJump.run();
                return true;
            }
            return false;
        });

        dialog.show();
    }

    @Override
    protected void onStart() {
        super.onStart();
        lastObservedPlaybackSurahId = PlaybackService.sSurahId;
        ContextCompat.registerReceiver(
                this,
                playbackReceiver,
                new IntentFilter(PlaybackService.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        syncPlaybackUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
        syncPlaybackUi();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (binding != null && !verses.isEmpty()) {
            outState.putInt("saved_verse", getFirstVisibleVerseNumber());
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (binding != null && !verses.isEmpty()) {
            userSettings.setLastRead(surahId, getFirstVisibleVerseNumber(), surahTransliteration);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        try {
            unregisterReceiver(playbackReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

    private void setFullscreen(boolean fullscreen) {
        if (isFullscreen == fullscreen) return;
        isFullscreen = fullscreen;
        if (insetsController != null) {
            if (fullscreen) {
                insetsController.hide(WindowInsetsCompat.Type.systemBars());
            } else {
                insetsController.show(WindowInsetsCompat.Type.systemBars());
            }
        }
        binding.statusBarScrim.animate().cancel();
        binding.statusBarScrim.animate()
                .alpha(fullscreen ? 0f : 1f)
                .setDuration(150)
                .start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (verseActionsSheet != null) {
            verseActionsSheet.dismiss();
        }
        if (activeReaderSheet != null && activeReaderSheet.isShowing()) {
            activeReaderSheet.dismiss();
        }
    }
}
