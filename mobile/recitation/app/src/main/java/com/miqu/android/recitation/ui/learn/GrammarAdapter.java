package com.miqu.android.recitation.ui.learn;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.databinding.ItemGrammarRuleBinding;
import com.miqu.android.recitation.model.GrammarRule;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class GrammarAdapter extends RecyclerView.Adapter<GrammarAdapter.GrammarViewHolder> {

    private static final Pattern EXAMPLE_PAIR_PATTERN =
            Pattern.compile("([^(),;]+?)\\s*\\(([^()]+)\\)");

    private static final class TagPalette {
        @ColorInt final int lightBg;
        @ColorInt final int lightText;
        @ColorInt final int darkBg;
        @ColorInt final int darkText;

        TagPalette(String lightBgHex, String lightTextHex, String darkBgHex, String darkTextHex) {
            this.lightBg = Color.parseColor(lightBgHex);
            this.lightText = Color.parseColor(lightTextHex);
            this.darkBg = Color.parseColor(darkBgHex);
            this.darkText = Color.parseColor(darkTextHex);
        }
    }

    private static final TagPalette DEFAULT_PALETTE =
            new TagPalette("#E3ECF5", "#264B6E", "#1F3142", "#9CC2E6");

    private static final Map<String, TagPalette> TAG_PALETTES = new HashMap<>();

    static {
        // Core categories with distinct soft pastel tonal pills
        TagPalette emerald = new TagPalette("#DFF2E8", "#1B5E3F", "#1A3A2E", "#8ED6B5");
        TagPalette indigo = new TagPalette("#E4E7F8", "#313D8A", "#232946", "#AEB8F5");
        TagPalette amber = new TagPalette("#FBF0D9", "#8A5A00", "#3D2E14", "#F2C572");
        TagPalette teal = new TagPalette("#DDF2F2", "#0E5E5E", "#163838", "#80D6D6");
        TagPalette violet = new TagPalette("#EFE5F8", "#5A2D82", "#312042", "#CBA6F0");
        TagPalette sage = new TagPalette("#E8EFE0", "#3E5622", "#263319", "#B4D193");
        TagPalette rose = new TagPalette("#FCE6E2", "#8C3325", "#42201B", "#F2A89C");
        TagPalette clay = new TagPalette("#F9E8DC", "#7F3F1B", "#3D2314", "#EBB38E");
        TagPalette slate = DEFAULT_PALETTE;

        TAG_PALETTES.put("N", emerald);
        TAG_PALETTES.put("PN", indigo);
        TAG_PALETTES.put("V", amber);
        TAG_PALETTES.put("P", teal);
        TAG_PALETTES.put("PRON", violet);
        TAG_PALETTES.put("REL", violet);
        TAG_PALETTES.put("ADJ", sage);
        TAG_PALETTES.put("DET", sage);
        TAG_PALETTES.put("CONJ", rose);
        TAG_PALETTES.put("VOC", rose);
        TAG_PALETTES.put("NEG", clay);
        TAG_PALETTES.put("COND", clay);
        TAG_PALETTES.put("NOM", slate);
        TAG_PALETTES.put("ACC", slate);
        TAG_PALETTES.put("GEN", slate);
    }

    private final List<GrammarRule> rules;

    public GrammarAdapter(List<GrammarRule> rules) {
        this.rules = rules;
    }

    @NonNull
    @Override
    public GrammarViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemGrammarRuleBinding binding = ItemGrammarRuleBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new GrammarViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull GrammarViewHolder holder, int position) {
        holder.bind(rules.get(position));
    }

    @Override
    public int getItemCount() {
        return rules.size();
    }

    public static class GrammarViewHolder extends RecyclerView.ViewHolder {
        private final ItemGrammarRuleBinding binding;

        public GrammarViewHolder(ItemGrammarRuleBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(GrammarRule rule) {
            Context context = binding.getRoot().getContext();
            boolean isNight = (context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;

            TagPalette palette = TAG_PALETTES.getOrDefault(rule.tag, DEFAULT_PALETTE);
            if (palette == null) {
                palette = DEFAULT_PALETTE;
            }

            binding.textGrammarTagBadge.setText(rule.tag + " · " + rule.title);
            binding.textGrammarTagBadge.setTextColor(isNight ? palette.darkText : palette.lightText);

            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(isNight ? palette.darkBg : palette.lightBg);
            badgeBg.setCornerRadius(dpToPx(context, 100));
            binding.textGrammarTagBadge.setBackground(badgeBg);

            binding.textGrammarArabicName.setText(rule.arabicName);
            binding.textGrammarDescription.setText(rule.description);

            bindExampleChips(context, rule.example);
        }

        private void bindExampleChips(Context context, String examplesText) {
            binding.chipGroupGrammarExamples.removeAllViews();
            if (examplesText == null || examplesText.trim().isEmpty()) {
                binding.chipGroupGrammarExamples.setVisibility(View.GONE);
                return;
            }
            binding.chipGroupGrammarExamples.setVisibility(View.VISIBLE);

            Matcher matcher = EXAMPLE_PAIR_PATTERN.matcher(examplesText);
            boolean matchedAny = false;
            while (matcher.find()) {
                matchedAny = true;
                String arabic = matcher.group(1).trim();
                String english = matcher.group(2).trim();
                binding.chipGroupGrammarExamples.addView(
                        createExampleChip(context, arabic, english));
            }

            if (!matchedAny) {
                binding.chipGroupGrammarExamples.addView(
                        createExampleChip(context, examplesText.trim(), null));
            }
        }

        private View createExampleChip(Context context, String arabic, String english) {
            int chipBgColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorSurfaceContainerHigh);
            int chipStrokeColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorOutlineVariant);
            int primaryTextColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorOnSurface);
            int secondaryTextColor = MaterialColors.getColor(
                    binding.getRoot(), com.google.android.material.R.attr.colorOnSurfaceVariant);

            GradientDrawable chipBg = new GradientDrawable();
            chipBg.setColor(chipBgColor);
            chipBg.setCornerRadius(dpToPx(context, 10));
            chipBg.setStroke(Math.max(1, dpToPx(context, 1) / 2), chipStrokeColor);

            LinearLayout chip = new LinearLayout(context);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            // Force LTR order [Arabic] · [English] so RTL Arabic and LTR English never collide
            chip.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            chip.setBackground(chipBg);
            int padH = dpToPx(context, 10);
            int padV = dpToPx(context, 5);
            chip.setPadding(padH, padV, padH, padV);

            TextView arabicView = new TextView(context);
            arabicView.setText(arabic);
            arabicView.setTextDirection(View.TEXT_DIRECTION_RTL);
            arabicView.setTextColor(primaryTextColor);
            arabicView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            arabicView.setTypeface(arabicView.getTypeface(), Typeface.BOLD);
            chip.addView(arabicView);

            if (english != null && !english.isEmpty()) {
                TextView dotView = new TextView(context);
                dotView.setText(" · ");
                dotView.setTextColor(secondaryTextColor);
                dotView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                chip.addView(dotView);

                TextView englishView = new TextView(context);
                englishView.setText(english);
                englishView.setTextDirection(View.TEXT_DIRECTION_LTR);
                englishView.setTextColor(secondaryTextColor);
                englishView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                chip.addView(englishView);
            }

            return chip;
        }

        private static int dpToPx(Context context, int dp) {
            return Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()));
        }
    }
}
