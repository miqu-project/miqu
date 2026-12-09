package com.miqu.android.recitation.ui.learn;

import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.miqu.android.recitation.databinding.ActivityGrammarBinding;
import com.miqu.android.recitation.model.GrammarRule;

import java.util.Arrays;
import java.util.List;

public class GrammarActivity extends AppCompatActivity {

    public static final List<GrammarRule> GRAMMAR_RULES = Arrays.asList(
            new GrammarRule("N", "Noun", "اسم", "Names of entities, places, objects, concepts, or adjectives functioning as substantives.", "كِتَاب (book), أَرْض (earth), نُور (light)"),
            new GrammarRule("PN", "Proper Noun", "اسم علم", "Specific names of people, places, or divine names.", "ٱللَّه (Allah), مُحَمَّد (Muhammad), مَكَّة (Makkah)"),
            new GrammarRule("V", "Verb", "فعل", "Actions occurring in the past (Perfect/ماض), present/future (Imperfect/مضارع), or command (Imperative/أمر).", "قَالَ (he said), يَعْلَمُ (he knows), ٱقْرَأْ (read!)"),
            new GrammarRule("P", "Preposition", "حرف جر", "Particles that introduce nouns and place them in the genitive (مجرور) case.", "فِى (in), مِنْ (from), عَلَىٰ (upon), بِـ (with/by)"),
            new GrammarRule("PRON", "Pronoun", "ضمير", "Independent or attached pronouns representing persons, duals, or plurals.", "هُوَ (He), هُمْ (they), ـنَا (our/us), ـكُمْ (your)"),
            new GrammarRule("ADJ", "Adjective", "صفة", "Descriptive words following and agreeing in gender, number, and case with the noun.", "رَحِيم (Merciful), عَلِيم (All-Knowing), عَظِيم (Mighty)"),
            new GrammarRule("DET", "Definite Article", "أداة تعريف", "The prefix 'Al-' (ٱلْـ) making an indefinite noun definite.", "ٱلْكِتَابُ (The Book), ٱلْحَمْدُ (The Praise)"),
            new GrammarRule("CONJ", "Conjunction", "حرف عطف", "Connecting particles joining words, clauses, or sentences.", "وَ (and), فَـ (then/so), ثُمَّ (then afterwards)"),
            new GrammarRule("REL", "Relative Pronoun", "اسم موصول", "Pronouns connecting a relative clause to a preceding noun.", "ٱلَّذِى (who/which - sing.), ٱلَّذِينَ (those who - pl.)"),
            new GrammarRule("NEG", "Negative Particle", "حرف نفي", "Particles used to negate verbs, sentences, or nouns.", "لَا (no/not), مَا (not/what), لَمْ (did not), لَنْ (will not)"),
            new GrammarRule("COND", "Conditional Particle", "أداة شرط", "Particles introducing conditional statements.", "إِنْ (if), إِذَا (when/whenever), لَوْ (if it were)"),
            new GrammarRule("VOC", "Vocative Particle", "أداة نداء", "Calling particles used to address entities directly.", "يَـٰٓأَيُّهَا (O you!), يَـٰٓإِبْرَٰهِيمُ (O Abraham!)"),
            new GrammarRule("NOM", "Nominative Case", "حالة الرفع (مرفوع)", "Primary case for subjects (فَاعِل), topic (مُبْتَدَأ), and predicate (خَبَر). Usually marked with Dammah (-ُ).", "ٱللَّهُ (Allah is...); قَالَ رَجُلٌ (A man said)"),
            new GrammarRule("ACC", "Accusative Case", "حالة النصب (منصوب)", "Case for direct objects (مَفْعُول بِهِ), adverbs of time/place (ظَرْف), and predicates of Kaana.", "خَلَقَ ٱللَّهُ ٱلسَّمَـٰوَٰتِ (Allah created the heavens)"),
            new GrammarRule("GEN", "Genitive Case", "حالة الجر (مجرور)", "Case for nouns following prepositions or in possessive construct (مُضَاف إِلَيْهِ). Usually marked with Kasrah (-ِ).", "بِسْمِ ٱللَّهِ (In the name of Allah)")
    );

    private ActivityGrammarBinding binding;
    private GrammarAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityGrammarBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.recyclerViewGrammar, (v, insets) -> {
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

        adapter = new GrammarAdapter(GRAMMAR_RULES);
        binding.recyclerViewGrammar.setLayoutManager(new LinearLayoutManager(this));
        binding.recyclerViewGrammar.setAdapter(adapter);
    }
}
