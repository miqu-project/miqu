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

import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.search.MiniLMEmbedder;
import com.miqu.android.recitation.data.search.VectorIndex;
import com.miqu.android.services.client.MiquServicesClient;
import com.google.android.material.sidesheet.SideSheetDialog;
import android.view.MenuItem;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONObject;
import com.miqu.android.recitation.databinding.ActivitySemanticSearchBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.TranslationEdition;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.ui.reader.ReaderActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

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

    private static final class TranslationMatch {
        final String text;
        final String translationKey;

        TranslationMatch(String text, String translationKey) {
            this.text = text;
            this.translationKey = translationKey;
        }
    }

    private static TranslationMatch pickBestTranslation(List<String> keywords, Verse v) {
        String[][] candidates = {
                {"", v.english, TranslationEdition.KEY_EN_SAHIH},
                {"Yusuf Ali: ", v.englishY, TranslationEdition.KEY_EN_YUSUF_ALI},
                {"Pickthall: ", v.englishPickthall, TranslationEdition.KEY_EN_PICKTHALL},
                {"Shakir: ", v.englishShakir, TranslationEdition.KEY_EN_SHAKIR}
        };
        int bestMatches = -1;
        String bestLabel = "";
        String bestText = "";
        String bestKey = TranslationEdition.KEY_EN_SAHIH;
        for (String[] c : candidates) {
            String text = c[1] != null ? c[1].trim() : "";
            if (text.isEmpty()) continue;
            int matches = countKeywordMatches(keywords, text);
            if (matches > bestMatches) {
                bestMatches = matches;
                bestLabel = c[0];
                bestText = text;
                bestKey = c[2];
            }
        }
        return new TranslationMatch(bestLabel + bestText, bestKey);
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

    // Silent query expansion rules loaded from R.raw.islamic_terms
    // (auto-copied from ../ml/semantic_search/islamic_terms.json by Gradle).
    private static final class TermRule {
        final Pattern pattern;
        final String canonical;

        TermRule(Pattern pattern, String canonical) {
            this.pattern = pattern;
            this.canonical = canonical;
        }
    }

    private static final Pattern NON_ALPHA_PATTERN = Pattern.compile("[^a-z]+");
    private static final Pattern WORD_TOKEN_PATTERN = Pattern.compile("[a-zA-Z]+");

    private void ensureTermRulesAndSpellVocab() {
        if (termRules != null && vocabFreq != null) return;
        List<TermRule> rules = new ArrayList<>();
        Set<String> extraWords = new HashSet<>();
        try (InputStream is = getResources().openRawResource(R.raw.islamic_terms)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            JSONObject root = new JSONObject(bos.toString(StandardCharsets.UTF_8.name()));
            JSONArray entries = root.optJSONArray("entries");
            if (entries != null) {
                for (int i = 0; i < entries.length(); i++) {
                    JSONObject entry = entries.getJSONObject(i);
                    JSONArray canonArr = entry.optJSONArray("canonical");
                    JSONArray aliasArr = entry.optJSONArray("aliases");
                    if (canonArr == null || aliasArr == null) continue;

                    StringBuilder canonBuilder = new StringBuilder();
                    int canonLimit = Math.min(2, canonArr.length());
                    for (int c = 0; c < canonLimit; c++) {
                        String val = canonArr.optString(c, "").trim();
                        if (!val.isEmpty()) {
                            if (canonBuilder.length() > 0) canonBuilder.append(' ');
                            canonBuilder.append(val);
                        }
                    }
                    String canon = canonBuilder.toString();
                    for (int c = 0; c < canonArr.length(); c++) {
                        collectAlphaWords(canonArr.optString(c, ""), extraWords);
                    }

                    List<String> aliases = new ArrayList<>();
                    for (int a = 0; a < aliasArr.length(); a++) {
                        String val = aliasArr.optString(a, "").trim();
                        if (!val.isEmpty()) {
                            aliases.add(val);
                            collectAlphaWords(val, extraWords);
                        }
                    }
                    if (canon.isEmpty() || aliases.isEmpty()) continue;

                    aliases.sort((x, y) -> Integer.compare(y.length(), x.length()));
                    StringBuilder pat = new StringBuilder("\\b(");
                    for (int a = 0; a < aliases.size(); a++) {
                        if (a > 0) pat.append('|');
                        pat.append(Pattern.quote(aliases.get(a)));
                    }
                    pat.append(")\\b");
                    rules.add(new TermRule(Pattern.compile(pat.toString(), Pattern.CASE_INSENSITIVE), canon));
                }
            }
        } catch (Exception ignored) {
        }
        termRules = rules;

        Map<String, Integer> freq = quranDb.getEnglishWordFrequencies();
        for (String w : extraWords) {
            if (!freq.containsKey(w)) {
                freq.put(w, 10);
            }
        }
        Map<Integer, List<String>> byLen = new HashMap<>();
        for (String w : freq.keySet()) {
            byLen.computeIfAbsent(w.length(), k -> new ArrayList<>()).add(w);
        }
        vocabFreq = freq;
        vocabByLength = byLen;
    }

    private static void collectAlphaWords(String phrase, Set<String> out) {
        if (phrase == null || phrase.isEmpty()) return;
        for (String w : NON_ALPHA_PATTERN.split(phrase.toLowerCase(Locale.ROOT))) {
            if (w.length() >= 4) {
                out.add(w);
            }
        }
    }

    private static int damerauLevenshtein(String a, String b, int maxDist) {
        int la = a.length();
        int lb = b.length();
        if (Math.abs(la - lb) > maxDist) return maxDist + 1;
        int[][] dp = new int[la + 1][lb + 1];
        for (int i = 0; i <= la; i++) dp[i][0] = i;
        for (int j = 0; j <= lb; j++) dp[0][j] = j;
        for (int i = 1; i <= la; i++) {
            int rowMin = maxDist + 1;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= lb; j++) {
                char cb = b.charAt(j - 1);
                int cost = ca == cb ? 0 : 1;
                int val = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && ca == b.charAt(j - 2) && a.charAt(i - 2) == cb) {
                    val = Math.min(val, dp[i - 2][j - 2] + 1);
                }
                dp[i][j] = val;
                if (val < rowMin) rowMin = val;
            }
            if (rowMin > maxDist) return maxDist + 1;
        }
        return dp[la][lb];
    }

    private String correctWord(String word) {
        String lower = word.toLowerCase(Locale.ROOT);
        int len = lower.length();
        if (len < 4 || vocabFreq == null || vocabFreq.containsKey(lower) || STOPWORDS.contains(lower)) {
            return word;
        }
        int maxDist = len >= 7 ? 2 : 1;
        String best = null;
        int bestDist = maxDist + 1;
        boolean bestSameFirst = false;
        int bestFreq = -1;
        char first = lower.charAt(0);
        for (int targetLen = len - maxDist; targetLen <= len + maxDist; targetLen++) {
            List<String> bucket = vocabByLength.get(targetLen);
            if (bucket == null) continue;
            for (String cand : bucket) {
                int d = damerauLevenshtein(lower, cand, Math.min(maxDist, bestDist));
                if (d > maxDist || d > bestDist) continue;
                boolean sameFirst = cand.charAt(0) == first;
                int f = vocabFreq.getOrDefault(cand, 0);
                boolean better = false;
                if (d < bestDist) {
                    better = true;
                } else if (d == bestDist) {
                    if (sameFirst && !bestSameFirst) {
                        better = true;
                    } else if (sameFirst == bestSameFirst && f > bestFreq) {
                        better = true;
                    }
                }
                if (better) {
                    best = cand;
                    bestDist = d;
                    bestSameFirst = sameFirst;
                    bestFreq = f;
                }
            }
        }
        return best != null ? best : word;
    }

    private String correctQuerySpelling(String query) {
        if (vocabFreq == null || query == null || query.isEmpty()) return query;
        java.util.regex.Matcher m = WORD_TOKEN_PATTERN.matcher(query);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String fixed = correctWord(m.group());
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(fixed));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private String expandIslamicTerms(String query) {
        if (termRules == null || termRules.isEmpty()) return query;
        String lower = query.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(query);
        for (TermRule rule : termRules) {
            if (rule.pattern.matcher(query).find()
                    && !lower.contains(rule.canonical.toLowerCase(Locale.ROOT))) {
                out.append(' ').append(rule.canonical);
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
    private List<TermRule> termRules;
    private Map<String, Integer> vocabFreq;
    private Map<Integer, List<String>> vocabByLength;
    private final Map<Integer, String> surahNameMap = new HashMap<>();

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService aiExecutor = Executors.newSingleThreadExecutor();
    private final AtomicInteger searchGeneration = new AtomicInteger(0);
    private Future<?> activeSearchFuture;
    private String currentQuery = "";
    private List<SemanticSearchAdapter.ResultItem> currentResults = new ArrayList<>();
    private MiquServicesClient.AiConnection aiConn;
    private MenuItem summariseMenuItem;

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
        binding.toolbar.inflateMenu(R.menu.menu_semantic_search);
        summariseMenuItem = binding.toolbar.getMenu().findItem(R.id.action_summarise);
        binding.toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_summarise) {
                openSummariseSheet();
                return true;
            }
            return false;
        });

        aiConn = new MiquServicesClient.AiConnection(this);
        aiConn.bind();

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
            if (item.translationKey != null && !item.translationKey.isEmpty()) {
                intent.putExtra(ReaderActivity.EXTRA_OVERRIDE_TRANSLATION, item.translationKey);
                intent.putExtra(ReaderActivity.EXTRA_FORCE_SHOW_TRANSLATION, true);
                intent.putExtra(ReaderActivity.EXTRA_FORCE_HIDE_ARABIC, true);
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
        if (aiConn != null) {
            aiConn.close();
            aiConn = null;
        }
        aiExecutor.shutdownNow();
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
                ensureTermRulesAndSpellVocab();
                if (isCancelled(gen)) return;

                String correctedQuery = correctQuerySpelling(query);
                String expandedQuery = expandIslamicTerms(correctedQuery);
                List<String> keywords = extractKeywords(correctedQuery);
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

                    TranslationMatch match = pickBestTranslation(keywords, v);

                    String badge = String.format(Locale.ROOT, "%.0f%%", finalScore * 100f);
                    items.add(new SemanticSearchAdapter.ResultItem(
                            v.surahNumber, surahName, v.verseNumber, match.text, badge, finalScore, match.translationKey));
                }
                items.sort((a, b) -> Float.compare(b.score, a.score));
                final List<SemanticSearchAdapter.ResultItem> finalItems =
                        items.size() > TOP_K ? new ArrayList<>(items.subList(0, TOP_K)) : items;

                if (isCancelled(gen)) return;
                runOnUiThread(() -> {
                    if (isCancelled(gen)) return;
                    showLoading(false, null);
                    currentResults = new ArrayList<>(finalItems);
                    if (summariseMenuItem != null) {
                        summariseMenuItem.setEnabled(!currentResults.isEmpty());
                    }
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
            if (summariseMenuItem != null) {
                summariseMenuItem.setEnabled(false);
            }
        }
    }

    private void openSummariseSheet() {
        if (currentResults == null || currentResults.isEmpty()) {
            Toast.makeText(this, "Search first to summarise results.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!MiquServicesClient.isInstalled(this)) {
            Toast.makeText(this, MiquServicesClient.MSG_INSTALL_REQUIRED, Toast.LENGTH_LONG).show();
            return;
        }

        StringBuilder prompt = new StringBuilder();
        prompt.append("i searched quran for '").append(currentQuery)
                .append("' and found the following results:\n\n");
        for (SemanticSearchAdapter.ResultItem item : currentResults) {
            prompt.append(item.surahName)
                    .append(" ")
                    .append(item.surahNumber)
                    .append(":")
                    .append(item.verseNumber)
                    .append(" — ")
                    .append(item.text)
                    .append("\n");
        }
        prompt.append("\nNow please summarise");
        final String finalPrompt = prompt.toString();

        SideSheetDialog dialog = new SideSheetDialog(this);
        dialog.setCanceledOnTouchOutside(false);
        int pad = (int) (18 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));
        root.setPadding(pad, pad, pad, pad);

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(pad, pad + bars.top, pad, pad + bars.bottom);
            return insets;
        });

        TextView title = new TextView(this);
        title.setText("AI Summary");
        title.setTextSize(18f);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        root.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Connecting to Miqu Services...");
        subtitle.setTextSize(12f);
        subtitle.setAlpha(0.75f);
        subtitle.setPadding(0, pad / 4, 0, pad / 2);
        root.addView(subtitle);

        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        TextView body = new TextView(this);
        body.setText("Summarising " + currentResults.size() + " verses...");
        body.setTextSize(14.5f);
        body.setTextIsSelectable(true);
        body.setLineSpacing(0f, 1.25f);
        scroll.addView(body);
        root.addView(scroll, scrollLp);

        com.google.android.material.button.MaterialButton closeBtn =
                new com.google.android.material.button.MaterialButton(this);
        closeBtn.setText("Close");
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = pad / 2;
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        root.addView(closeBtn, btnLp);

        dialog.setContentView(root);

        final String reqId = "rec_sum_" + System.nanoTime();
        final StringBuilder acc = new StringBuilder();
        final boolean[] dismissed = {false};

        dialog.setOnDismissListener(d -> {
            dismissed[0] = true;
            if (aiConn != null) {
                aiConn.cancel(reqId);
            }
        });
        dialog.show();

        aiExecutor.execute(() -> {
            if (dismissed[0]) return;
            try {
                JSONObject status = new JSONObject(aiConn.getStatusJson(8_000L));
                if (!status.optBoolean("configured", false)) {
                    runOnUiThread(() -> {
                        if (dismissed[0]) return;
                        subtitle.setText("Not configured");
                        body.setText("No LLM is configured in Miqu Services. Open Miqu Services → AI Provider to choose a cloud provider or Local / Custom.");
                    });
                    return;
                }
                String src = status.optString("source", "AI");
                String mdl = status.optString("model", "");
                String label = mdl.isEmpty() ? src : (src + " · " + mdl);
                runOnUiThread(() -> {
                    if (!dismissed[0]) subtitle.setText(label);
                });

                String messagesJson = new JSONArray()
                        .put(new JSONObject().put("role", "user").put("content", finalPrompt))
                        .toString();

                aiConn.chatStream(reqId, messagesJson, "", 8_000L, new MiquServicesClient.AiStreamListener() {
                    @Override
                    public void onModelResolved(String source, String model, boolean isLocal) {
                        String lbl = model.isEmpty() ? source : (source + " · " + model);
                        runOnUiThread(() -> {
                            if (!dismissed[0]) subtitle.setText(lbl);
                        });
                    }

                    @Override
                    public void onChunk(String delta) {
                        acc.append(delta);
                        String snap = acc.toString();
                        runOnUiThread(() -> {
                            if (!dismissed[0]) body.setText(snap);
                        });
                    }

                    @Override
                    public void onDone() {
                        String finalTxt = acc.toString().trim();
                        runOnUiThread(() -> {
                            if (!dismissed[0]) {
                                body.setText(finalTxt.isEmpty() ? "(No response)" : finalTxt);
                            }
                        });
                    }

                    @Override
                    public void onError(String error) {
                        String txt = acc.length() > 0 ? acc + "\n\n" + error : error;
                        runOnUiThread(() -> {
                            if (!dismissed[0]) body.setText(txt);
                        });
                    }
                });
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Unable to connect to Miqu Services AI";
                runOnUiThread(() -> {
                    if (!dismissed[0]) {
                        subtitle.setText("Error");
                        body.setText(msg);
                    }
                });
            }
        });
    }
}
