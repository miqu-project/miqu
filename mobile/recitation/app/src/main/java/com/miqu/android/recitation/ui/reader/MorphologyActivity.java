package com.miqu.android.recitation.ui.reader;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.miqu.android.recitation.data.LexiconRepository;
import com.miqu.android.recitation.data.RootsDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.databinding.ActivityMorphologyBinding;
import com.miqu.android.recitation.model.CorpusSegment;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.WordRoot;
import com.miqu.android.recitation.ui.lexicon.RootDetailActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class MorphologyActivity extends AppCompatActivity {

    public static final String EXTRA_SURAH = "extra_surah";
    public static final String EXTRA_VERSE = "extra_verse";

    private ActivityMorphologyBinding binding;
    private MorphologyWordAdapter adapter;
    private RootsDatabaseHelper rootsDbHelper;
    private LexiconRepository lexiconRepo;
    private SurahRepository surahRepo;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityMorphologyBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.textMorphologyAttribution, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), navBars.bottom);
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        int surah = getIntent().getIntExtra(EXTRA_SURAH, 1);
        int verse = getIntent().getIntExtra(EXTRA_VERSE, 1);

        surahRepo = new SurahRepository(this);
        Surah surahItem = surahRepo.getSurahById(surah);
        binding.toolbar.setTitle("Word Morphology");
        binding.toolbar.setSubtitle(
                (surahItem != null ? surahItem.transliteration : "Surah " + surah) + " • Ayah " + verse);

        binding.textMorphologyAttribution.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("http://corpus.quran.com")));
            } catch (Exception ignored) {
            }
        });

        rootsDbHelper = RootsDatabaseHelper.getInstance(this);
        lexiconRepo = new LexiconRepository(this);

        adapter = new MorphologyWordAdapter(
                root -> {
                    RootEntry entry = lexiconRepo.getRootEntry(root);
                    Intent intent = new Intent(this, RootDetailActivity.class);
                    intent.putExtra(RootDetailActivity.EXTRA_ROOT, root);
                    intent.putExtra(RootDetailActivity.EXTRA_DEFINITION, entry != null ? entry.definition : "");
                    startActivity(intent);
                },
                word -> {
                    Intent intent = new Intent(this, WordOccurrencesActivity.class);
                    intent.putExtra(WordOccurrencesActivity.EXTRA_ARABIC_WORD, word.arabic);
                    intent.putExtra(WordOccurrencesActivity.EXTRA_CURRENT_MEANING, word.english);
                    intent.putExtra(WordOccurrencesActivity.EXTRA_ROOT, word.root);
                    startActivity(intent);
                }
        );

        binding.recyclerViewWords.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerViewWords.setAdapter(adapter);

        binding.progressBar.setVisibility(View.VISIBLE);
        new Thread(() -> {
            List<WordRoot> words = rootsDbHelper.getWordsForVerse(surah, verse);
            Map<Integer, List<CorpusSegment>> segmentsMap =
                    rootsDbHelper.getCorpusSegmentsForVerse(surah, verse);
            List<MorphologyWordAdapter.WordWithGrammar> combined = new ArrayList<>(words.size());
            for (WordRoot word : words) {
                List<CorpusSegment> segs = segmentsMap.get(word.position);
                combined.add(new MorphologyWordAdapter.WordWithGrammar(
                        word, segs != null ? segs : Collections.emptyList()));
            }
            runOnUiThread(() -> {
                binding.progressBar.setVisibility(View.GONE);
                adapter.submitList(combined);
            });
        }, "verse-words-loader").start();
    }
}
