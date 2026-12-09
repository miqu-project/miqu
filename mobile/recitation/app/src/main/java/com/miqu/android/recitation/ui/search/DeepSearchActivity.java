package com.miqu.android.recitation.ui.search;

import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.data.search.EmbeddingsDatabaseHelper;
import com.miqu.android.recitation.data.search.MiniLMTokenizer;
import com.miqu.android.recitation.data.search.OnnxHelper;
import com.miqu.android.recitation.databinding.ActivityDeepSearchBinding;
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

public class DeepSearchActivity extends AppCompatActivity {

    public static final String EXTRA_QUERY = "extra_query";
    public static final int MODE_EXACT = 0;
    public static final int MODE_TOKEN = 1;
    public static final int MODE_SEMANTIC = 2;

    private ActivityDeepSearchBinding binding;
    private QuranDatabaseHelper quranDb;
    private SurahRepository surahRepo;
    private UserSettings userSettings;
    private EmbeddingsDatabaseHelper embeddingsDb;
    private MiniLMTokenizer tokenizer;
    private OnnxHelper onnxHelper;
    private DeepSearchAdapter adapter;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<Integer, float[]> memoryCacheEmbeddings = new HashMap<>();
    private final Map<Integer, String> surahNameMap = new HashMap<>();
    private final Map<Integer, Verse> verseMap = new HashMap<>();

    private int searchMode = MODE_EXACT;
    private String currentQuery = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityDeepSearchBinding.inflate(getLayoutInflater());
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
        userSettings = new UserSettings(this);
        embeddingsDb = new EmbeddingsDatabaseHelper(this);

        for (Surah s : surahRepo.getSurahs()) {
            surahNameMap.put(s.id, s.transliteration);
        }

