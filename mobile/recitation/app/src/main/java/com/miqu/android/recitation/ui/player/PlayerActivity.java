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

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.audio.PlaybackService;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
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

    private final BroadcastReceiver playbackReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!PlaybackService.ACTION_STATE_CHANGED.equals(intent.getAction())) return;
            String err = intent.getStringExtra(PlaybackService.EXTRA_ERROR);
            if (err != null && !err.isEmpty()) {
                Toast.makeText(PlayerActivity.this, err, Toast.LENGTH_SHORT).show();
            }
            int serviceSurah = PlaybackService.sSurahId;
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

        if (initialSurah <= 0) {
            initialSurah = PlaybackService.sSurahId > 0 ? PlaybackService.sSurahId : 1;
        }
        if (initialVerse <= 0) {
            initialVerse = (PlaybackService.sSurahId == initialSurah && PlaybackService.sVerseNumber > 0)
                    ? PlaybackService.sVerseNumber
                    : 1;
        }

        loadSurah(initialSurah, initialVerse, autoPlay);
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
            boolean sameSurah = PlaybackService.sSurahId == surahId && PlaybackService.sVerseNumber > 0;
            if (sameSurah && PlaybackService.sIsPlaying) {
                sendPlaybackAction(PlaybackService.ACTION_PAUSE, surahId, currentVerseNumber);
            } else if (sameSurah) {
                sendPlaybackAction(PlaybackService.ACTION_RESUME, surahId, currentVerseNumber);
            } else {
                sendPlaybackAction(PlaybackService.ACTION_PLAY_SURAH, surahId, currentVerseNumber);
            }
        });

        binding.btnNextVerse.setOnClickListener(v ->
                sendPlaybackAction(PlaybackService.ACTION_NEXT, surahId, currentVerseNumber));
        binding.btnPrevVerse.setOnClickListener(v ->
                sendPlaybackAction(PlaybackService.ACTION_PREV, surahId, currentVerseNumber));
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
        if (deck.getVisibility() == View.VISIBLE) {
            deck.animate()
                    .translationY(deck.getHeight())
                    .alpha(0f)
                    .setInterpolator(new AccelerateInterpolator())
                    .setDuration(240)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            deck.setVisibility(View.GONE);
                            deck.setTranslationY(0f);
                            deck.setAlpha(1f);
                        }
                    });
        } else {
            deck.setVisibility(View.VISIBLE);
            deck.setAlpha(0f);
            deck.setTranslationY(deck.getHeight());
            deck.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setInterpolator(new DecelerateInterpolator())
                    .setDuration(240)
                    .setListener(null);
        }
    }

    private void showSurahQueueSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dpToPx(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Surah Playlist");
        title.setTextSize(18f);
        title.setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface, 0));
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        TextInputLayout searchLayout = new TextInputLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dpToPx(12);
        searchLayout.setLayoutParams(lp);
        searchLayout.setHint("Search Surah...");
        TextInputEditText searchInput = new TextInputEditText(searchLayout.getContext());
        searchLayout.addView(searchInput);
        root.addView(searchLayout);

        RecyclerView recycler = new RecyclerView(this);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dpToPx(420));
        rlp.topMargin = dpToPx(8);
        recycler.setLayoutParams(rlp);
        recycler.setLayoutManager(new LinearLayoutManager(this));

        List<Surah> allSurahs = surahRepo.getSurahs();
        List<Surah> filtered = new ArrayList<>(allSurahs);
        RecyclerView.Adapter<RecyclerView.ViewHolder> queueAdapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                View item = LayoutInflater.from(parent.getContext())
                        .inflate(android.R.layout.simple_list_item_2, parent, false);
                return new RecyclerView.ViewHolder(item) {};
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                Surah s = filtered.get(position);
                TextView t1 = holder.itemView.findViewById(android.R.id.text1);
                TextView t2 = holder.itemView.findViewById(android.R.id.text2);
                boolean active = s.id == surahId;
                t1.setText(s.id + ". " + s.transliteration + (active ? "  •  Playing" : ""));
                t1.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
                t2.setText(s.name + " • " + s.totalVerses + " Ayahs");
                holder.itemView.setOnClickListener(v -> {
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
        root.addView(recycler);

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
                            || item.name.contains(q)) {
                        filtered.add(item);
                    }
                }
                queueAdapter.notifyDataSetChanged();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        dialog.setContentView(root);
        dialog.show();
    }

    private void showJumpToAyahDialog() {
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_text_input, null);
        TextInputLayout inputLayout = dialogView.findViewById(R.id.textInputLayout);
        TextInputEditText input = dialogView.findViewById(R.id.editText);
        inputLayout.setHint("1 - " + verses.size());
        input.setInputType(InputType.TYPE_CLASS_NUMBER);

        new MaterialAlertDialogBuilder(this)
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
                .show();
    }

    private void loadSurah(int targetSurahId, int targetVerseNumber, boolean autoPlay) {
        this.surahId = targetSurahId;
        this.currentVerseNumber = Math.max(1, targetVerseNumber);
        this.currentSurah = surahRepo.getSurahById(targetSurahId);
        this.surahName = currentSurah != null ? currentSurah.transliteration : ("Surah " + targetSurahId);

        binding.textFullSurahName.setText(targetSurahId + ". " + surahName);

        executor.execute(() -> {
            List<Verse> loaded = quranDbHelper.getVersesForSurah(targetSurahId);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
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
        boolean isPlayingHere = PlaybackService.sSurahId == surahId && PlaybackService.sIsPlaying;
        boolean isBufferingHere = PlaybackService.sSurahId == surahId && PlaybackService.sIsBuffering;

        binding.btnFullPlayPause.setImageResource(isPlayingHere ? R.drawable.ic_pause : R.drawable.ic_play_arrow);
        binding.progressBuffering.setVisibility(isBufferingHere ? View.VISIBLE : View.GONE);

        String reciterLabel = buildReciterLabel();
        String statusLabel = isBufferingHere ? ("Buffering • " + reciterLabel) : reciterLabel;
        int total = Math.max(verses.size(), 1);
        binding.textFullReciter.setText(statusLabel);
        binding.textAyahProgress.setText("Ayah " + currentVerseNumber + " of " + total);
        binding.progressSurah.setMax(total);
        binding.progressSurah.setProgress(Math.min(currentVerseNumber, total), true);

        Verse activeVerse = findVerse(currentVerseNumber);
        if (activeVerse != null) {
            boolean showArabic = userSettings.isShowArabic();
            boolean showTranslation = userSettings.isShowTranslation();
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
        Reciter arabicReciter = Reciter.getArabicReciter(userSettings.getReciterIdentifier());
        Reciter transReciter = Reciter.getTranslationReciter(userSettings.getTranslationReciterIdentifier());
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

    private void sendPlaybackAction(String action, int sId, int vNum) {
        Intent intent = new Intent(this, PlaybackService.class);
        intent.setAction(action);
        intent.putExtra(PlaybackService.EXTRA_SURAH_ID, sId);
        intent.putExtra(PlaybackService.EXTRA_VERSE_NUMBER, vNum);
        intent.putExtra(PlaybackService.EXTRA_SURAH_NAME, surahName);
        ContextCompat.startForegroundService(this, intent);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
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
        executor.shutdownNow();
    }
}
