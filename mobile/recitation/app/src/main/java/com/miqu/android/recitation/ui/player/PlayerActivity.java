package com.miqu.android.recitation.ui.player;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.PlaybackService;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.ActivityPlayerBinding;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.ui.reader.ReaderActivity;
import com.miqu.android.recitation.ui.settings.SettingsActivity;
import com.miqu.android.recitation.util.FontHelper;
import com.miqu.android.recitation.util.QuranAudioPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_SURAH_ID = "extra_surah_id";
    public static final String EXTRA_VERSE_NUMBER = "extra_verse_number";
    public static final String EXTRA_AUTO_PLAY = "extra_auto_play";
    public static final String EXTRA_MEMORISE_MODE = "extra_memorise_mode";
    public static final String EXTRA_MEM_START_SURAH = "extra_mem_start_surah";
    public static final String EXTRA_MEM_START_VERSE = "extra_mem_start_verse";
    public static final String EXTRA_MEM_END_SURAH = "extra_mem_end_surah";
    public static final String EXTRA_MEM_END_VERSE = "extra_mem_end_verse";
    public static final String EXTRA_MEM_INTERACTIVE = "extra_mem_interactive";

    private ActivityPlayerBinding binding;
    private UserSettings userSettings;
    private SurahRepository surahRepo;
    private QuranDatabaseHelper quranDbHelper;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private int surahId = 1;
    private int currentVerseNumber = 1;
    private String surahName = "Al-Fatihah";
    private Surah currentSurah;
    private List<Verse> verses = new ArrayList<>();
    private int loadGeneration = 0;
    private int pendingSwitchSurahId = -1;
    private boolean memoriseLaunchPending = false;
    private boolean deckVisible = true;
    private BottomSheetDialog activeSurahSheet;
    private androidx.appcompat.app.AlertDialog activeJumpDialog;

    private final BroadcastReceiver playbackReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (isFinishing() || isDestroyed() || intent == null) return;
            if (!PlaybackService.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            String err = intent.getStringExtra(PlaybackService.EXTRA_ERROR);
            if (err != null && !err.isEmpty()) {
                Toast.makeText(PlayerActivity.this, err, Toast.LENGTH_SHORT).show();
            }
            if (intent.getBooleanExtra(PlaybackService.EXTRA_MEMORISE_COMPLETED, false)) {
                memoriseLaunchPending = false;
                Toast.makeText(PlayerActivity.this, "Sabaq Yaad session completed!", Toast.LENGTH_LONG).show();
            }
            if (intent.hasExtra(PlaybackService.EXTRA_MEMORISE_ACTIVE)
                    && intent.getBooleanExtra(PlaybackService.EXTRA_MEMORISE_ACTIVE, false)) {
                memoriseLaunchPending = false;
            }
            int serviceSurah = intent.getIntExtra(PlaybackService.EXTRA_SURAH_ID, PlaybackService.sSurahId);
            if (pendingSwitchSurahId > 0) {
                if (serviceSurah == pendingSwitchSurahId) {
                    pendingSwitchSurahId = -1;
                    syncPlaybackUi();
                }
                return;
            }
            if (serviceSurah > 0 && serviceSurah != surahId) {
                loadSurah(serviceSurah, Math.max(1, PlaybackService.sVerseNumber), false);
            } else {
                syncPlaybackUi();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityPlayerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        userSettings = new UserSettings(this);
        surahRepo = new SurahRepository(this);
        quranDbHelper = QuranDatabaseHelper.getInstance(this);

        applyWindowInsets();
        setupTransportControls();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        int initialSurah = getIntent().getIntExtra(EXTRA_SURAH_ID, -1);
        int initialVerse = getIntent().getIntExtra(EXTRA_VERSE_NUMBER, -1);
        boolean autoPlay = getIntent().getBooleanExtra(EXTRA_AUTO_PLAY, false);
        boolean memoriseRequested = getIntent().getBooleanExtra(EXTRA_MEMORISE_MODE, false);

        if (initialSurah <= 0) {
            initialSurah = PlaybackService.sSurahId > 0 ? PlaybackService.sSurahId : 1;
        }
        if (initialVerse <= 0) {
            initialVerse = (PlaybackService.sSurahId == initialSurah && PlaybackService.sVerseNumber > 0)
                    ? PlaybackService.sVerseNumber
                    : 1;
        }

        if (memoriseRequested) {
            int memStartSurah = getIntent().getIntExtra(EXTRA_MEM_START_SURAH, initialSurah);
            int memStartVerse = getIntent().getIntExtra(EXTRA_MEM_START_VERSE, initialVerse);
            int memEndSurah = getIntent().getIntExtra(EXTRA_MEM_END_SURAH, memStartSurah);
            int memEndVerse = getIntent().getIntExtra(EXTRA_MEM_END_VERSE, memStartVerse);
            boolean interactive = getIntent().getBooleanExtra(EXTRA_MEM_INTERACTIVE, true);
            memoriseLaunchPending = true;
            loadSurah(memStartSurah, memStartVerse, false);
            sendStartMemorise(memStartSurah, memStartVerse, memEndSurah, memEndVerse, interactive);
        } else {
            memoriseLaunchPending = false;
            loadSurah(initialSurah, initialVerse, autoPlay);
        }
    }

    private void applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.verseScrollView, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.playerControlDeck, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(
                    v.getPaddingLeft(),
                    v.getPaddingTop(),
                    v.getPaddingRight(),
                    navBars.bottom + dpToPx(24));
            return insets;
        });
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    private void openInReader() {
        Intent intent = new Intent(this, ReaderActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, surahId);
        intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, surahName);
        if (currentSurah != null) {
            intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, currentSurah.name);
            intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, currentSurah.totalVerses);
        }
        intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, currentVerseNumber);
        startActivity(intent);
    }

    private void setupTransportControls() {
        binding.btnFullPlayPause.setOnClickListener(v -> {
            pendingSwitchSurahId = -1;
            if (PlaybackService.sMemoriseActive) {
                boolean activeNow = PlaybackService.sIsPlaying
                        || PlaybackService.sIsBuffering
                        || (PlaybackService.sMemoriseWaitActive && !PlaybackService.sMemorisePaused);
                if (activeNow) {
                    sendPlaybackAction(PlaybackService.ACTION_PAUSE, surahId, currentVerseNumber);
                } else {
                    sendPlaybackAction(PlaybackService.ACTION_RESUME, surahId, currentVerseNumber);
                }
                return;
            }
            boolean sameSurah = PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0;
            if (sameSurah && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
                sendPlaybackAction(PlaybackService.ACTION_PAUSE, surahId, currentVerseNumber);
            } else if (sameSurah) {
                sendPlaybackAction(PlaybackService.ACTION_RESUME, surahId, currentVerseNumber);
            } else {
                sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, currentVerseNumber);
            }
        });

        binding.btnNextVerse.setOnClickListener(v -> {
            if (PlaybackService.sMemoriseActive) {
                sendPlaybackAction(PlaybackService.ACTION_NEXT, surahId, currentVerseNumber);
            } else if (PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0) {
                sendPlaybackAction(PlaybackService.ACTION_NEXT, surahId, currentVerseNumber);
            } else if (!verses.isEmpty()) {
                int next = Math.min(verses.size(), currentVerseNumber + 1);
                currentVerseNumber = next;
                sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, next);
            }
        });
        binding.btnPrevVerse.setOnClickListener(v -> {
            if (PlaybackService.sMemoriseActive) {
                sendPlaybackAction(PlaybackService.ACTION_PREV, surahId, currentVerseNumber);
            } else if (PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0) {
                sendPlaybackAction(PlaybackService.ACTION_PREV, surahId, currentVerseNumber);
            } else if (!verses.isEmpty()) {
                int prev = Math.max(1, currentVerseNumber - 1);
                currentVerseNumber = prev;
                sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, prev);
            }
        });
        binding.btnNextSurah.setOnClickListener(v -> {
            int next = surahId < 114 ? surahId + 1 : 1;
            loadSurah(next, 1, true);
        });
        binding.btnPrevSurah.setOnClickListener(v -> {
            int prev = surahId > 1 ? surahId - 1 : 114;
            loadSurah(prev, 1, true);
        });
        binding.textAyahProgress.setOnClickListener(v -> showJumpToAyahDialog());
        binding.surahTitleRow.setOnClickListener(v -> showSurahQueueSheet());
        binding.textFullSurahName.setOnClickListener(v -> showSurahQueueSheet());
        binding.btnDeckSurahList.setOnClickListener(v -> showSurahQueueSheet());
        binding.btnDeckOpenReader.setOnClickListener(v -> openInReader());
        binding.btnDeckSettings.setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        binding.btnToggleDeck.setOnClickListener(v -> toggleDeckVisibility());
        binding.versesContainer.setOnClickListener(v -> toggleDeckVisibility());
        binding.textFullReciter.setSelected(true);
    }

    private void toggleDeckVisibility() {
        View deck = binding.playerControlDeck;
        deck.animate().cancel();
        if (deckVisible) {
            deckVisible = false;
            float hideDist = deck.getHeight() > 0 ? deck.getHeight() : dpToPx(240);
            deck.animate()
                    .translationY(hideDist)
                    .alpha(0f)
                    .setInterpolator(new AccelerateInterpolator())
                    .setDuration(240)
                    .withEndAction(() -> {
                        deck.setVisibility(View.GONE);
                        deck.setTranslationY(0f);
                        deck.setAlpha(1f);
                    })
                    .start();
        } else {
            deckVisible = true;
            if (deck.getVisibility() != View.VISIBLE) {
                deck.setVisibility(View.VISIBLE);
                deck.setAlpha(0f);
                deck.setTranslationY(deck.getHeight() > 0 ? deck.getHeight() : dpToPx(240));
            }
            deck.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setInterpolator(new DecelerateInterpolator())
                    .setDuration(240)
                    .start();
        }
    }

    private void showSurahQueueSheet() {
        if (isFinishing() || isDestroyed()) return;
        if (activeSurahSheet != null && activeSurahSheet.isShowing()) return;
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        activeSurahSheet = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeSurahSheet == dialog) activeSurahSheet = null;
        });
        View sheetView = getLayoutInflater().inflate(R.layout.bottom_sheet_surah_playlist, null);

        TextView subtitleView = sheetView.findViewById(R.id.textPlaylistSubtitle);
        MaterialButton btnJumpCurrent = sheetView.findViewById(R.id.btnJumpCurrentSurah);
        TextInputEditText searchInput = sheetView.findViewById(R.id.editSearchSurah);
        RecyclerView recycler = sheetView.findViewById(R.id.recyclerSurahPlaylist);
        TextView emptyView = sheetView.findViewById(R.id.textEmptySurahSearch);

        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        recycler.setLayoutManager(layoutManager);

        List<Surah> allSurahs = surahRepo.getSurahs();
        List<Surah> filtered = new ArrayList<>(allSurahs);
        subtitleView.setText(allSurahs.size() + " Surahs • " + surahName);

        int colorSurfaceLow = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerLow, 0);
        int colorOutlineVariant = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant, 0);
        int colorPrimaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimaryContainer, 0);
        int colorOnPrimaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimaryContainer, 0);
        int colorPrimary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, 0);
        int colorOnPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary, 0);
        int colorSecondaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer, 0);
        int colorOnSecondaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer, 0);
        int colorOnSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0);
        int colorOnSurfaceVariant = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant, 0);

        RecyclerView.Adapter<RecyclerView.ViewHolder> queueAdapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View item = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_surah_playlist, parent, false);
                return new RecyclerView.ViewHolder(item) {};
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                Surah s = filtered.get(position);
                MaterialCardView cardRow = holder.itemView.findViewById(R.id.cardSurahRow);
                MaterialCardView cardNum = holder.itemView.findViewById(R.id.cardSurahNumber);
                TextView textNum = holder.itemView.findViewById(R.id.textSurahNumber);
                TextView textTranslit = holder.itemView.findViewById(R.id.textSurahTransliteration);
                View badgePlaying = holder.itemView.findViewById(R.id.badgePlaying);
                TextView textMeta = holder.itemView.findViewById(R.id.textSurahMeta);
                TextView textArabic = holder.itemView.findViewById(R.id.textSurahArabic);

                boolean active = s.id == surahId;
                textNum.setText(String.valueOf(s.id));
                textTranslit.setText(s.transliteration);
                String meaning = (s.english != null && !s.english.isEmpty()) ? s.english : s.type;
                textMeta.setText(meaning + " • " + s.totalVerses + " Ayahs");
                textArabic.setText(s.name);
                badgePlaying.setVisibility(active ? View.VISIBLE : View.GONE);

                if (active) {
                    cardRow.setCardBackgroundColor(colorPrimaryContainer);
                    cardRow.setStrokeColor(colorPrimary);
                    cardNum.setCardBackgroundColor(colorPrimary);
                    textNum.setTextColor(colorOnPrimary);
                    textTranslit.setTextColor(colorOnPrimaryContainer);
                    textMeta.setTextColor(colorOnPrimaryContainer);
                    textArabic.setTextColor(colorOnPrimaryContainer);
                } else {
                    cardRow.setCardBackgroundColor(colorSurfaceLow);
                    cardRow.setStrokeColor(colorOutlineVariant);
                    cardNum.setCardBackgroundColor(colorSecondaryContainer);
                    textNum.setTextColor(colorOnSecondaryContainer);
                    textTranslit.setTextColor(colorOnSurface);
                    textMeta.setTextColor(colorOnSurfaceVariant);
                    textArabic.setTextColor(colorOnSurface);
                }

                cardRow.setOnClickListener(v -> {
                    dialog.dismiss();
                    loadSurah(s.id, 1, true);
                });
            }

            @Override
            public int getItemCount() {
                return filtered.size();
            }
        };
        recycler.setAdapter(queueAdapter);

        int activeIndex = findSurahIndex(filtered, surahId);
        if (activeIndex >= 0) {
            layoutManager.scrollToPositionWithOffset(activeIndex, dpToPx(80));
        }

        btnJumpCurrent.setOnClickListener(v -> {
            if (searchInput.getText() != null && searchInput.getText().length() > 0) {
                searchInput.setText("");
            }
            int idx = findSurahIndex(filtered, surahId);
            if (idx >= 0) {
                recycler.smoothScrollToPosition(idx);
            }
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                filtered.clear();
                for (Surah item : allSurahs) {
                    if (q.isEmpty()
                            || String.valueOf(item.id).contains(q)
                            || item.transliteration.toLowerCase(Locale.ROOT).contains(q)
                            || (item.english != null && item.english.toLowerCase(Locale.ROOT).contains(q))
                            || item.name.contains(q)) {
                        filtered.add(item);
                    }
                }
                queueAdapter.notifyDataSetChanged();
                emptyView.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        dialog.setContentView(sheetView);
        dialog.getBehavior().setSkipCollapsed(true);
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
        dialog.show();
    }

    private static int findSurahIndex(List<Surah> list, int targetSurahId) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == targetSurahId) {
                return i;
            }
        }
        return -1;
    }

    private void showJumpToAyahDialog() {
        if (isFinishing() || isDestroyed() || verses.isEmpty()) return;
        if (activeJumpDialog != null && activeJumpDialog.isShowing()) return;
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_text_input, null);
        TextInputLayout inputLayout = dialogView.findViewById(R.id.textInputLayout);
        TextInputEditText input = dialogView.findViewById(R.id.editText);
        inputLayout.setHint("1 - " + verses.size());
        input.setInputType(InputType.TYPE_CLASS_NUMBER);

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.jump_to_ayah)
                .setView(dialogView)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String raw = input.getText() != null ? input.getText().toString().trim() : "";
                    if (raw.isEmpty()) return;
                    try {
                        int target = Integer.parseInt(raw);
                        if (target >= 1 && target <= verses.size()) {
                            currentVerseNumber = target;
                            sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, target);
                        } else {
                            Toast.makeText(this, "Ayah " + target + " out of range", Toast.LENGTH_SHORT).show();
                        }
                    } catch (NumberFormatException ignored) {
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        activeJumpDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeJumpDialog == dialog) activeJumpDialog = null;
        });
        dialog.show();
    }

    private void loadSurah(int targetSurahId, int targetVerseNumber, boolean autoPlay) {
        if (autoPlay) {
            memoriseLaunchPending = false;
        }
        final int gen = ++loadGeneration;
        this.surahId = targetSurahId;
        this.currentVerseNumber = Math.max(1, targetVerseNumber);
        this.pendingSwitchSurahId = autoPlay ? targetSurahId : -1;
        this.currentSurah = surahRepo.getSurahById(targetSurahId);
        this.surahName = currentSurah != null ? currentSurah.transliteration : ("Surah " + targetSurahId);
        this.verses = new ArrayList<>();

        binding.textFullSurahName.setText(targetSurahId + ". " + surahName);

        executor.execute(() -> {
            List<Verse> loaded = quranDbHelper.getVersesForSurah(targetSurahId);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || gen != loadGeneration) return;
                verses = loaded;
                syncPlaybackUi();
                if (autoPlay) {
                    sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, currentVerseNumber);
                }
            });
        });
    }

    private void syncPlaybackUi() {
        if (PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0) {
            currentVerseNumber = PlaybackService.sVerseNumber;
        }
        boolean memoriseActive = PlaybackService.sMemoriseActive;
        boolean memoriseWaitActive = memoriseActive && PlaybackService.sMemoriseWaitActive;
        boolean memorisePaused = memoriseActive && PlaybackService.sMemorisePaused;

        boolean isPlayingHere = memoriseActive
                ? (PlaybackService.sIsPlaying || (memoriseWaitActive && !memorisePaused))
                : (PlaybackService.sSurahId == surahId && PlaybackService.sIsPlaying);
        boolean isBufferingHere = PlaybackService.sSurahId == surahId && PlaybackService.sIsBuffering;

        binding.btnFullPlayPause.setImageResource(isPlayingHere ? R.drawable.ic_pause : R.drawable.ic_play_arrow);
        binding.progressBuffering.setVisibility(isBufferingHere ? View.VISIBLE : View.GONE);

        String reciterLabel = buildReciterLabel();
        String statusLabel = isBufferingHere ? ("Buffering • " + reciterLabel) : reciterLabel;
        int total = Math.max(verses.size(), 1);
        binding.textFullReciter.setText(statusLabel);
        binding.textAyahProgress.setText("Ayah " + currentVerseNumber + " of " + total);

        if (memoriseActive) {
            binding.cardMemoriseBanner.setVisibility(View.VISIBLE);
            binding.textMemoriseStatus.setText(PlaybackService.sMemoriseStatus);
            if (memoriseWaitActive && PlaybackService.sMemoriseWaitTotalMs > 0) {
                long remMs = Math.max(0L, PlaybackService.sMemoriseWaitRemainingMs);
                long totalMs = Math.max(1L, PlaybackService.sMemoriseWaitTotalMs);
                String secText = String.format(Locale.US, "%.1fs", remMs / 1000.0);
                binding.textMemoriseCountdown.setText(memorisePaused ? ("Paused • " + secText) : secText);
                binding.textMemoriseCountdown.setVisibility(View.VISIBLE);
                binding.progressSurah.setMax((int) Math.min(Integer.MAX_VALUE, totalMs));
                binding.progressSurah.setProgress((int) Math.min(totalMs, totalMs - remMs), false);
            } else {
                binding.textMemoriseCountdown.setVisibility(View.GONE);
                int sessTotal = Math.max(1, PlaybackService.sMemoriseTotalVerses);
                int sessPos = Math.max(1, Math.min(sessTotal, PlaybackService.sMemoriseGlobalPos));
                binding.progressSurah.setMax(sessTotal);
                binding.progressSurah.setProgress(sessPos, true);
            }
        } else {
            binding.cardMemoriseBanner.setVisibility(View.GONE);
            binding.textMemoriseCountdown.setVisibility(View.GONE);
            binding.progressSurah.setMax(total);
            binding.progressSurah.setProgress(Math.min(currentVerseNumber, total), true);
        }

        Verse activeVerse = findVerse(currentVerseNumber);
        if (activeVerse != null) {
            boolean arabicOnlyForMemorise = memoriseActive || memoriseLaunchPending;
            boolean showArabic = arabicOnlyForMemorise || userSettings.isShowArabic();
            boolean showTranslation = !arabicOnlyForMemorise && userSettings.isShowTranslation();
            binding.textFullArabic.setVisibility(showArabic ? View.VISIBLE : View.GONE);
            binding.textFullTranslation.setVisibility(showTranslation ? View.VISIBLE : View.GONE);
            if (showArabic) {
                Typeface arabicTf = FontHelper.getArabicTypeface(this);
                if (arabicTf != null) binding.textFullArabic.setTypeface(arabicTf);
                binding.textFullArabic.setText(activeVerse.arabic);
            }
            if (showTranslation) {
                Typeface transTf = FontHelper.getTranslationTypeface(this, userSettings);
                if (transTf != null) binding.textFullTranslation.setTypeface(transTf);
                binding.textFullTranslation.setText(activeVerse.getTranslation(userSettings.getTranslation()));
            }
        }
    }

    private Verse findVerse(int verseNum) {
        for (Verse v : verses) {
            if (v.verseNumber == verseNum) return v;
        }
        return verses.isEmpty() ? null : verses.get(0);
    }

    private String buildReciterLabel() {
        Reciter arabicReciter = ReciterCatalogRepository.findReciterById(this, userSettings.getReciterIdentifier());
        if (PlaybackService.sMemoriseActive) {
            return arabicReciter.name;
        }
        Reciter transReciter = ReciterCatalogRepository.findReciterById(this, userSettings.getTranslationReciterIdentifier());
        int mode = userSettings.getAudioRecitationMode();
        if (mode == QuranAudioPlayer.MODE_TRANSLATION_ONLY) {
            return transReciter.name + " (Translation)";
        } else if (mode == QuranAudioPlayer.MODE_BOTH) {
            return PlaybackService.sIsTranslation
                    ? transReciter.name + " (Translation)"
                    : arabicReciter.name + " (Arabic)";
        }
        return arabicReciter.name;
    }

    private void sendStartMemorise(
            int startSurah,
            int startVerse,
            int endSurah,
            int endVerse,
            boolean interactive) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(PlaybackService.ACTION_START_MEMORISE);
        intent.putExtra(PlaybackService.EXTRA_MEM_START_SURAH, startSurah);
        intent.putExtra(PlaybackService.EXTRA_MEM_START_VERSE, startVerse);
        intent.putExtra(PlaybackService.EXTRA_MEM_END_SURAH, endSurah);
        intent.putExtra(PlaybackService.EXTRA_MEM_END_VERSE, endVerse);
        intent.putExtra(PlaybackService.EXTRA_MEM_INTERACTIVE, interactive);
        ContextCompat.startForegroundService(this, intent);
    }

    private void sendPlaybackAction(String action, int sId, int vNum) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(action);
        intent.putExtra(PlaybackService.EXTRA_SURAH_ID, sId);
        intent.putExtra(PlaybackService.EXTRA_VERSE_NUMBER, vNum);
        intent.putExtra(PlaybackService.EXTRA_SURAH_NAME, surahName);
        if (PlaybackService.ACTION_PLAY_SURAH.equals(action)
                || PlaybackService.ACTION_PLAY_SINGLE.equals(action)
                || PlaybackService.ACTION_RESUME.equals(action)) {
            ContextCompat.startForegroundService(this, intent);
        } else {
            startService(intent);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        boolean memoriseRequested = intent.getBooleanExtra(EXTRA_MEMORISE_MODE, false);
        if (memoriseRequested) {
            int memStartSurah = intent.getIntExtra(EXTRA_MEM_START_SURAH, 1);
            int memStartVerse = intent.getIntExtra(EXTRA_MEM_START_VERSE, 1);
            int memEndSurah = intent.getIntExtra(EXTRA_MEM_END_SURAH, memStartSurah);
            int memEndVerse = intent.getIntExtra(EXTRA_MEM_END_VERSE, memStartVerse);
            boolean interactive = intent.getBooleanExtra(EXTRA_MEM_INTERACTIVE, true);
            memoriseLaunchPending = true;
            loadSurah(memStartSurah, memStartVerse, false);
            sendStartMemorise(memStartSurah, memStartVerse, memEndSurah, memEndVerse, interactive);
            return;
        }
        memoriseLaunchPending = false;
        int targetSurah = intent.getIntExtra(EXTRA_SURAH_ID, -1);
        int targetVerse = intent.getIntExtra(EXTRA_VERSE_NUMBER, -1);
        boolean autoPlay = intent.getBooleanExtra(EXTRA_AUTO_PLAY, false);

        if (targetSurah <= 0 && PlaybackService.sSurahId > 0) {
            targetSurah = PlaybackService.sSurahId;
        }
        if (targetVerse <= 0 && PlaybackService.sSurahId == targetSurah && PlaybackService.sVerseNumber > 0) {
            targetVerse = PlaybackService.sVerseNumber;
        }

        if (targetSurah > 0 && targetSurah != surahId) {
            loadSurah(targetSurah, Math.max(1, targetVerse), autoPlay);
        } else {
            if (targetVerse > 0) {
                currentVerseNumber = targetVerse;
            }
            if (autoPlay) {
                sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, currentVerseNumber);
            }
            syncPlaybackUi();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(PlaybackService.ACTION_STATE_CHANGED);
        ContextCompat.registerReceiver(this, playbackReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        if (PlaybackService.sSurahId > 0 && PlaybackService.sSurahId != surahId
                && (PlaybackService.sIsPlaying || PlaybackService.sIsBuffering)) {
            loadSurah(PlaybackService.sSurahId, Math.max(1, PlaybackService.sVerseNumber), false);
        } else {
            syncPlaybackUi();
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

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (activeSurahSheet != null && activeSurahSheet.isShowing()) {
            activeSurahSheet.dismiss();
        }
        if (activeJumpDialog != null && activeJumpDialog.isShowing()) {
            activeJumpDialog.dismiss();
        }
        executor.shutdownNow();
    }
}