        adapter = new DeepSearchAdapter(item -> {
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

        binding.chipGroupMode.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.contains(R.id.chipSemantic)) {
                searchMode = MODE_SEMANTIC;
            } else if (checkedIds.contains(R.id.chipTokens)) {
                searchMode = MODE_TOKEN;
            } else {
                searchMode = MODE_EXACT;
            }
            if (!currentQuery.isEmpty()) {
                runSearch(currentQuery);
            }
        });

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

    private void runSearch(String query) {
        showLoading(true, searchMode == MODE_SEMANTIC ? "Running semantic search..." : "Searching...");
        executor.execute(() -> {
            try {
                ensureVersesLoaded();
                List<DeepSearchAdapter.ResultItem> results;
                if (searchMode == MODE_SEMANTIC) {
                    results = runSemanticSearch(query);
                } else {
                    results = runLexicalSearch(query, searchMode == MODE_TOKEN);
                }

                runOnUiThread(() -> {
                    showLoading(false, "");
                    adapter.submitList(results, searchMode == MODE_SEMANTIC ? "" : query);
                    binding.textEmpty.setVisibility(results.isEmpty() ? View.VISIBLE : View.GONE);
                    binding.textEmpty.setText(results.isEmpty()
                            ? getString(R.string.no_search_results)
                            : getString(R.string.deep_search_empty));
                    binding.textStatus.setText(results.size() + " results");
                    binding.textStatus.setVisibility(View.VISIBLE);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    showLoading(false, "");
                    Toast.makeText(this, "Search error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void ensureVersesLoaded() {
        if (!verseMap.isEmpty()) return;
        for (int surahId = 1; surahId <= 114; surahId++) {
            for (Verse v : quranDb.getVersesForSurah(surahId)) {
                verseMap.put(v.id, v);
            }
        }
    }

    private List<DeepSearchAdapter.ResultItem> runLexicalSearch(String query, boolean tokenMode) {
        List<DeepSearchAdapter.ResultItem> results = new ArrayList<>();
        String lowerQuery = query.toLowerCase(Locale.ROOT).trim();
        String[] tokens = lowerQuery.split("\\s+");
        String langKey = userSettings.getTranslation();

        for (Verse v : verseMap.values()) {
            String text = v.getTranslation(langKey);
            if (text == null || text.isEmpty()) text = v.english;
            if (text == null) continue;
            String lowerText = text.toLowerCase(Locale.ROOT);
            String surahName = surahNameMap.getOrDefault(v.surahNumber, "Surah " + v.surahNumber);

            if (!tokenMode) {
                if (lowerText.contains(lowerQuery)) {
                    results.add(new DeepSearchAdapter.ResultItem(
                            v.surahNumber, surahName, v.verseNumber, text, "Exact", 1f));
                }
            } else {
                int matches = 0;
                for (String token : tokens) {
                    if (!token.isEmpty() && lowerText.contains(token)) {
                        matches++;
                    }
                }
                if (matches > 0) {
                    results.add(new DeepSearchAdapter.ResultItem(
                            v.surahNumber, surahName, v.verseNumber, text,
                            matches + "/" + tokens.length + " words", matches));
                }
            }
        }

        results.sort((a, b) -> Float.compare(b.score, a.score));
        if (results.size() > 200) {
            return new ArrayList<>(results.subList(0, 200));
        }
        return results;
    }

    private List<DeepSearchAdapter.ResultItem> runSemanticSearch(String query) throws Exception {
        if (tokenizer == null) tokenizer = new MiniLMTokenizer(this);
        if (onnxHelper == null) onnxHelper = new OnnxHelper(this);

        final String language = "english";
        if (!embeddingsDb.hasEmbeddingsForLanguage(language)) {
            runOnUiThread(() -> binding.textLoadingMessage.setText(
                    "First-time setup: indexing Quranic verses for semantic search..."));
            SQLiteDatabase db = embeddingsDb.getWritableDatabase();
            db.beginTransaction();
            try {
                int total = verseMap.size();
                int count = 0;
                for (Verse v : verseMap.values()) {
                    String text = v.english != null ? v.english : "";
                    int[] ids = tokenizer.tokenize(text, 48);
                    float[] emb = onnxHelper.getSentenceEmbedding(ids);
                    embeddingsDb.insertEmbedding(v.id, v.surahNumber, v.verseNumber, emb, language);
                    memoryCacheEmbeddings.put(v.id, emb);
                    count++;
                    if (count % 500 == 0) {
                        final int progress = count;
                        runOnUiThread(() -> binding.textLoadingMessage.setText(
                                "Indexing semantic embeddings (" + progress + "/" + total + ")..."));
                    }
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }

        int[] queryIds = tokenizer.tokenize(query, 32);
        float[] queryEmbedding = onnxHelper.getSentenceEmbedding(queryIds);

        List<DeepSearchAdapter.ResultItem> scored = new ArrayList<>();
        SQLiteDatabase db = embeddingsDb.getReadableDatabase();
        try (Cursor cursor = db.query(
                EmbeddingsDatabaseHelper.TABLE_EMBEDDINGS,
                new String[]{
                        EmbeddingsDatabaseHelper.COL_VERSE_INDEX,
                        EmbeddingsDatabaseHelper.COL_SURAH_ID,
                        EmbeddingsDatabaseHelper.COL_VERSE_ID,
                        EmbeddingsDatabaseHelper.COL_EMBEDDING
                },
                EmbeddingsDatabaseHelper.COL_LANGUAGE + "=?",
                new String[]{language},
                null, null, null)) {

            while (cursor.moveToNext()) {
                int verseIndex = cursor.getInt(0);
                int surahId = cursor.getInt(1);
                int verseId = cursor.getInt(2);

                float[] emb = memoryCacheEmbeddings.get(verseIndex);
                if (emb == null) {
                    emb = EmbeddingsDatabaseHelper.stringToEmbedding(cursor.getString(3));
                    memoryCacheEmbeddings.put(verseIndex, emb);
                }
                float sim = OnnxHelper.cosineSimilarity(queryEmbedding, emb);
                Verse v = verseMap.get(verseIndex);
                if (v != null && sim > 0.2f) {
                    String surahName = surahNameMap.getOrDefault(surahId, "Surah " + surahId);
                    int pct = Math.max(0, Math.min(100, Math.round(sim * 100f)));
                    scored.add(new DeepSearchAdapter.ResultItem(
                            surahId, surahName, verseId, v.english, pct + "% match", sim));
                }
            }
        }

        scored.sort((a, b) -> Float.compare(b.score, a.score));
        if (scored.size() > 60) {
            return new ArrayList<>(scored.subList(0, 60));
        }
        return scored;
    }

    private void showLoading(boolean loading, String msg) {
        binding.loadingLayout.setVisibility(loading ? View.VISIBLE : View.GONE);
        binding.textLoadingMessage.setText(msg);
        if (loading) {
            binding.textEmpty.setVisibility(View.GONE);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
        if (onnxHelper != null) {
            onnxHelper.close();
        }
    }
}
