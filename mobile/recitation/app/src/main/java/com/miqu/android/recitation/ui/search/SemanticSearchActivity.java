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
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Single-pipe semantic search over Sahih International & Yusuf Ali translations
 * using our fine-tuned MiniLM ONNX model and precomputed QEMB v1 index.
 */
public class SemanticSearchActivity extends AppCompatActivity {

    public static final String EXTRA_QUERY = "extra_query";

    private static final String INDEX_ASSET = "embeddings/verses_english.bin";
    private static final int TOP_K = 25;
    private static final int CANDIDATE_K = 100;
    private static final float MIN_SCORE = 0.25f;
    private static final float CANDIDATE_MIN_SCORE = 0.15f;
    private static final float KEYWORD_BOOST = 0.15f;
    private static final Pattern WORD_SPLIT_PATTERN = Pattern.compile("[^a-z0-9]+");
    private static final Set<String> STOPWORDS = new HashSet<>(Arrays.asList(
            "the", "and", "for", "are", "but", "not", "you", "all", "can", "had",
            "her", "was", "one", "our", "out", "has", "him", "his", "how", "its",
            "may", "now", "see", "who", "did", "with", "from", "that", "this", "they",
            "have", "been", "will", "what", "when", "where", "which", "there", "their",
            "about", "into", "upon", "over", "does", "done", "also", "only", "very",
            "just", "like", "some", "than", "then", "them", "come", "comes", "quran",
            "verse", "ayat", "ayah", "surah"
    ));

