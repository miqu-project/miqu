package com.miqu.android.recitation.ui.reader;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.recitation.data.LexiconRepository;
import com.miqu.android.recitation.data.RootsDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.databinding.ActivityWordOccurrencesBinding;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.WordRoot;
import com.miqu.android.recitation.ui.lexicon.RootDetailActivity;
import com.miqu.android.recitation.util.FontHelper;

import java.util.List;

public class WordOccurrencesActivity extends AppCompatActivity {

    public static final String EXTRA_ARABIC_WORD = "extra_arabic_word";
    public static final String EXTRA_CURRENT_MEANING = "extra_current_meaning";
    public static final String EXTRA_ROOT = "extra_root";
    private static final int PAGE_SIZE = 40;

    private ActivityWordOccurrencesBinding binding;
    private ExactWordOccurrencesAdapter adapter;
    private RootsDatabaseHelper rootsDbHelper;
    private SurahRepository surahRepo;

    private int currentOffset = 0;
    private int totalCount = 0;
    private boolean isLoading = false;
    private boolean hasMore = true;
    private String wordRoot;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityWordOccurrencesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        String arabicExtra = getIntent().getStringExtra(EXTRA_ARABIC_WORD);
        String arabicWord = arabicExtra != null ? arabicExtra : "";
        String rootExtra = getIntent().getStringExtra(EXTRA_ROOT);
        wordRoot = rootExtra != null ? rootExtra.trim() : null;

        binding.textToolbarTitle.setText(arabicWord);
        binding.textToolbarTitle.setTypeface(FontHelper.getArabicTypeface(this));
        binding.textWordRootLabel.setTypeface(FontHelper.getArabicTypeface(this));

        rootsDbHelper = RootsDatabaseHelper.getInstance(this);
        surahRepo = new SurahRepository(this);

        adapter = new ExactWordOccurrencesAdapter(surahRepo, occurrence -> {
            Surah surah = surahRepo.getSurahById(occurrence.surah);
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, occurrence.surah);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, surah != null ? surah.name : "");
            intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION,
                    surah != null ? surah.transliteration : "Surah " + occurrence.surah);
            intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, surah != null ? surah.totalVerses : 0);
            intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, occurrence.verse);
            startActivity(intent);
        });

        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        binding.recyclerViewWordOccurrences.setLayoutManager(layoutManager);
        binding.recyclerViewWordOccurrences.setAdapter(adapter);

        binding.recyclerViewWordOccurrences.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                if (dy <= 0) return;
                int visibleItemCount = layoutManager.getChildCount();
                int totalItemCount = layoutManager.getItemCount();
                int firstVisibleItemPosition = layoutManager.findFirstVisibleItemPosition();

                if (!isLoading && hasMore && (visibleItemCount + firstVisibleItemPosition >= totalItemCount - 8)) {
                    loadNextPage(arabicWord);
                }
            }
        });

        loadNextPage(arabicWord);
    }

    private void loadNextPage(String arabicWord) {
        if (isLoading || !hasMore) return;
        isLoading = true;
        binding.progressLoadingMore.setVisibility(currentOffset > 0 ? View.VISIBLE : View.GONE);

        final int offsetSnapshot = currentOffset;
        new Thread(() -> {
            if (offsetSnapshot == 0) {
                totalCount = rootsDbHelper.getExactWordOccurrenceCount(arabicWord);
            }
            List<WordRoot> page = rootsDbHelper.getExactWordOccurrences(arabicWord, PAGE_SIZE, offsetSnapshot);

            if (wordRoot == null || wordRoot.trim().isEmpty()) {
                for (WordRoot wr : page) {
                    if (wr.root != null && !wr.root.trim().isEmpty()) {
                        wordRoot = wr.root.trim();
                        break;
                    }
                }
            }

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;

                if (offsetSnapshot == 0) {
                    binding.textExactWordSubtitle.setText(
                            "This exact form appears " + totalCount + (totalCount == 1 ? " time" : " times")
                                    + " with the following contextual "
                                    + (totalCount == 1 ? "meaning:" : "meanings:"));
                    adapter.submitList(page);

                    if (wordRoot != null && !wordRoot.trim().isEmpty()) {
                        binding.layoutWordRootRow.setVisibility(View.VISIBLE);
                        binding.textWordRootLabel.setText(wordRoot + "  ›");
                        binding.cardWordRootLink.setOnClickListener(v -> {
                            Intent rootIntent = new Intent(this, RootDetailActivity.class);
                            rootIntent.putExtra(RootDetailActivity.EXTRA_ROOT, wordRoot);
                            RootEntry entry = new LexiconRepository(WordOccurrencesActivity.this).getRootEntry(wordRoot);
                            rootIntent.putExtra(RootDetailActivity.EXTRA_DEFINITION,
                                    entry != null ? entry.definition : "");
                            startActivity(rootIntent);
                        });
                    } else {
                        binding.layoutWordRootRow.setVisibility(View.GONE);
                    }
                } else {
                    adapter.appendList(page);
                }

                currentOffset += page.size();
                hasMore = page.size() >= PAGE_SIZE && currentOffset < totalCount;
                isLoading = false;
                binding.progressLoadingMore.setVisibility(View.GONE);
            });
        }, "word-occurrences-page-" + offsetSnapshot).start();
    }
}
