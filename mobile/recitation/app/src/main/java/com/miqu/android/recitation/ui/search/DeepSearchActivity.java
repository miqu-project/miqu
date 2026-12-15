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

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.Chip;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.LexiconRepository;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.TafsirRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.data.search.LiteRTEmbedder;
import com.miqu.android.recitation.data.search.VectorIndex;
import com.miqu.android.recitation.databinding.ActivityDeepSearchBinding;
import com.miqu.android.recitation.databinding.LayoutSearchFilterSheetBinding;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.TranslationEdition;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.ui.lexicon.RootDetailActivity;
import com.miqu.android.recitation.ui.reader.ReaderActivity;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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

    private static final String[] ALL_TRANSLATION_KEYS = {
            UserSettings.TRANS_ENGLISH,
            UserSettings.TRANS_YUSUF_ALI,
            UserSettings.TRANS_BENGALI,
            UserSettings.TRANS_URDU,
            UserSettings.TRANS_URDU_JALANDHRY,
            UserSettings.TRANS_INDONESIAN,
            UserSettings.TRANS_ASSAMESE
    };

    private ActivityDeepSearchBinding binding;
    private QuranDatabaseHelper quranDb;
    private SurahRepository surahRepo;
    private LexiconRepository lexiconRepo;
    private UserSettings userSettings;
    private LiteRTEmbedder embedder;
    private DeepSearchAdapter adapter;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<String, VectorIndex> loadedIndexes = new HashMap<>();
    private final Map<Integer, String> surahNameMap = new HashMap<>();
    private final Map<Integer, Verse> verseMap = new HashMap<>();
    private final Map<String, Map<Integer, String>> tafsirCache = new HashMap<>();

    private int searchMode = MODE_EXACT;
    private boolean filterArabic = true;
    private boolean filterDictionary = true;
    private final Set<String> filterTranslations = new LinkedHashSet<>();
    private final Set<String> filterTafsirs = new LinkedHashSet<>();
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
        lexiconRepo = new LexiconRepository(this);
        userSettings = new UserSettings(this);

        for (Surah s : surahRepo.getSurahs()) {
            surahNameMap.put(s.id, s.transliteration);
        }

        adapter = new DeepSearchAdapter(item -> {
            if (item.rootEntry != null) {
                Intent intent = new Intent(this, RootDetailActivity.class);
                intent.putExtra(RootDetailActivity.EXTRA_ROOT, item.rootEntry.root);
                intent.putExtra(RootDetailActivity.EXTRA_DEFINITION, item.rootEntry.definition);
                startActivity(intent);
                return;
            }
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

        initDefaultFilters();
        refreshFilterBar();
        binding.chipFilterTrigger.setOnClickListener(v -> showFilterBottomSheet());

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

    private void initDefaultFilters() {
        filterArabic = true;
        filterDictionary = true;
        filterTranslations.clear();
        filterTranslations.add(userSettings.getTranslation());
        filterTranslations.add(UserSettings.TRANS_ENGLISH);
        filterTafsirs.clear();
        String activeTafsir = userSettings.getTafsir();
        filterTafsirs.add((activeTafsir == null || activeTafsir.isEmpty())
                ? UserSettings.TAFSIR_EN_IBN_KATHIR
                : activeTafsir);
    }

    private void refreshFilterBar() {
        int total = (filterArabic ? 1 : 0)
                + (filterDictionary ? 1 : 0)
                + filterTranslations.size()
                + filterTafsirs.size();
        binding.chipFilterTrigger.setText("Filters (" + total + ") ▾");
        binding.chipGroupActiveSources.removeAllViews();

        if (filterArabic) {
            addActiveFilterChip("Arabic", () -> filterArabic = false);
        }
        for (String transKey : new ArrayList<>(filterTranslations)) {
            addActiveFilterChip(UserSettings.getTranslationDisplayName(transKey),
                    () -> filterTranslations.remove(transKey));
        }
        for (String tafsirFile : new ArrayList<>(filterTafsirs)) {
            addActiveFilterChip(getTafsirDisplayName(tafsirFile),
                    () -> filterTafsirs.remove(tafsirFile));
        }
        if (filterDictionary) {
            addActiveFilterChip("Dictionary", () -> filterDictionary = false);
        }
    }

    private void addActiveFilterChip(String label, Runnable onRemove) {
        Chip chip = new Chip(this);
        chip.setText(label);
        chip.setCloseIconVisible(true);
        chip.setClickable(false);
        chip.setCheckable(false);
        chip.setOnCloseIconClickListener(v -> {
            onRemove.run();
            refreshFilterBar();
            if (!currentQuery.isEmpty()) {
                runSearch(currentQuery);
            }
        });
        binding.chipGroupActiveSources.addView(chip);
    }

    private void showFilterBottomSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        LayoutSearchFilterSheetBinding sheet = LayoutSearchFilterSheetBinding.inflate(getLayoutInflater());
        dialog.setContentView(sheet.getRoot());

        sheet.sheetChipArabic.setChecked(filterArabic);
        sheet.sheetChipDictionary.setChecked(filterDictionary);

        List<Chip> transChips = new ArrayList<>();
        for (String key : ALL_TRANSLATION_KEYS) {
            Chip chip = new Chip(this);
            chip.setText(UserSettings.getTranslationDisplayName(key));
            chip.setCheckable(true);
            chip.setChecked(filterTranslations.contains(key));
            chip.setTag(key);
            sheet.chipGroupTranslations.addView(chip);
            transChips.add(chip);
        }

        List<Chip> tafsirChips = new ArrayList<>();
        for (TafsirRepository.TafsirBook book : TafsirRepository.AVAILABLE_TAFSIRS) {
            Chip chip = new Chip(this);
            chip.setText(book.displayName);
            chip.setCheckable(true);
            chip.setChecked(filterTafsirs.contains(book.fileName));
            chip.setTag(book.fileName);
            sheet.chipGroupTafsirs.addView(chip);
            tafsirChips.add(chip);
        }

        sheet.btnFilterDefaults.setOnClickListener(v -> {
            String activeTrans = userSettings.getTranslation();
            String activeTafsir = userSettings.getTafsir();
            if (activeTafsir == null || activeTafsir.isEmpty()) {
                activeTafsir = UserSettings.TAFSIR_EN_IBN_KATHIR;
            }
            sheet.sheetChipArabic.setChecked(true);
            sheet.sheetChipDictionary.setChecked(true);
            for (Chip c : transChips) {
                String k = (String) c.getTag();
                c.setChecked(k.equals(activeTrans) || k.equals(UserSettings.TRANS_ENGLISH));
            }
            for (Chip c : tafsirChips) {
                String f = (String) c.getTag();
                c.setChecked(f.equals(activeTafsir));
            }
        });

        sheet.btnFilterSelectAll.setOnClickListener(v -> {
            sheet.sheetChipArabic.setChecked(true);
            sheet.sheetChipDictionary.setChecked(true);
            for (Chip c : transChips) c.setChecked(true);
            for (Chip c : tafsirChips) c.setChecked(true);
        });

        sheet.btnFilterClear.setOnClickListener(v -> {
            sheet.sheetChipArabic.setChecked(false);
            sheet.sheetChipDictionary.setChecked(false);
            for (Chip c : transChips) c.setChecked(false);
            for (Chip c : tafsirChips) c.setChecked(false);
        });

        sheet.btnFilterApply.setOnClickListener(v -> {
            filterArabic = sheet.sheetChipArabic.isChecked();
            filterDictionary = sheet.sheetChipDictionary.isChecked();
            filterTranslations.clear();
            for (Chip c : transChips) {
                if (c.isChecked()) filterTranslations.add((String) c.getTag());
            }
            filterTafsirs.clear();
            for (Chip c : tafsirChips) {
                if (c.isChecked()) filterTafsirs.add((String) c.getTag());
            }
            refreshFilterBar();
            dialog.dismiss();
            if (!currentQuery.isEmpty()) {
                runSearch(currentQuery);
            }
        });

        dialog.show();
    }

    private Map<Integer, String> getTafsirMap(String tafsirFile) {
        if (tafsirFile == null || tafsirFile.isEmpty()) {
            tafsirFile = UserSettings.TAFSIR_EN_IBN_KATHIR;
        }
        Map<Integer, String> cached = tafsirCache.get(tafsirFile);
        if (cached != null) return cached;

        Map<Integer, String> map = new HashMap<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(getAssets().open("tafsir/" + tafsirFile), StandardCharsets.UTF_8))) {
            int currentId = -1;
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.startsWith("# ")) {
                    if (currentId > 0 && sb.length() > 0) {
                        map.put(currentId, sb.toString().trim());
                    }
                    try {
                        currentId = Integer.parseInt(trimmed.substring(2).trim());
                    } catch (NumberFormatException e) {
                        currentId = -1;
                    }
                    sb.setLength(0);
                } else if (currentId > 0 && !trimmed.isEmpty()) {
                    if (sb.length() > 0) sb.append(' ');
                    sb.append(trimmed);
                }
            }
            if (currentId > 0 && sb.length() > 0) {
                map.put(currentId, sb.toString().trim());
            }
        } catch (Exception ignored) {
        }
        tafsirCache.put(tafsirFile, map);
        return map;
    }

    private String getTafsirDisplayName(String tafsirFile) {
        for (TafsirRepository.TafsirBook book : TafsirRepository.AVAILABLE_TAFSIRS) {
            if (book.fileName.equals(tafsirFile)) {
                return "Tafsir: " + book.displayName;
            }
        }
        return "Tafsir";
    }

    private String extractSnippet(String rawText, String lowerQuery, String[] tokens) {
        if (rawText == null) return "";
        String clean = rawText.replaceAll("[#*`_>]+", " ").replaceAll("\\s+", " ").trim();
        if (clean.length() <= 220) return clean;
        String lower = clean.toLowerCase(Locale.ROOT);
        int idx = lowerQuery != null && !lowerQuery.isEmpty() ? lower.indexOf(lowerQuery) : -1;
        if (idx < 0 && tokens != null) {
            for (String t : tokens) {
                if (!t.isEmpty()) {
                    idx = lower.indexOf(t);
                    if (idx >= 0) break;
                }
            }
        }
        if (idx < 0) idx = 0;
        int start = Math.max(0, idx - 60);
        int end = Math.min(clean.length(), start + 220);
        String prefix = start > 0 ? "..." : "";
        String suffix = end < clean.length() ? "..." : "";
        return prefix + clean.substring(start, end).trim() + suffix;
    }

    private List<DeepSearchAdapter.ResultItem> runLexicalSearch(String query, boolean tokenMode) {
        List<DeepSearchAdapter.ResultItem> results = new ArrayList<>();
        if (!filterArabic && !filterDictionary && filterTranslations.isEmpty() && filterTafsirs.isEmpty()) {
            lastStatusNote = "No sources selected";
            return results;
        }

        String lowerQuery = query.toLowerCase(Locale.ROOT).trim();
        String[] tokens = lowerQuery.split("\\s+");

        // 1. Quran Verses (Selected Translations + Arabic)
        if (filterArabic || !filterTranslations.isEmpty()) {
            for (Verse v : verseMap.values()) {
                String surahName = surahNameMap.getOrDefault(v.surahNumber, "Surah " + v.surahNumber);
                if (!tokenMode) {
                    List<String> matchedSrcs = new ArrayList<>();
                    String bestDisplay = null;
                    for (String transKey : filterTranslations) {
                        String t = v.getTranslation(transKey);
                        if (t != null && t.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                            matchedSrcs.add(UserSettings.getTranslationDisplayName(transKey));
                            if (bestDisplay == null) bestDisplay = t;
                        }
                    }
                    if (filterArabic && v.arabic != null && v.arabic.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                        matchedSrcs.add("Arabic");
                        if (bestDisplay == null) bestDisplay = v.arabic;
                    }
                    if (!matchedSrcs.isEmpty() && bestDisplay != null) {
                        results.add(new DeepSearchAdapter.ResultItem(
                                v.surahNumber, surahName, v.verseNumber, bestDisplay,
                                "Exact • " + String.join(", ", matchedSrcs), 10f));
                    }
                } else {
                    int matchedTokens = 0;
                    Set<String> matchedSrcs = new LinkedHashSet<>();
                    String firstHitText = null;
                    for (String token : tokens) {
                        if (token.isEmpty()) continue;
                        boolean tokenHit = false;
                        for (String transKey : filterTranslations) {
                            String t = v.getTranslation(transKey);
                            if (t != null && t.toLowerCase(Locale.ROOT).contains(token)) {
                                tokenHit = true;
                                matchedSrcs.add(UserSettings.getTranslationDisplayName(transKey));
                                if (firstHitText == null) firstHitText = t;
                            }
                        }
                        if (filterArabic && v.arabic != null && v.arabic.toLowerCase(Locale.ROOT).contains(token)) {
                            tokenHit = true;
                            matchedSrcs.add("Arabic");
                            if (firstHitText == null) firstHitText = v.arabic;
                        }
                        if (tokenHit) matchedTokens++;
                    }
                    if (matchedTokens > 0 && firstHitText != null) {
                        results.add(new DeepSearchAdapter.ResultItem(
                                v.surahNumber, surahName, v.verseNumber, firstHitText,
                                matchedTokens + "/" + tokens.length + " words • " + String.join(", ", matchedSrcs),
                                matchedTokens));
                    }
                }
            }
        }

        // 2. Selected Tafsir Books
        for (String tafsirFile : filterTafsirs) {
            Map<Integer, String> tMap = getTafsirMap(tafsirFile);
            String tafsirName = getTafsirDisplayName(tafsirFile);
            for (Map.Entry<Integer, String> entry : tMap.entrySet()) {
                Verse v = verseMap.get(entry.getKey());
                if (v == null) continue;
                String rawTafsir = entry.getValue();
                String lowerTafsir = rawTafsir.toLowerCase(Locale.ROOT);
                String surahName = surahNameMap.getOrDefault(v.surahNumber, "Surah " + v.surahNumber);

                if (!tokenMode) {
                    if (lowerTafsir.contains(lowerQuery)) {
                        results.add(new DeepSearchAdapter.ResultItem(
                                v.surahNumber, surahName, v.verseNumber,
                                extractSnippet(rawTafsir, lowerQuery, null),
                                "Exact • " + tafsirName, 9.5f));
                    }
                } else {
                    int matches = 0;
                    for (String token : tokens) {
                        if (!token.isEmpty() && lowerTafsir.contains(token)) {
                            matches++;
                        }
                    }
                    if (matches > 0) {
                        results.add(new DeepSearchAdapter.ResultItem(
                                v.surahNumber, surahName, v.verseNumber,
                                extractSnippet(rawTafsir, lowerQuery, tokens),
                                matches + "/" + tokens.length + " words • " + tafsirName, matches - 0.1f));
                    }
                }
            }
        }

        // 3. Dictionary / Roots
        if (filterDictionary) {
            for (RootEntry root : lexiconRepo.getAllRoots()) {
                String lowerRoot = root.root.toLowerCase(Locale.ROOT);
                String lowerDef = root.definition.toLowerCase(Locale.ROOT);
                if (!tokenMode) {
                    if (lowerRoot.contains(lowerQuery) || lowerDef.contains(lowerQuery)) {
                        results.add(new DeepSearchAdapter.ResultItem(
                                0, "Dictionary", 0,
                                extractSnippet(root.definition, lowerQuery, null),
                                "Exact • Dictionary", 9.5f,
                                "Root: " + root.root, root));
                    }
                } else {
                    int matches = 0;
                    for (String token : tokens) {
                        if (!token.isEmpty() && (lowerRoot.contains(token) || lowerDef.contains(token))) {
                            matches++;
                        }
                    }
                    if (matches > 0) {
                        results.add(new DeepSearchAdapter.ResultItem(
                                0, "Dictionary", 0,
                                extractSnippet(root.definition, lowerQuery, tokens),
                                matches + "/" + tokens.length + " words • Dictionary", matches - 0.1f,
                                "Root: " + root.root, root));
                    }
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
        if (!filterArabic && !filterDictionary && filterTranslations.isEmpty() && filterTafsirs.isEmpty()) {
            lastStatusNote = "No sources selected";
            return new ArrayList<>();
        }
        if (!filterArabic && filterTranslations.isEmpty() && filterTafsirs.isEmpty() && filterDictionary) {
            List<DeepSearchAdapter.ResultItem> dictOnly = runLexicalSearch(query, true);
            lastStatusNote = "Dictionary (Lexical)";
            return dictOnly;
        }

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

        Set<String> targetBins = new LinkedHashSet<>();
        for (String langKey : filterTranslations) {
            TranslationEdition edition = TranslationEdition.findByKey(langKey);
            String bin = edition != null ? edition.embeddingBin : null;
            if (bin != null && availableSet.contains(bin)) targetBins.add(bin);
        }
        if (filterArabic && availableSet.contains("verses_arabic.bin")) {
            targetBins.add("verses_arabic.bin");
        }
        for (String tafsirFile : filterTafsirs) {
            String bin = tafsirFile.replace(".md", ".bin");
            if (availableSet.contains(bin)) targetBins.add(bin);
        }

        if (targetBins.isEmpty()) {
            lastStatusNote = "No matching embedding index (lexical fallback)";
            return runLexicalSearch(query, true);
        }

        Map<Integer, Float> rrfScores = new HashMap<>();
        Map<Integer, Float> bestSim = new HashMap<>();
        Map<Integer, String> primarySource = new HashMap<>();
        Map<Integer, String> primaryBin = new HashMap<>();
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
                    primaryBin.put(m.verseId, binName);
                }
            }
        }

        // Fuse lexical token matches via RRF for exact term boost + collect top Dictionary hits
        List<DeepSearchAdapter.ResultItem> lexical = runLexicalSearch(query, true);
        Map<Integer, Integer> verseKeyToId = new HashMap<>();
        for (Verse v : verseMap.values()) {
            verseKeyToId.put(v.surahNumber * 1000 + v.verseNumber, v.id);
        }
        Map<Integer, String> lexicalSources = new HashMap<>();
        List<DeepSearchAdapter.ResultItem> dictHits = new ArrayList<>();
        int lexVerseRank = 0;
        for (DeepSearchAdapter.ResultItem lex : lexical) {
            if (lex.rootEntry != null) {
                if (dictHits.size() < 5) {
                    dictHits.add(new DeepSearchAdapter.ResultItem(
                            0, "Dictionary", 0, lex.text, "Lexical • Dictionary", 0.008f,
                            lex.titleOverride, lex.rootEntry));
                }
                continue;
            }
            if (lexVerseRank < 80) {
                Integer vid = verseKeyToId.get(lex.surahNumber * 1000 + lex.verseNumber);
                if (vid != null) {
                    rrfScores.merge(vid, 0.6f / (RRF_K + lexVerseRank + 1), Float::sum);
                    int dotIdx = lex.badge.indexOf("• ");
                    if (dotIdx >= 0) {
                        lexicalSources.putIfAbsent(vid, lex.badge.substring(dotIdx + 2));
                    }
                    lexVerseRank++;
                }
            }
        }

        String defaultLangKey = filterTranslations.isEmpty()
                ? userSettings.getTranslation()
                : filterTranslations.iterator().next();
        String lowerQuery = query.toLowerCase(Locale.ROOT).trim();
        String[] queryTokens = lowerQuery.split("\\s+");
        List<DeepSearchAdapter.ResultItem> results = new ArrayList<>();
        for (Map.Entry<Integer, Float> entry : rrfScores.entrySet()) {
            Verse v = verseMap.get(entry.getKey());
            if (v == null) continue;
            String surahName = surahNameMap.getOrDefault(v.surahNumber, "Surah " + v.surahNumber);
            String bestSrc = primarySource.get(v.id);
            String bestBin = primaryBin.get(v.id);

            String text = null;
            if ("verses_arabic.bin".equals(bestBin)) {
                text = v.arabic;
            } else if (bestBin != null && bestBin.startsWith("tafsir_")) {
                Map<Integer, String> tMap = getTafsirMap(bestBin.replace(".bin", ".md"));
                String rawTafsir = tMap.get(v.id);
                if (rawTafsir != null && !rawTafsir.isEmpty()) {
                    text = extractSnippet(rawTafsir, lowerQuery, queryTokens);
                }
            } else if ("verses_english_y.bin".equals(bestBin)) {
                text = v.getTranslation(UserSettings.TRANS_YUSUF_ALI);
            } else if (bestBin != null && bestBin.startsWith("verses_") && bestBin.endsWith(".bin")) {
                String k = bestBin.substring("verses_".length(), bestBin.length() - ".bin".length());
                text = v.getTranslation(k);
            }

            if (text == null || text.isEmpty()) {
                text = v.getTranslation(defaultLangKey);
                if (text == null || text.isEmpty()) text = v.english;
                if (text == null || text.isEmpty()) text = v.arabic;
            }

            float sim = bestSim.getOrDefault(v.id, 0f);
            int pct = Math.max(0, Math.min(100, Math.round(sim * 100f)));
            String badge;
            if (sim > 0f) {
                String sourceLabel = formatMatchedSources(bestSrc, allSources.get(v.id));
                badge = pct + "% AI • " + sourceLabel;
            } else {
                String lexSrc = lexicalSources.getOrDefault(v.id, UserSettings.getTranslationDisplayName(defaultLangKey));
                badge = "Lexical • " + lexSrc;
            }

            results.add(new DeepSearchAdapter.ResultItem(
                    v.surahNumber, surahName, v.verseNumber, text, badge, entry.getValue()));
        }

        results.addAll(dictHits);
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