    private static List<String> extractKeywords(String query) {
        String[] parts = WORD_SPLIT_PATTERN.split(query.toLowerCase(Locale.ROOT));
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String w : parts) {
            if (w.length() >= 3 && !STOPWORDS.contains(w) && seen.add(w)) {
                out.add(w);
            }
        }
        return out;
    }

    private static int countKeywordMatches(List<String> keywords, String text) {
        if (keywords.isEmpty() || text == null || text.isEmpty()) return 0;
        Set<String> tokens = new HashSet<>(Arrays.asList(WORD_SPLIT_PATTERN.split(text.toLowerCase(Locale.ROOT))));
        int matched = 0;
        for (String k : keywords) {
            if (tokens.contains(k)) {
                matched++;
            }
        }
        return matched;
    }

    private static String pickBestTranslation(List<String> keywords, Verse v) {
        String[][] candidates = {
                {"", v.english},
                {"Yusuf Ali: ", v.englishY},
                {"Pickthall: ", v.englishPickthall},
                {"Shakir: ", v.englishShakir}
        };
        int bestMatches = -1;
        String bestLabel = "";
        String bestText = "";
        for (String[] c : candidates) {
            String text = c[1] != null ? c[1].trim() : "";
            if (text.isEmpty()) continue;
            int matches = countKeywordMatches(keywords, text);
            if (matches > bestMatches) {
                bestMatches = matches;
                bestLabel = c[0];
                bestText = text;
            }
        }
        return bestLabel + bestText;
    }

    private static float computeKeywordBoost(
            List<String> keywords,
            String english,
            String englishY,
            String englishPickthall,
            String englishShakir) {
        if (keywords.isEmpty()) return 0f;
        Set<String> tokens = new HashSet<>();
        if (english != null && !english.isEmpty()) {
            tokens.addAll(Arrays.asList(WORD_SPLIT_PATTERN.split(english.toLowerCase(Locale.ROOT))));
        }
        if (englishY != null && !englishY.isEmpty()) {
            tokens.addAll(Arrays.asList(WORD_SPLIT_PATTERN.split(englishY.toLowerCase(Locale.ROOT))));
        }
        if (englishPickthall != null && !englishPickthall.isEmpty()) {
            tokens.addAll(Arrays.asList(WORD_SPLIT_PATTERN.split(englishPickthall.toLowerCase(Locale.ROOT))));
        }
        if (englishShakir != null && !englishShakir.isEmpty()) {
            tokens.addAll(Arrays.asList(WORD_SPLIT_PATTERN.split(englishShakir.toLowerCase(Locale.ROOT))));
        }
        int matched = 0;
        for (String k : keywords) {
            if (tokens.contains(k)) {
                matched++;
            }
        }
        return KEYWORD_BOOST * ((float) matched / keywords.size());
    }

    // Silent query expansion for transliterated/Islamic terms missing from MiniLM's vocab.
    private static final String[][] ISLAMIC_TERM_EXPANSIONS = {
            {"jibreel|jibril|gibreel", "Gabriel"},
            {"holy spirit|ruh al-qudus|ruhul qudus|ruh al-amin", "pure spirit Trustworthy Spirit"},
            {"isa|eesa|al-masih|messiah", "Jesus"},
            {"musa|moosa", "Moses"},
            {"ibrahim|ebrahim", "Abraham"},
            {"nuh|nooh", "Noah"},
            {"yusuf|yoosuf", "Joseph"},
            {"sulaiman|sulayman", "Solomon"},
            {"dawud|dawood", "David"},
            {"maryam|mariam", "Mary"},
            {"firaun|firon|firawn", "Pharaoh"},
            {"shaytan|shaitan|iblees|iblis", "Satan"},
            {"salah|salat|namaz|solat", "prayer"},
            {"zakat|sadaqah|sadaka", "zakah alms charity"},
            {"sawm|roza|siyam", "fasting"},
            {"jannah|jannat|firdaus", "Paradise"},
            {"jahannam|dozakh", "Hell Hellfire"},
            {"tawbah|taubah|toba|istighfar", "repentance"},
            {"sabr|sabar", "patience"},
            {"shukr|shukar", "grateful gratitude"},
            {"dua|duaa", "supplication call upon"},
            {"riba|sood", "interest usury"},
            {"taqwa", "righteousness fear Allah"},
            {"tawakkul|tawakkal", "trust in Allah"},
            {"dhikr|zikr", "remembrance of Allah"},
            {"qiyamah|qayamat|akhirah", "Day of Resurrection"},
            {"munafiqun|munafiq|munafiqeen", "hypocrites"},
            {"kafir|kuffar|kafiroon", "disbelievers"},
            {"mumin|mumineen|muminun", "believers"},
            {"rahmah|rahmat", "mercy"},
            {"hidayah|hidayat|sirat al-mustaqim", "guidance straight path"},
            {"wudu|wuzu|tayammum|ablution", "wash your faces clean earth"},
            {"gheebah|gheebat|gossiping", "backbiting"},
    };
    private static final Pattern[] TERM_PATTERNS = compileTermPatterns();

    private static Pattern[] compileTermPatterns() {
        Pattern[] patterns = new Pattern[ISLAMIC_TERM_EXPANSIONS.length];
        for (int i = 0; i < ISLAMIC_TERM_EXPANSIONS.length; i++) {
            patterns[i] = Pattern.compile("\\b(" + ISLAMIC_TERM_EXPANSIONS[i][0] + ")\\b",
                    Pattern.CASE_INSENSITIVE);
        }
        return patterns;
    }

    private static String expandIslamicTerms(String query) {
        String lower = query.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(query);
        for (int i = 0; i < TERM_PATTERNS.length; i++) {
            String canonical = ISLAMIC_TERM_EXPANSIONS[i][1];
            if (TERM_PATTERNS[i].matcher(query).find()
                    && !lower.contains(canonical.toLowerCase(Locale.ROOT))) {
                out.append(' ').append(canonical);
            }
        }
        return out.toString();
    }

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

                String expandedQuery = expandIslamicTerms(query);
                List<String> keywords = extractKeywords(query);
                float[] queryVec = embedder.embedQuery(expandedQuery);
                List<VectorIndex.Match> matches = vectorIndex.search(queryVec, CANDIDATE_K, CANDIDATE_MIN_SCORE);

                List<SemanticSearchAdapter.ResultItem> items = new ArrayList<>(matches.size());
                for (VectorIndex.Match m : matches) {
                    Verse v = quranDb.getVerseById(m.verseId);
                    if (v == null) continue;
                    float boost = computeKeywordBoost(
                            keywords, v.english, v.englishY, v.englishPickthall, v.englishShakir);
                    float finalScore = Math.min(1.0f, m.score + boost);
                    if (finalScore < MIN_SCORE) continue;
                    String surahName = surahNameMap.getOrDefault(v.surahNumber, "Surah " + v.surahNumber);

                    String body = pickBestTranslation(keywords, v);

                    String badge = String.format(Locale.ROOT, "%.0f%%", finalScore * 100f);
                    items.add(new SemanticSearchAdapter.ResultItem(
                            v.surahNumber, surahName, v.verseNumber, body, badge, finalScore));
                }
                items.sort((a, b) -> Float.compare(b.score, a.score));
                final List<SemanticSearchAdapter.ResultItem> finalItems =
                        items.size() > TOP_K ? new ArrayList<>(items.subList(0, TOP_K)) : items;

                if (isCancelled(gen)) return;
                runOnUiThread(() -> {
                    if (isCancelled(gen)) return;
                    showLoading(false, null);
                    adapter.submitList(finalItems, query);
                    binding.textStatus.setVisibility(View.VISIBLE);
                    binding.textStatus.setText(finalItems.size() + " matching verses");
                    binding.textEmpty.setVisibility(finalItems.isEmpty() ? View.VISIBLE : View.GONE);
                    if (finalItems.isEmpty()) {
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
