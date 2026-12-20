package com.miqu.android.recitation.ui.search;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.search.MiniLMEmbedder;
import com.miqu.android.recitation.data.search.VectorIndex;
import com.miqu.android.recitation.databinding.ActivitySemanticSearchBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.ui.reader.ReaderActivity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Single-pipe semantic search over Sahih International & Yusuf Ali translations
 * using our fine-tuned MiniLM ONNX model and precomputed QEMB v1 index.
 */
public class SemanticSearchActivity extends AppCompatActivity {

    public static final String EXTRA_QUERY = "extra_query";

    private static final String INDEX_ASSET = "embeddings/verses_english.bin";
    private static final int TOP_K = 25;
    private static final float MIN_SCORE = 0.25f;

    private ActivitySemanticSearchBinding binding;
    private QuranDatabaseHelper quranDb;
    private SurahRepository surahRepo;
    private SemanticSearchAdapter adapter;

    private MiniLMEmbedder embedder;
    private VectorIndex vectorIndex;
    private final Map<Integer, String> surahNameMap = new HashMap<>();

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger searchGeneration = new AtomicInteger(0);
    private Future<?> activeSearchFuture;
    private String currentQuery = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivitySemanticSearchBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.recyclerResults, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), navBars.bottom + 24);
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        quranDb = QuranDatabaseHelper.getInstance(this);
        surahRepo = new SurahRepository(this);
        for (Surah s : surahRepo.getSurahs()) {
            surahNameMap.put(s.id, s.transliteration);
        }

        adapter = new SemanticSearchAdapter(item -> {
            Surah s = surahRepo.getSurahById(item.surahNumber);
            Intent intent = new Intent(this, ReaderActivity.class);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, item.surahNumber);
            intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, item.verseNumber);
            if (s != null) {
                intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, s.name);
                intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, s.transliteration);
                intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, s.totalVerses);
            }
            startActivity(intent);
        });

        binding.recyclerResults.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerResults.setAdapter(adapter);

        binding.editQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                CharSequence txt = binding.editQuery.getText();
                currentQuery = txt != null ? txt.toString().trim() : "";
                if (!currentQuery.isEmpty()) {
                    runSearch(currentQuery);
                }
                return true;
            }
            return false;
        });

        String extra = getIntent().getStringExtra(EXTRA_QUERY);
        if (extra != null && !extra.trim().isEmpty()) {
            currentQuery = extra.trim();
            binding.editQuery.setText(currentQuery);
            runSearch(currentQuery);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        searchGeneration.incrementAndGet();
        if (activeSearchFuture != null) {
            activeSearchFuture.cancel(false);
        }
        executor.execute(() -> {
            if (embedder != null) {
                embedder.close();
                embedder = null;
            }
        });
        executor.shutdown();
    }

    private boolean isCancelled(int gen) {
        return isDestroyed() || isFinishing() || gen != searchGeneration.get();
    }

    private void runSearch(String query) {
        final int gen = searchGeneration.incrementAndGet();
        if (activeSearchFuture != null) {
            activeSearchFuture.cancel(false);
        }

        showLoading(true, "Searching verses...");

        activeSearchFuture = executor.submit(() -> {
            try {
                if (isCancelled(gen)) return;

                if (embedder == null) {
                    embedder = new MiniLMEmbedder(this);
                }
                if (vectorIndex == null) {
                    vectorIndex = VectorIndex.loadFromAsset(this, INDEX_ASSET);
                }
                if (isCancelled(gen)) return;

                float[] queryVec = embedder.embedQuery(query);
                List<VectorIndex.Match> matches = vectorIndex.search(queryVec, TOP_K, MIN_SCORE);

                List<SemanticSearchAdapter.ResultItem> items = new ArrayList<>(matches.size());
                for (VectorIndex.Match m : matches) {
                    Verse v = quranDb.getVerseById(m.verseId);
                    if (v == null) continue;
                    String surahName = surahNameMap.getOrDefault(v.surahNumber, "Surah " + v.surahNumber);

                    StringBuilder body = new StringBuilder();
                    if (v.english != null && !v.english.isEmpty()) {
                        body.append(v.english.trim());
                    }
                    if (v.englishY != null && !v.englishY.isEmpty()) {
                        if (body.length() > 0) body.append("\n\n");
                        body.append("Yusuf Ali: ").append(v.englishY.trim());
                    }

                    String badge = String.format(Locale.ROOT, "%.0f%%", m.score * 100f);
                    items.add(new SemanticSearchAdapter.ResultItem(
                            v.surahNumber, surahName, v.verseNumber, body.toString(), badge, m.score));
                }

                if (isCancelled(gen)) return;
                runOnUiThread(() -> {
                    if (isCancelled(gen)) return;
                    showLoading(false, null);
                    adapter.submitList(items, query);
                    binding.textStatus.setVisibility(View.VISIBLE);
                    binding.textStatus.setText(items.size() + " matching verses (Sahih International & Yusuf Ali)");
                    binding.textEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
                    if (items.isEmpty()) {
                        binding.textEmpty.setText("No matching verses found for \"" + query + "\".");
                    }
                });
            } catch (Exception e) {
                if (isCancelled(gen)) return;
                runOnUiThread(() -> {
                    if (isCancelled(gen)) return;
                    showLoading(false, null);
                    binding.textStatus.setVisibility(View.GONE);
                    binding.textEmpty.setVisibility(View.VISIBLE);
                    binding.textEmpty.setText("Search error: " + e.getMessage());
                });
            }
        });
    }

    private void showLoading(boolean loading, String message) {
        binding.loadingLayout.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (message != null) {
            binding.textLoadingMessage.setText(message);
        }
        binding.recyclerResults.setVisibility(loading ? View.GONE : View.VISIBLE);
        if (loading) {
            binding.textEmpty.setVisibility(View.GONE);
        }
    }
}
