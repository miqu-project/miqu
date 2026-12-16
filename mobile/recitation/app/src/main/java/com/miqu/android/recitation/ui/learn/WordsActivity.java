package com.miqu.android.recitation.ui.learn;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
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
import com.miqu.android.recitation.databinding.ActivityWordsBinding;
import com.miqu.android.recitation.model.QuranWord;
import com.miqu.android.recitation.model.RootEntry;
import com.miqu.android.recitation.ui.lexicon.RootDetailActivity;
import com.miqu.android.recitation.ui.reader.WordOccurrencesActivity;

import java.util.Collections;
import java.util.List;

public class WordsActivity extends AppCompatActivity {

    private ActivityWordsBinding binding;
    private RootsDatabaseHelper rootsDbHelper;
    private WordsAdapter adapter;
    private List<QuranWord> allWords = Collections.emptyList();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityWordsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.recyclerViewWords, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            int bottomPadding = Math.max(navBars.bottom, ime.bottom) + 24;
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), bottomPadding);
            return insets;
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finish();
            }
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        rootsDbHelper = RootsDatabaseHelper.getInstance(this);
        LexiconRepository lexiconRepo = new LexiconRepository(this);
        adapter = new WordsAdapter(new WordsAdapter.OnWordActionListener() {
            @Override
            public void onOccurrencesClick(QuranWord word) {
                Intent intent = new Intent(WordsActivity.this, WordOccurrencesActivity.class);
                intent.putExtra(WordOccurrencesActivity.EXTRA_ARABIC_WORD, word.arabic);
                intent.putExtra(WordOccurrencesActivity.EXTRA_ROOT, word.root);
                startActivity(intent);
            }

            @Override
            public void onRootClick(String root) {
                RootEntry entry = lexiconRepo.getRootEntry(root);
                Intent intent = new Intent(WordsActivity.this, RootDetailActivity.class);
                intent.putExtra(RootDetailActivity.EXTRA_ROOT, root);
                intent.putExtra(RootDetailActivity.EXTRA_DEFINITION, entry != null ? entry.definition : "");
                startActivity(intent);
            }
        });

        binding.recyclerViewWords.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerViewWords.setAdapter(adapter);

        binding.searchWordsEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                filterWords(s != null ? s.toString().trim() : "");
            }
        });

        loadWordsData();
    }

    private void loadWordsData() {
        new Thread(() -> {
            allWords = rootsDbHelper.getUniqueWords(null, 400);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                String current = binding.searchWordsEditText.getText() != null
                        ? binding.searchWordsEditText.getText().toString().trim()
                        : "";
                filterWords(current);
            });
        }, "words-activity-loader").start();
    }

    private void filterWords(String query) {
        if (query.trim().isEmpty()) {
            adapter.submitList(allWords);
            binding.textWordsEmpty.setVisibility(allWords.isEmpty() ? View.VISIBLE : View.GONE);
        } else {
            new Thread(() -> {
                List<QuranWord> results = rootsDbHelper.getUniqueWords(query, 200);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    adapter.submitList(results);
                    binding.textWordsEmpty.setVisibility(results.isEmpty() ? View.VISIBLE : View.GONE);
                });
            }, "words-activity-search").start();
        }
    }
}
