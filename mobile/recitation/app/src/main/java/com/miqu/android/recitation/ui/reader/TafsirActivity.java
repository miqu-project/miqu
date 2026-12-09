package com.miqu.android.recitation.ui.reader;

import android.os.Bundle;
import android.widget.ArrayAdapter;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.viewpager2.widget.ViewPager2;

import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.data.TafsirRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.ActivityTafsirBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;

import java.util.Collections;
import java.util.List;

import io.noties.markwon.Markwon;

public class TafsirActivity extends AppCompatActivity {

    public static final String EXTRA_SURAH = "extra_surah";
    public static final String EXTRA_VERSE = "extra_verse";
    public static final String EXTRA_GLOBAL_ID = "extra_global_id";

    private ActivityTafsirBinding binding;
    private TafsirRepository tafsirRepo;
    private UserSettings userSettings;
    private SurahRepository surahRepo;
    private QuranDatabaseHelper quranDbHelper;
    private Markwon markwon;
    private TafsirPagerAdapter pagerAdapter;

    private List<Verse> verses = Collections.emptyList();
    private String selectedTafsirFile = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityTafsirBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.viewPagerTafsir, (v, insets) -> {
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
        int targetVerse = getIntent().getIntExtra(EXTRA_VERSE, 1);

        surahRepo = new SurahRepository(this);
        Surah surahItem = surahRepo.getSurahById(surah);
        final String surahName = surahItem != null ? surahItem.transliteration : "Surah " + surah;
        binding.toolbar.setTitle("Tafsir");
        binding.toolbar.setSubtitle(surahName + " • Ayah " + targetVerse);

        tafsirRepo = new TafsirRepository(this);
        userSettings = new UserSettings(this);
        quranDbHelper = QuranDatabaseHelper.getInstance(this);
        markwon = Markwon.create(this);
        selectedTafsirFile = userSettings.getTafsir();

        List<TafsirRepository.TafsirBook> tafsirBooks = TafsirRepository.AVAILABLE_TAFSIRS;
        String[] displayList = new String[tafsirBooks.size()];
        int currentIndex = 0;
        for (int i = 0; i < tafsirBooks.size(); i++) {
            displayList[i] = tafsirBooks.get(i).displayName;
            if (tafsirBooks.get(i).fileName.equals(selectedTafsirFile)) currentIndex = i;
        }
        binding.dropdownTafsirSelector.setAdapter(new ArrayAdapter<>(
                this, android.R.layout.simple_dropdown_item_1line, displayList));
        binding.dropdownTafsirSelector.setText(displayList[currentIndex], false);

        binding.dropdownTafsirSelector.setOnItemClickListener((parent, v, position, id) -> {
            selectedTafsirFile = tafsirBooks.get(position).fileName;
            userSettings.setTafsir(selectedTafsirFile);
            if (pagerAdapter != null) {
                pagerAdapter.currentTafsirFile = selectedTafsirFile;
                pagerAdapter.notifyDataSetChanged();
            }
        });

        new Thread(() -> {
            verses = quranDbHelper.getVersesForSurah(surah);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;

                pagerAdapter = new TafsirPagerAdapter(
                        this, verses, tafsirRepo, markwon, userSettings, selectedTafsirFile);

                binding.viewPagerTafsir.setAdapter(pagerAdapter);
                binding.viewPagerTafsir.setOffscreenPageLimit(1);

                int initialPos = 0;
                for (int i = 0; i < verses.size(); i++) {
                    if (verses.get(i).verseNumber == targetVerse) {
                        initialPos = i;
                        break;
                    }
                }
                binding.viewPagerTafsir.setCurrentItem(initialPos, false);

                if (!verses.isEmpty()) {
                    Verse activeVerse = verses.get(initialPos);
                    binding.toolbar.setSubtitle(
                            surahName + " • Ayah " + activeVerse.verseNumber + " of " + verses.size());
                }

                binding.viewPagerTafsir.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
                    @Override
                    public void onPageSelected(int position) {
                        super.onPageSelected(position);
                        if (position >= 0 && position < verses.size()) {
                            Verse verse = verses.get(position);
                            binding.toolbar.setSubtitle(
                                    surahName + " • Ayah " + verse.verseNumber + " of " + verses.size());
                        }
                    }
                });
            });
        }, "tafsir-verses-loader").start();
    }
}
