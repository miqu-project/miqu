package com.miqu.android.recitation.ui.reader;

import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.data.QuranDatabaseHelper;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.databinding.ActivitySingleVerseAllTranslationsBinding;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.model.Verse;
import com.miqu.android.recitation.util.FontHelper;

public class SingleVerseAllTranslationsActivity extends AppCompatActivity {

    public static final String EXTRA_SURAH = "extra_surah";
    public static final String EXTRA_VERSE = "extra_verse";

    private ActivitySingleVerseAllTranslationsBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivitySingleVerseAllTranslationsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.scrollView, (v, insets) -> {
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

        int surahId = getIntent().getIntExtra(EXTRA_SURAH, 1);
        int verseNum = getIntent().getIntExtra(EXTRA_VERSE, 1);

        Surah surah = new SurahRepository(this).getSurahById(surahId);
        String surahName = surah != null ? surah.transliteration : "Surah " + surahId;
        binding.toolbar.setSubtitle(surahName + " • Ayah " + surahId + ":" + verseNum);

        Verse verse = QuranDatabaseHelper.getInstance(this).getVerseBySurahAndNumber(surahId, verseNum);
        if (verse == null) return;

        addSectionCard("Arabic", verse.arabic, true);
        addSectionCard("English (Saheeh International)", verse.english, false);
        addSectionCard("English (Abdullah Yusuf Ali)", verse.englishY, false);
        addSectionCard("English (Marmaduke Pickthall)", verse.englishPickthall, false);
        addSectionCard("English (M. H. Shakir)", verse.englishShakir, false);
        addSectionCard("Urdu", verse.urdu, true);
        addSectionCard("Bengali", verse.bengali, false);
        addSectionCard("Assamese", verse.assamese, false);
        addSectionCard("Indonesian (Bahasa Indonesia)", verse.indonesian, false);
    }

    private void addSectionCard(String title, String body, boolean rtl) {
        if (body == null || body.trim().isEmpty()) return;

        float density = getResources().getDisplayMetrics().density;
        MaterialCardView card = new MaterialCardView(this);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = (int) (12 * density);
        card.setLayoutParams(cardParams);
        card.setRadius(16 * density);
        card.setCardBackgroundColor(MaterialColors.getColor(
                card, com.google.android.material.R.attr.colorSurfaceContainerLow));

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * density);
        inner.setPadding(pad, pad, pad, pad);

        TextView label = new TextView(this);
        label.setText(title);
        label.setTextSize(13f);
        label.setTypeface(label.getTypeface(), android.graphics.Typeface.BOLD);
        label.setTextColor(MaterialColors.getColor(label, androidx.appcompat.R.attr.colorPrimary));
        inner.addView(label);

        TextView content = new TextView(this);
        content.setText(body);
        content.setTextIsSelectable(true);
        content.setTextColor(MaterialColors.getColor(
                content, com.google.android.material.R.attr.colorOnSurface));
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        textParams.topMargin = (int) (8 * density);
        content.setLayoutParams(textParams);
        if ("Arabic".equals(title)) {
            content.setTextSize(24f);
            content.setTypeface(FontHelper.getArabicTypeface(this));
            content.setGravity(Gravity.END);
            content.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
        } else if (rtl) {
            content.setTextSize(17f);
            content.setGravity(Gravity.END);
            content.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_END);
        } else {
            content.setTextSize(15f);
        }
        inner.addView(content);
        card.addView(inner);
        binding.containerTranslations.addView(card);
    }
}
