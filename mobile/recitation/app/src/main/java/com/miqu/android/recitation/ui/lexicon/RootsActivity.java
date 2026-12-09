package com.miqu.android.recitation.ui.lexicon;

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
import com.miqu.android.recitation.databinding.ActivityRootsBinding;
import com.miqu.android.recitation.model.RootEntry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class RootsActivity extends AppCompatActivity {

    private ActivityRootsBinding binding;
    private RootsDatabaseHelper rootsDbHelper;
    private LexiconRepository lexiconRepo;
    private LexiconAdapter adapter;
    private List<RootEntry> allRoots = Collections.emptyList();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityRootsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.recyclerViewRoots, (v, insets) -> {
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
        lexiconRepo = new LexiconRepository(this);
        adapter = new LexiconAdapter(entry -> {
            Intent intent = new Intent(this, RootDetailActivity.class);
            intent.putExtra(RootDetailActivity.EXTRA_ROOT, entry.root);
            intent.putExtra(RootDetailActivity.EXTRA_DEFINITION, entry.definition);
            startActivity(intent);
        });

        binding.recyclerViewRoots.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerViewRoots.setAdapter(adapter);

        binding.searchRootsEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                filterRoots(s != null ? s.toString().trim() : "");
            }
        });

        loadRootsData();
    }

    private void loadRootsData() {
        new Thread(() -> {
            List<RootEntry> dbRoots = rootsDbHelper.getRootsByFrequency(null, 2000);
            List<RootEntry> enriched = new ArrayList<>(dbRoots.size());
            for (RootEntry entry : dbRoots) {
                RootEntry lex = lexiconRepo.getRootEntry(entry.root);
                String def = lex != null ? lex.definition : "";
                enriched.add(new RootEntry(entry.root, def, entry.occurrencesCount));
            }
            allRoots = enriched;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                String current = binding.searchRootsEditText.getText() != null
                        ? binding.searchRootsEditText.getText().toString().trim()
                        : "";
                filterRoots(current);
            });
        }, "roots-activity-loader").start();
    }

    private void filterRoots(String query) {
        List<RootEntry> filtered;
        if (query.trim().isEmpty()) {
            filtered = allRoots;
        } else {
            String lowerQ = query.toLowerCase(Locale.ROOT);
            filtered = new ArrayList<>();
            for (RootEntry entry : allRoots) {
                if (entry.root.contains(query)
                        || entry.definition.toLowerCase(Locale.ROOT).contains(lowerQ)) {
                    filtered.add(entry);
                }
            }
        }
        adapter.submitList(filtered);
        binding.textRootsEmpty.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
    }
}
