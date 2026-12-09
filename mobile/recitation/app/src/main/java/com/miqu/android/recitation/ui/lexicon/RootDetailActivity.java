package com.miqu.android.recitation.ui.lexicon;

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
import com.miqu.android.recitation.databinding.ActivityRootDetailBinding;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.ui.reader.ReaderActivity;

import java.util.List;

public class RootDetailActivity extends AppCompatActivity {

    public static final String EXTRA_ROOT = "extra_root";
    public static final String EXTRA_DEFINITION = "extra_definition";
    private static final int PAGE_SIZE = 40;

    private ActivityRootDetailBinding binding;
    private RootOccurrencesAdapter adapter;
    private RootsDatabaseHelper rootsDbHelper;
    private SurahRepository surahRepo;

    private int currentOffset = 0;
    private int totalCount = 0;
    private boolean isLoading = false;
    private boolean hasMore = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityRootDetailBinding.inflate(getLayoutInflater());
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

        String rootExtra = getIntent().getStringExtra(EXTRA_ROOT);
        String rootText = rootExtra != null ? rootExtra : "";
        String defExtra = getIntent().getStringExtra(EXTRA_DEFINITION);
        String definition = defExtra != null ? defExtra : "";
        if (definition.isEmpty()) {
            RootEntry lex = new LexiconRepository(this).getRootEntry(rootText);
            if (lex != null) definition = lex.definition;
        }
        String fullDefinition = definition.isEmpty() ? "Root form: " + rootText : definition;
        binding.toolbar.setTitle("Root: \u200E" + rootText);

        rootsDbHelper = RootsDatabaseHelper.getInstance(this);
        surahRepo = new SurahRepository(this);

        adapter = new RootOccurrencesAdapter(rootText, fullDefinition, wordRoot -> {
            Surah surah = surahRepo.getSurahById(wordRoot.surah);
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, wordRoot.surah);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, surah != null ? surah.name : "");
            intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION,
                    surah != null ? surah.transliteration : "Surah " + wordRoot.surah);
            intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, surah != null ? surah.totalVerses : 0);
            intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, wordRoot.verse);
            startActivity(intent);
        });

        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        binding.recyclerViewOccurrences.setLayoutManager(layoutManager);
        binding.recyclerViewOccurrences.setAdapter(adapter);

        binding.recyclerViewOccurrences.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
                if (dy <= 0) return;
                int visibleItemCount = layoutManager.getChildCount();
                int totalItemCount = layoutManager.getItemCount();
                int firstVisibleItemPosition = layoutManager.findFirstVisibleItemPosition();

                if (!isLoading && hasMore && (visibleItemCount + firstVisibleItemPosition >= totalItemCount - 8)) {
                    loadNextPage(rootText);
                }
            }
        });

        loadNextPage(rootText);
    }

    private void loadNextPage(String rootText) {
        if (isLoading || !hasMore) return;
        isLoading = true;
        binding.progressLoadingMore.setVisibility(currentOffset > 0 ? View.VISIBLE : View.GONE);

        final int offsetSnapshot = currentOffset;
        new Thread(() -> {
            if (offsetSnapshot == 0) {
                totalCount = rootsDbHelper.getRootOccurrenceCount(rootText);
            }
            List<com.miqu.android.recitation.model.WordRoot> page =
                    rootsDbHelper.getOccurrencesForRoot(rootText, PAGE_SIZE, offsetSnapshot);

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;

                if (offsetSnapshot == 0) {
                    adapter.updateTotalCount(totalCount);
                    adapter.submitList(page);
                } else {
                    adapter.appendList(page);
                }

                currentOffset += page.size();
                hasMore = page.size() >= PAGE_SIZE && currentOffset < totalCount;
                isLoading = false;
                binding.progressLoadingMore.setVisibility(View.GONE);
            });
        }, "root-occurrences-page-" + offsetSnapshot).start();
    }
}
