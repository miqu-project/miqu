package com.miqu.android.recitation.ui.search;

import android.content.Intent;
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
import com.miqu.android.recitation.data.TafsirRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.data.search.LiteRTEmbedder;
import com.miqu.android.recitation.data.search.VectorIndex;
import com.miqu.android.recitation.databinding.ActivityDeepSearchBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.ui.reader.ReaderActivity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DeepSearchActivity extends AppCompatActivity {

    public static final String EXTRA_QUERY = "extra_query";
    public static final int MODE_EXACT = 0;
    public static final int MODE_TOKEN = 1;
    public static final int MODE_SEMANTIC = 2;

    private static final int RRF_K = 60;

    private ActivityDeepSearchBinding binding;
    private QuranDatabaseHelper quranDb;
    private SurahRepository surahRepo;
    private UserSettings userSettings;
    private LiteRTEmbedder embedder;
    private DeepSearchAdapter adapter;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<String, VectorIndex> loadedIndexes = new HashMap<>();
    private final Map<Integer, String> surahNameMap = new HashMap<>();
    private final Map<Integer, Verse> verseMap = new HashMap<>();

    private int searchMode = MODE_EXACT;
    private String currentQuery = "";
    private String lastStatusNote = "";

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

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
        if (embedder != null) {
            embedder.close();
            embedder = null;
        }
    }

    private void runSearch(String query) {
        lastStatusNote = "";
        showLoading(true, searchMode == MODE_SEMANTIC ? "Running EmbeddingGemma AI search..." : "Searching...");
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
                    String status = results.size() + " results";
                    if (!lastStatusNote.isEmpty()) {
                        status = status + " • " + lastStatusNote;
                    }
                    binding.textStatus.setText(status);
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
        String transName = UserSettings.getTranslationDisplayName(langKey);

        for (Verse v : verseMap.values()) {
            String trans = v.getTranslation(langKey);
            boolean usingFallbackEnglish = false;
            if (trans == null || trans.isEmpty()) {
                trans = v.english;
                usingFallbackEnglish = true;
            }
            String activeTransName = usingFallbackEnglish ? "Sahih Intl" : transName;
            String lowerTrans = trans != null ? trans.toLowerCase(Locale.ROOT) : "";
            String lowerArabic = v.arabic != null ? v.arabic.toLowerCase(Locale.ROOT) : "";
            String displayText = (trans != null && !trans.isEmpty()) ? trans : v.arabic;
            if (displayText == null) continue;
            String surahName = surahNameMap.getOrDefault(v.surahNumber, "Surah " + v.surahNumber);

            if (!tokenMode) {
                boolean inTrans = lowerTrans.contains(lowerQuery);
                boolean inArabic = lowerArabic.contains(lowerQuery);
                if (inTrans || inArabic) {
                    String src = (inTrans && inArabic) ? (activeTransName + ", Arabic")
                            : (inTrans ? activeTransName : "Arabic");
                    results.add(new DeepSearchAdapter.ResultItem(
                            v.surahNumber, surahName, v.verseNumber, displayText,
                            "Exact • " + src, 1f));
                }
            } else {
                int matches = 0;
                boolean inTrans = false;
                boolean inArabic = false;
                for (String token : tokens) {
                    if (token.isEmpty()) continue;
                    boolean tHit = lowerTrans.contains(token);
                    boolean aHit = lowerArabic.contains(token);
                    if (tHit || aHit) {
                        matches++;
                        if (tHit) inTrans = true;
                        if (aHit) inArabic = true;
                    }
                }
                if (matches > 0) {
                    String src = (inTrans && inArabic) ? (activeTransName + ", Arabic")
                            : (inTrans ? activeTransName : "Arabic");
                    results.add(new DeepSearchAdapter.ResultItem(
                            v.surahNumber, surahName, v.verseNumber, displayText,
                            matches + "/" + tokens.length + " words • " + src, matches));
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
        String[] availableBins = getAssets().list("embeddings");
        Set<String> availableSet = availableBins != null
                ? new HashSet<>(Arrays.asList(availableBins))
                : new HashSet<>();

        if (availableSet.isEmpty()) {
            lastStatusNote = "Precomputed indexes not found in assets/embeddings/ (showing lexical fallback)";
            return runLexicalSearch(query, true);
        }

        if (embedder == null) {
            embedder = new LiteRTEmbedder(this);
        }
        float[] queryVec = embedder.embedQuery(query);

        // Select active translation + Arabic + active Tafsir (+ English fallback if needed)
        Set<String> targetBins = new LinkedHashSet<>();
        String langKey = userSettings.getTranslation();
        String transBin = UserSettings.TRANS_YUSUF_ALI.equals(langKey)
                ? "verses_english_y.bin"
                : "verses_" + langKey + ".bin";
        if (availableSet.contains(transBin)) targetBins.add(transBin);
        if (availableSet.contains("verses_english.bin")) targetBins.add("verses_english.bin");
        if (availableSet.contains("verses_arabic.bin")) targetBins.add("verses_arabic.bin");

        String tafsirBin = userSettings.getTafsir().replace(".md", ".bin");
        if (availableSet.contains(tafsirBin)) targetBins.add(tafsirBin);
        else if (availableSet.contains("tafsir_en_ibne_katheer.bin")) targetBins.add("tafsir_en_ibne_katheer.bin");

        if (targetBins.isEmpty()) {
            targetBins.addAll(availableSet);
        }

        Map<Integer, Float> rrfScores = new HashMap<>();
        Map<Integer, Float> bestSim = new HashMap<>();
        Map<Integer, String> primarySource = new HashMap<>();
        Map<Integer, Set<String>> allSources = new HashMap<>();

        for (String binName : targetBins) {
            VectorIndex index = loadedIndexes.get(binName);
            if (index == null) {
                index = VectorIndex.loadFromAsset(this, "embeddings/" + binName);
                loadedIndexes.put(binName, index);
            }
            List<VectorIndex.Match> matches = index.search(queryVec, 100, 0.20f);
            String sourceName = getSourceDisplayName(binName);
            float weight = binName.startsWith("tafsir_") ? 0.85f : 1.0f;

            for (int rank = 0; rank < matches.size(); rank++) {
                VectorIndex.Match m = matches.get(rank);
                rrfScores.merge(m.verseId, weight / (RRF_K + rank + 1), Float::sum);
                allSources.computeIfAbsent(m.verseId, k -> new LinkedHashSet<>()).add(sourceName);
                Float prevSim = bestSim.get(m.verseId);
                if (prevSim == null || m.score > prevSim) {
                    bestSim.put(m.verseId, m.score);
                    primarySource.put(m.verseId, sourceName);
                }
            }
        }

        // Fuse lexical token matches via RRF for exact term boost
        List<DeepSearchAdapter.ResultItem> lexical = runLexicalSearch(query, true);
        Map<Integer, Integer> verseKeyToId = new HashMap<>();
        for (Verse v : verseMap.values()) {
            verseKeyToId.put(v.surahNumber * 1000 + v.verseNumber, v.id);
        }
        Map<Integer, String> lexicalSources = new HashMap<>();
        int lexLimit = Math.min(lexical.size(), 80);
        for (int rank = 0; rank < lexLimit; rank++) {
            DeepSearchAdapter.ResultItem lex = lexical.get(rank);
            Integer vid = verseKeyToId.get(lex.surahNumber * 1000 + lex.verseNumber);
            if (vid != null) {
                rrfScores.merge(vid, 0.6f / (RRF_K + rank + 1), Float::sum);
                int dotIdx = lex.badge.indexOf("• ");
                if (dotIdx >= 0) {
                    lexicalSources.putIfAbsent(vid, lex.badge.substring(dotIdx + 2));
                }
            }
        }

        List<DeepSearchAdapter.ResultItem> results = new ArrayList<>();
        for (Map.Entry<Integer, Float> entry : rrfScores.entrySet()) {
            Verse v = verseMap.get(entry.getKey());
            if (v == null) continue;
            String surahName = surahNameMap.getOrDefault(v.surahNumber, "Surah " + v.surahNumber);
            String text = v.getTranslation(langKey);
            if (text == null || text.isEmpty()) text = v.english;
            if (text == null || text.isEmpty()) text = v.arabic;

            float sim = bestSim.getOrDefault(v.id, 0f);
            int pct = Math.max(0, Math.min(100, Math.round(sim * 100f)));
            String badge;
            if (sim > 0f) {
                String sourceLabel = formatMatchedSources(
                        primarySource.get(v.id), allSources.get(v.id));
                badge = pct + "% AI • " + sourceLabel;
            } else {
                String lexSrc = lexicalSources.getOrDefault(v.id, UserSettings.getTranslationDisplayName(langKey));
                badge = "Lexical • " + lexSrc;
            }

            results.add(new DeepSearchAdapter.ResultItem(
                    v.surahNumber, surahName, v.verseNumber, text, badge, entry.getValue()));
        }

        results.sort((a, b) -> Float.compare(b.score, a.score));
        lastStatusNote = "Hybrid LiteRT + RRF (" + targetBins.size() + " indexes)";
        if (results.size() > 60) {
            return new ArrayList<>(results.subList(0, 60));
        }
        return results;
    }

    private String getSourceDisplayName(String binName) {
        switch (binName) {
            case "verses_english.bin":
                return "Sahih Intl";
            case "verses_english_y.bin":
                return "Yusuf Ali";
            case "verses_arabic.bin":
                return "Arabic";
            case "verses_bengali.bin":
                return "Bengali";
            case "verses_urdu.bin":
                return "Urdu";
            case "verses_indonesian.bin":
                return "Indonesian";
            case "verses_assamese.bin":
                return "Assamese";
            default:
                if (binName.startsWith("tafsir_")) {
                    for (TafsirRepository.TafsirBook book : TafsirRepository.AVAILABLE_TAFSIRS) {
                        if (binName.equals(book.fileName.replace(".md", ".bin"))) {
                            return "Tafsir: " + book.displayName;
                        }
                    }
                    return "Tafsir";
                }
                return binName.replace(".bin", "");
        }
    }

    private String formatMatchedSources(String primary, Set<String> sources) {
        if (primary == null) primary = "Verse";
        if (sources == null || sources.size() <= 1) return primary;
        String secondary = null;
        for (String s : sources) {
            if (!s.equals(primary)) {
                secondary = s;
                break;
            }
        }
        if (secondary == null) return primary;
        if (sources.size() == 2) return primary + " + " + secondary;
        return primary + " (+" + (sources.size() - 1) + ")";
    }

    private void showLoading(boolean loading, String msg) {
        binding.loadingLayout.setVisibility(loading ? View.VISIBLE : View.GONE);
        binding.textLoadingMessage.setText(msg);
        if (loading) {
            binding.textEmpty.setVisibility(View.GONE);
        }
    }
}
