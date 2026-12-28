package com.miqu.android.recitation.ui.reader;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.PlaybackService;
import com.miqu.android.recitation.data.FavoritesRepository;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.ActivityReaderBinding;
import com.miqu.android.recitation.model.FavoriteVerse;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.util.QuranAudioPlayer;
import com.miqu.android.recitation.util.VerseBitmapHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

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
    private BottomSheetDialog activeVerseSheet;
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
            CoordinatorLayout.LayoutParams params =
                    (CoordinatorLayout.LayoutParams) binding.cardPlaybackBar.getLayoutParams();
            params.bottomMargin = navBars.bottom + baseMarginPx;
            binding.cardPlaybackBar.setLayoutParams(params);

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

        setupPlaybackBarControls();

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
                        sendPlaybackAction(PlaybackService.ACTION_PAUSE, surahId, verse.verseNumber);
                    } else if (isSameVerse) {
                        sendPlaybackAction(PlaybackService.ACTION_RESUME, surahId, verse.verseNumber);
                    } else {
                        sendPlaybackAction(PlaybackService.ACTION_PLAY_SINGLE, surahId, verse.verseNumber);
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
                this::showVerseActionsSheet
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

    private void sendPlaybackAction(String action, int targetSurah, int targetVerse) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(action);
        intent.putExtra(PlaybackService.EXTRA_SURAH_ID, targetSurah);
        intent.putExtra(PlaybackService.EXTRA_VERSE_NUMBER, targetVerse);
        intent.putExtra(PlaybackService.EXTRA_SURAH_NAME, surahTransliteration);
        if (PlaybackService.ACTION_PLAY_SURAH.equals(action)
                || PlaybackService.ACTION_PLAY_SINGLE.equals(action)
                || PlaybackService.ACTION_RESUME.equals(action)) {
            ContextCompat.startForegroundService(this, intent);
        } else {
            startService(intent);
        }
    }

    private void toggleSurahPlayback() {
        boolean isThisSurah = PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0;
        if (isThisSurah && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
            sendPlaybackAction(PlaybackService.ACTION_PAUSE, surahId, PlaybackService.sVerseNumber);
        } else if (isThisSurah) {
            sendPlaybackAction(PlaybackService.ACTION_RESUME, surahId, PlaybackService.sVerseNumber);
        } else {
            LinearLayoutManager lm = (LinearLayoutManager) binding.recyclerViewVerses.getLayoutManager();
            int firstVisiblePos = lm != null ? lm.findFirstVisibleItemPosition() : 0;
            int startVerse = (firstVisiblePos >= 0 && firstVisiblePos < verses.size())
                    ? verses.get(firstVisiblePos).verseNumber
                    : 1;
            sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, startVerse);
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

        if (anyActive) {
            if (binding.cardPlaybackBar.getVisibility() != View.VISIBLE) {
                binding.cardPlaybackBar.animate().cancel();
                binding.cardPlaybackBar.setAlpha(0f);
                binding.cardPlaybackBar.setTranslationY(24f * getResources().getDisplayMetrics().density);
                binding.cardPlaybackBar.setVisibility(View.VISIBLE);
                binding.cardPlaybackBar.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(220)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
            }
            binding.btnPlaybackPlayPause.setIconResource(
                    PlaybackService.sIsPlaying ? R.drawable.ic_pause : R.drawable.ic_play_arrow);
            binding.progressPlaybackBuffering.setVisibility(
                    PlaybackService.sIsBuffering ? View.VISIBLE : View.GONE);
            updatePlaybackBarLabels(PlaybackService.sVerseNumber);
        } else {
            binding.progressPlaybackBuffering.setVisibility(View.GONE);
            if (binding.cardPlaybackBar.getVisibility() == View.VISIBLE) {
                binding.cardPlaybackBar.animate().cancel();
                binding.cardPlaybackBar.animate()
                        .alpha(0f)
                        .translationY(16f * getResources().getDisplayMetrics().density)
                        .setDuration(160)
                        .withEndAction(() -> {
                            binding.cardPlaybackBar.setVisibility(View.GONE);
                            binding.cardPlaybackBar.setAlpha(1f);
                            binding.cardPlaybackBar.setTranslationY(0f);
                        })
                        .start();
            }
        }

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
        if (binding.cardPlaybackBar.getVisibility() == View.VISIBLE) {
            snackbar.setAnchorView(binding.cardPlaybackBar);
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

    private void setupPlaybackBarControls() {
        binding.cardPlaybackBar.setOnClickListener(v -> {
            Intent intent = new Intent(this, com.miqu.android.recitation.ui.player.PlayerActivity.class);
            int activeSurah = PlaybackService.sSurahId > 0 ? PlaybackService.sSurahId : surahId;
            int activeVerse = PlaybackService.sVerseNumber > 0 ? PlaybackService.sVerseNumber : 1;
            intent.putExtra(com.miqu.android.recitation.ui.player.PlayerActivity.EXTRA_SURAH_ID, activeSurah);
            intent.putExtra(com.miqu.android.recitation.ui.player.PlayerActivity.EXTRA_VERSE_NUMBER, activeVerse);
            startActivity(intent);
        });

        binding.btnPlaybackPlayPause.setOnClickListener(v -> {
            if (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering) {
                sendPlaybackAction(PlaybackService.ACTION_PAUSE, surahId, PlaybackService.sVerseNumber);
            } else {
                sendPlaybackAction(PlaybackService.ACTION_RESUME, surahId, PlaybackService.sVerseNumber);
            }
        });

        binding.btnPlaybackNext.setOnClickListener(v ->
                sendPlaybackAction(PlaybackService.ACTION_NEXT, surahId, PlaybackService.sVerseNumber));
        binding.btnPlaybackPrev.setOnClickListener(v ->
                sendPlaybackAction(PlaybackService.ACTION_PREV, surahId, PlaybackService.sVerseNumber));

        binding.btnPlaybackClose.setOnClickListener(v -> {
            sendPlaybackAction(PlaybackService.ACTION_STOP, surahId, PlaybackService.sVerseNumber);
            binding.cardPlaybackBar.setVisibility(View.GONE);
            adapter.setPlaybackState(null, false);
        });
    }

    private void updatePlaybackBarLabels(Integer verseNumber) {
        if (verseNumber != null && verseNumber > 0) {
            String activeSurahName = PlaybackService.sSurahName;
            if ((activeSurahName == null || activeSurahName.isEmpty())
                    && (PlaybackService.sSurahId == surahId || PlaybackService.sSurahId <= 0)) {
                activeSurahName = surahTransliteration;
            }
            if (activeSurahName != null && !activeSurahName.isEmpty()) {
                binding.textPlaybackVerse.setText("Ayah " + verseNumber + " • " + activeSurahName);
            } else {
                String labelSurah = PlaybackService.sSurahId > 0
                        ? String.valueOf(PlaybackService.sSurahId)
                        : String.valueOf(surahId);
                binding.textPlaybackVerse.setText("Ayah " + labelSurah + ":" + verseNumber);
            }
        }
        Reciter arabicReciter = ReciterCatalogRepository.findReciterById(
                this, userSettings.getReciterIdentifier());
        Reciter transReciter = ReciterCatalogRepository.findReciterById(
                this, userSettings.getTranslationReciterIdentifier());
        int mode = userSettings.getAudioRecitationMode();

        String label;
        if (PlaybackService.sIsBuffering) {
            label = "Buffering • " + arabicReciter.name;
        } else if (mode == QuranAudioPlayer.MODE_TRANSLATION_ONLY) {
            label = transReciter.name;
        } else if (mode == QuranAudioPlayer.MODE_BOTH) {
            label = PlaybackService.sIsTranslation
                    ? transReciter.name + " (Translation)"
                    : arabicReciter.name + " (Arabic)";
        } else {
            label = arabicReciter.name;
        }
        binding.textPlaybackReciter.setText(label);
    }

    private void showVerseActionsSheet(Verse verse) {
        if (isFinishing() || isDestroyed()) return;
        if (activeVerseSheet != null && activeVerseSheet.isShowing()) return;
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        activeVerseSheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeVerseSheet == dialog) activeVerseSheet = null;
        });
        View sheetView = getLayoutInflater().inflate(R.layout.bottom_sheet_verse_actions, null);
        dialog.setContentView(sheetView);

        TextView title = sheetView.findViewById(R.id.textSheetTitle);
        TextView subtitle = sheetView.findViewById(R.id.textSheetSubtitle);
        MaterialButton btnPlay = sheetView.findViewById(R.id.btnSheetPlay);
        MaterialButton btnCopy = sheetView.findViewById(R.id.btnSheetCopy);
        MaterialButton btnMorphology = sheetView.findViewById(R.id.btnSheetMorphology);
        MaterialButton btnTafsir = sheetView.findViewById(R.id.btnSheetTafsir);
        MaterialButton btnBookmark = sheetView.findViewById(R.id.btnSheetBookmark);
        MaterialButton btnAllTrans = sheetView.findViewById(R.id.btnSheetAllTranslations);
        MaterialButton btnShareToggle = sheetView.findViewById(R.id.btnSheetShareToggle);
        MaterialButton btnPlayOnwards = sheetView.findViewById(R.id.btnSheetPlayOnwards);
        LinearLayout layoutShare = sheetView.findViewById(R.id.layoutShareOptions);
        MaterialSwitch swRef = sheetView.findViewById(R.id.switchIncludeRef);
        MaterialSwitch swArabic = sheetView.findViewById(R.id.switchIncludeArabic);
        MaterialSwitch swTrans = sheetView.findViewById(R.id.switchIncludeTranslation);
        MaterialButton btnShareText = sheetView.findViewById(R.id.btnShareText);
        MaterialButton btnShareImage = sheetView.findViewById(R.id.btnShareImage);

        int effectiveTotal = totalVerses > 0 ? totalVerses : verses.size();
        String ayahLabel = effectiveTotal > 0
                ? "Ayah " + verse.verseNumber + "/" + effectiveTotal
                : "Ayah " + verse.verseNumber;
        String surahLabel = surahTransliteration.startsWith("Surah ")
                ? surahTransliteration
                : "Surah " + surahTransliteration;

        title.setText(ayahLabel);
        subtitle.setText(surahLabel + " " + verse.surahNumber + "/114");

        boolean isSameVerse = PlaybackService.sSurahId == surahId
                && PlaybackService.sVerseNumber == verse.verseNumber;
        if (isSameVerse && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
            btnPlay.setIconResource(R.drawable.ic_pause);
            btnPlay.setText("Pause Ayah");
        } else if (isSameVerse) {
            btnPlay.setIconResource(R.drawable.ic_play_arrow);
            btnPlay.setText("Resume Ayah");
        } else {
            btnPlay.setIconResource(R.drawable.ic_play_arrow);
            btnPlay.setText("Play Ayah");
        }

        btnPlay.setOnClickListener(v -> {
            dialog.dismiss();
            if (isSameVerse && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
                sendPlaybackAction(PlaybackService.ACTION_PAUSE, surahId, verse.verseNumber);
            } else if (isSameVerse) {
                sendPlaybackAction(PlaybackService.ACTION_RESUME, surahId, verse.verseNumber);
            } else {
                sendPlaybackAction(PlaybackService.ACTION_PLAY_SINGLE, surahId, verse.verseNumber);
            }
        });

        btnPlayOnwards.setText("From Ayah " + verse.verseNumber);
        btnPlayOnwards.setOnClickListener(v -> {
            dialog.dismiss();
            sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, verse.verseNumber);
        });

        String translationText = verse.getTranslation(userSettings.getTranslation());
        btnCopy.setOnClickListener(v -> {
            dialog.dismiss();
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            android.content.ClipData clip = android.content.ClipData.newPlainText(
                    "Ayah " + verse.surahNumber + ":" + verse.verseNumber,
                    verse.arabic + "\n\n" + translationText + "\n(" + verse.surahNumber + ":" + verse.verseNumber + ")"
            );
            clipboard.setPrimaryClip(clip);
            Toast.makeText(this, getString(R.string.verse_copied), Toast.LENGTH_SHORT).show();
        });

        btnMorphology.setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(this, MorphologyActivity.class);
            intent.putExtra(MorphologyActivity.EXTRA_SURAH, verse.surahNumber);
            intent.putExtra(MorphologyActivity.EXTRA_VERSE, verse.verseNumber);
            startActivity(intent);
        });

        btnTafsir.setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(this, TafsirActivity.class);
            intent.putExtra(TafsirActivity.EXTRA_SURAH, verse.surahNumber);
            intent.putExtra(TafsirActivity.EXTRA_VERSE, verse.verseNumber);
            intent.putExtra(TafsirActivity.EXTRA_GLOBAL_ID, verse.id);
            startActivity(intent);
        });

        FavoritesRepository favRepo = new FavoritesRepository(this);
        FavoriteVerse existingFav = favRepo.getFavorite(verse.surahNumber, verse.verseNumber);
        if (existingFav != null) {
            btnBookmark.setText(R.string.edit_note);
            btnBookmark.setIconResource(R.drawable.ic_favorite);
        }

        btnBookmark.setOnClickListener(v -> {
            dialog.dismiss();
            showFavoriteNoteDialog(verse, favRepo, existingFav);
        });

        btnAllTrans.setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(this, SingleVerseAllTranslationsActivity.class);
            intent.putExtra(SingleVerseAllTranslationsActivity.EXTRA_SURAH, verse.surahNumber);
            intent.putExtra(SingleVerseAllTranslationsActivity.EXTRA_VERSE, verse.verseNumber);
            startActivity(intent);
        });

        btnShareToggle.setOnClickListener(v -> layoutShare.setVisibility(
                layoutShare.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

        String reference = "Surah " + verse.surahNumber + " (" + surahTransliteration + "), Ayah " + verse.verseNumber;

        btnShareText.setOnClickListener(v -> {
            dialog.dismiss();
            StringBuilder sb = new StringBuilder();
            if (swRef.isChecked()) sb.append(reference).append("\n\n");
            if (swArabic.isChecked()) sb.append(verse.arabic).append("\n\n");
            if (swTrans.isChecked()) sb.append(translationText);
            Intent sendIntent = new Intent(Intent.ACTION_SEND);
            sendIntent.setType("text/plain");
            sendIntent.putExtra(Intent.EXTRA_TEXT, sb.toString().trim());
            startActivity(Intent.createChooser(sendIntent, getString(R.string.share_verse)));
        });

        btnShareImage.setOnClickListener(v -> {
            dialog.dismiss();
            Intent previewIntent = new Intent(this, VerseSharePreviewActivity.class);
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_REFERENCE, reference);
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_ARABIC, verse.arabic);
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_TRANSLATION, translationText);
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_INCLUDE_REF, swRef.isChecked());
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_INCLUDE_ARABIC, swArabic.isChecked());
            previewIntent.putExtra(VerseSharePreviewActivity.EXTRA_INCLUDE_TRANS, swTrans.isChecked());
            startActivity(previewIntent);
        });

        dialog.show();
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

    private void showFavoriteNoteDialog(Verse verse, FavoritesRepository favRepo, FavoriteVerse existing) {
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_text_input, null);
        TextInputLayout inputLayout = dialogView.findViewById(R.id.textInputLayout);
        TextInputEditText input = dialogView.findViewById(R.id.editText);
        inputLayout.setHint(R.string.note_hint);
        if (existing != null) {
            input.setText(existing.note);
            if (input.getText() != null) {
                input.setSelection(input.getText().length());
            }
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(existing != null ? R.string.edit_note : R.string.add_note)
                .setView(dialogView)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String note = input.getText() != null ? input.getText().toString().trim() : "";
                    String trans = verse.getTranslation(userSettings.getTranslation());
                    favRepo.saveFavorite(new FavoriteVerse(
                            verse.surahNumber,
                            surahTransliteration,
                            verse.verseNumber,
                            verse.arabic,
                            trans,
                            note,
                            System.currentTimeMillis()));
                    Toast.makeText(this, R.string.favorite_saved, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(android.R.string.cancel, null);

        if (existing != null) {
            builder.setNeutralButton(R.string.remove_favorite, (d, w) -> {
                favRepo.removeFavorite(verse.surahNumber, verse.verseNumber);
                Toast.makeText(this, R.string.favorite_removed, Toast.LENGTH_SHORT).show();
            });
        }
        builder.show();
    }

    private void shareVerseBitmap(Bitmap bitmap) {
        File cacheDir = new File(getCacheDir(), "images");
        cacheDir.mkdirs();
        File file = new File(cacheDir, "shared_verse.png");
        try (FileOutputStream fos = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.flush();
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType("image/png");
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.setClipData(ClipData.newUri(getContentResolver(), "Shared Verse", uri));
            startActivity(Intent.createChooser(intent, getString(R.string.share_verse)));
        } catch (IOException e) {
            Toast.makeText(this, "Failed to share image", Toast.LENGTH_SHORT).show();
        }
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
    protected void onSaveInstanceState(@androidx.annotation.NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (binding != null && !verses.isEmpty()) {
            LinearLayoutManager lm = (LinearLayoutManager) binding.recyclerViewVerses.getLayoutManager();
            int firstPos = lm != null ? lm.findFirstVisibleItemPosition() : 0;
            if (firstPos >= 0 && firstPos < verses.size()) {
                outState.putInt("saved_verse", verses.get(firstPos).verseNumber);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (binding != null && !verses.isEmpty()) {
            LinearLayoutManager lm = (LinearLayoutManager) binding.recyclerViewVerses.getLayoutManager();
            int firstPos = lm != null ? lm.findFirstVisibleItemPosition() : 0;
            int verseNum = (firstPos >= 0 && firstPos < verses.size()) ? verses.get(firstPos).verseNumber : 1;
            userSettings.setLastRead(surahId, verseNum, surahTransliteration);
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
        if (activeVerseSheet != null && activeVerseSheet.isShowing()) {
            activeVerseSheet.dismiss();
        }
        if (activeReaderSheet != null && activeReaderSheet.isShowing()) {
            activeReaderSheet.dismiss();
        }
    }
}
