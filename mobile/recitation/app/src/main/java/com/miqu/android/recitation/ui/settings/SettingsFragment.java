package com.miqu.android.recitation.ui.settings;

import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.color.MaterialColors;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.TafsirRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.DialogSettingsPickerBinding;
import com.miqu.android.recitation.databinding.FragmentSettingsBinding;
import com.miqu.android.recitation.databinding.ItemSettingsPickerBinding;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.util.FontHelper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SettingsFragment extends Fragment {

    private interface OnOptionSelected {
        void onSelected(int position);
    }

    private static class OptionPair<T> {
        final String label;
        final T value;

        OptionPair(String label, T value) {
            this.label = label;
            this.value = value;
        }
    }

    private FragmentSettingsBinding binding;
    private UserSettings settings;

    private final OptionPair<String>[] translationOptions = new OptionPair[]{
            new OptionPair<>("English (Sahih International)", UserSettings.TRANS_ENGLISH),
            new OptionPair<>("Bengali (মুহিউদ্দীন খান / ইসলামিক ফাউন্ডেশন)", UserSettings.TRANS_BENGALI),
            new OptionPair<>("Urdu (احمد علی)", UserSettings.TRANS_URDU),
            new OptionPair<>("Indonesian (Bahasa Indonesia)", UserSettings.TRANS_INDONESIAN),
            new OptionPair<>("Assamese (অসমীয়া)", UserSettings.TRANS_ASSAMESE),
            new OptionPair<>("English (Abdullah Yusuf Ali)", UserSettings.TRANS_YUSUF_ALI)
    };

    private final Map<String, String> sampleTranslations = new HashMap<String, String>() {{
        put(UserSettings.TRANS_ENGLISH, "In the name of Allah, the Entirely Merciful, the Especially Merciful");
        put(UserSettings.TRANS_BENGALI, "শুরু করছি আল্লাহর নামে যিনি পরম করুণাময়, অতি দয়ালু।");
        put(UserSettings.TRANS_URDU, "اللہ کے نام سے جو رحمان و رحیم ہے");
        put(UserSettings.TRANS_INDONESIAN, "Dengan nama Allah Yang Maha Pengasih, Maha Penyayang");
        put(UserSettings.TRANS_ASSAMESE, "(আৰম্ভ কৰিছোঁ) পৰম কৰুণাময় পৰম দয়ালু আল্লাহৰ নামত।");
        put(UserSettings.TRANS_YUSUF_ALI, "In the name of Allah, Most Gracious, Most Merciful.");
    }};

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentSettingsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        settings = new UserSettings(requireContext());

        final int baseBottomPadding = binding.scrollSettings.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(binding.scrollSettings, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(
                    v.getPaddingLeft(),
                    v.getPaddingTop(),
                    v.getPaddingRight(),
                    baseBottomPadding + navBars.bottom);
            return insets;
        });

        setupReadingAndContent();
        setupTypographyAndPreview();
        setupAudioAndPlayback();
        updatePreview();
    }

    private void setupReadingAndContent() {
        // Primary Translation
        updateTranslationSummary();
        binding.rowTranslation.setOnClickListener(v -> {
            String[] labels = new String[translationOptions.length];
            int currentIdx = 0;
            for (int i = 0; i < translationOptions.length; i++) {
                labels[i] = translationOptions[i].label;
                if (translationOptions[i].value.equals(settings.getTranslation())) {
                    currentIdx = i;
                }
            }
            showPickerSheet(getString(R.string.settings_translation_title), labels, currentIdx, pos -> {
                settings.setTranslation(translationOptions[pos].value);
                updateTranslationSummary();
                updateTranslationFontSummary();
                updatePreview();
            });
        });

        // Default Tafsir
        updateTafsirSummary();
        binding.rowTafsir.setOnClickListener(v -> {
            List<TafsirRepository.TafsirBook> tafsirList = TafsirRepository.AVAILABLE_TAFSIRS;
            String[] labels = new String[tafsirList.size()];
            int currentIdx = 0;
            for (int i = 0; i < tafsirList.size(); i++) {
                labels[i] = tafsirList.get(i).displayName;
                if (tafsirList.get(i).fileName.equals(settings.getTafsir())) {
                    currentIdx = i;
                }
            }
            showPickerSheet(getString(R.string.settings_tafsir_title), labels, currentIdx, pos -> {
                settings.setTafsir(tafsirList.get(pos).fileName);
                updateTafsirSummary();
            });
        });

        // Show Arabic Text switch
        binding.switchSettingsShowArabic.setChecked(settings.isShowArabic());
        binding.rowShowArabic.setOnClickListener(v -> binding.switchSettingsShowArabic.toggle());
        binding.switchSettingsShowArabic.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!isChecked && !settings.isShowTranslation()) {
                binding.switchSettingsShowArabic.setChecked(true);
                return;
            }
            settings.setShowArabic(isChecked);
            updatePreview();
        });

        // Show Translation Text switch
        binding.switchSettingsShowTranslation.setChecked(settings.isShowTranslation());
        binding.rowShowTranslation.setOnClickListener(v -> binding.switchSettingsShowTranslation.toggle());
        binding.switchSettingsShowTranslation.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!isChecked && !settings.isShowArabic()) {
                binding.switchSettingsShowTranslation.setChecked(true);
                return;
            }
            settings.setShowTranslation(isChecked);
            updatePreview();
        });
    }

    private void setupTypographyAndPreview() {
        // Arabic Font
        updateArabicFontSummary();
        binding.rowFontArabic.setOnClickListener(v -> {
            List<FontHelper.FontOption> arabicFontList = FontHelper.ARABIC_FONTS;
            String[] labels = new String[arabicFontList.size()];
            int currentIdx = 0;
            for (int i = 0; i < arabicFontList.size(); i++) {
                labels[i] = arabicFontList.get(i).label;
                if (arabicFontList.get(i).key.equals(settings.getFontArabic())) {
                    currentIdx = i;
                }
            }
            showPickerSheet(getString(R.string.settings_font_arabic_title), labels, currentIdx, pos -> {
                settings.setFontArabic(arabicFontList.get(pos).key);
                updateArabicFontSummary();
                updatePreview();
            });
        });

        // Translation Font
        updateTranslationFontSummary();
        binding.rowFontTranslation.setOnClickListener(v -> {
            List<FontHelper.FontOption> fontList = FontHelper.getFontsForLanguage(settings.getTranslation());
            String[] labels = new String[fontList.size()];
            String currentSelectedKey = FontHelper.getSelectedFontForLanguage(settings, settings.getTranslation());
            int currentIdx = 0;
            for (int i = 0; i < fontList.size(); i++) {
                labels[i] = fontList.get(i).label;
                if (fontList.get(i).key.equals(currentSelectedKey)) {
                    currentIdx = i;
                }
            }
            showPickerSheet(getString(R.string.settings_font_translation_title), labels, currentIdx, pos -> {
                FontHelper.setSelectedFontForLanguage(settings, settings.getTranslation(), fontList.get(pos).key);
                updateTranslationFontSummary();
                updatePreview();
            });
        });

        // Arabic font size slider
        float arabicSize = settings.getArabicFontSize();
        binding.sliderArabicFontSize.setValue(arabicSize);
        binding.textArabicSizeValue.setText((int) arabicSize + " sp");
        binding.sliderArabicFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setArabicFontSize(value);
            binding.textArabicSizeValue.setText((int) value + " sp");
            updatePreview();
        });

        // Translation font size slider
        float transSize = settings.getTranslationFontSize();
        binding.sliderTranslationFontSize.setValue(transSize);
        binding.textTranslationSizeValue.setText((int) transSize + " sp");
        binding.sliderTranslationFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setTranslationFontSize(value);
            binding.textTranslationSizeValue.setText((int) value + " sp");
            updatePreview();
        });
    }

    private void setupAudioAndPlayback() {
        // Audio Mode segmented toggle group
        int curMode = settings.getAudioRecitationMode();
        if (curMode == 1) {
            binding.toggleAudioMode.check(R.id.btnModeTranslation);
        } else if (curMode == 2) {
            binding.toggleAudioMode.check(R.id.btnModeBoth);
        } else {
            binding.toggleAudioMode.check(R.id.btnModeArabic);
        }
        binding.layoutSettingsTranslationReciter.setVisibility(
                (curMode == 1 || curMode == 2) ? View.VISIBLE : View.GONE);

        binding.toggleAudioMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int mode = 0;
            if (checkedId == R.id.btnModeTranslation) {
                mode = 1;
            } else if (checkedId == R.id.btnModeBoth) {
                mode = 2;
            }
            settings.setAudioRecitationMode(mode);
            binding.layoutSettingsTranslationReciter.setVisibility(
                    (mode == 1 || mode == 2) ? View.VISIBLE : View.GONE);
        });

        // Arabic Reciter
        updateReciterSummary();
        binding.rowReciter.setOnClickListener(v -> {
            List<Reciter> arabicReciters = Reciter.ARABIC_RECITERS;
            String[] labels = new String[arabicReciters.size()];
            int currentIdx = 0;
            for (int i = 0; i < arabicReciters.size(); i++) {
                labels[i] = arabicReciters.get(i).name;
                if (arabicReciters.get(i).identifier.equals(settings.getReciterIdentifier())) {
                    currentIdx = i;
                }
            }
            showPickerSheet("Arabic Reciter (Qari)", labels, currentIdx, pos -> {
                settings.setReciterIdentifier(arabicReciters.get(pos).identifier);
                updateReciterSummary();
            });
        });

        // Translation Voice
        updateTranslationReciterSummary();
        binding.rowTranslationReciter.setOnClickListener(v -> {
            List<Reciter> transReciters = Reciter.TRANSLATION_RECITERS;
            String[] labels = new String[transReciters.size()];
            int currentIdx = 0;
            for (int i = 0; i < transReciters.size(); i++) {
                labels[i] = transReciters.get(i).name;
                if (transReciters.get(i).identifier.equals(settings.getTranslationReciterIdentifier())) {
                    currentIdx = i;
                }
            }
            showPickerSheet("Translation Voice", labels, currentIdx, pos -> {
                settings.setTranslationReciterIdentifier(transReciters.get(pos).identifier);
                updateTranslationReciterSummary();
            });
        });

        // Audio Quality (Bitrate)
        final int[] bitrates = {32, 48, 64, 128, 192};
        final String[] bitrateLabels = {"32 kbps", "48 kbps", "64 kbps", "128 kbps", "192 kbps"};
        updateBitrateSummary(bitrates, bitrateLabels);
        binding.rowBitrate.setOnClickListener(v -> {
            int currentIdx = 3;
            for (int i = 0; i < bitrates.length; i++) {
                if (bitrates[i] == settings.getArabicBitrate()) {
                    currentIdx = i;
                    break;
                }
            }
            showPickerSheet("Audio Quality (Bitrate)", bitrateLabels, currentIdx, pos -> {
                settings.setArabicBitrate(bitrates[pos]);
                updateBitrateSummary(bitrates, bitrateLabels);
            });
        });

        // Auto-play next surah switch
        binding.switchSettingsAutoplayNext.setChecked(settings.isAutoplayNextSurah());
        binding.rowAutoplayNext.setOnClickListener(v -> binding.switchSettingsAutoplayNext.toggle());
        binding.switchSettingsAutoplayNext.setOnCheckedChangeListener((buttonView, isChecked) ->
                settings.setAutoplayNextSurah(isChecked));
    }

    private void updateTranslationSummary() {
        String current = settings.getTranslation();
        for (OptionPair<String> option : translationOptions) {
            if (option.value.equals(current)) {
                binding.textCurrentTranslation.setText(option.label);
                return;
            }
        }
        binding.textCurrentTranslation.setText(translationOptions[0].label);
    }

    private void updateTafsirSummary() {
        String current = settings.getTafsir();
        for (TafsirRepository.TafsirBook book : TafsirRepository.AVAILABLE_TAFSIRS) {
            if (book.fileName.equals(current)) {
                binding.textCurrentTafsir.setText(book.displayName);
                return;
            }
        }
        if (!TafsirRepository.AVAILABLE_TAFSIRS.isEmpty()) {
            binding.textCurrentTafsir.setText(TafsirRepository.AVAILABLE_TAFSIRS.get(0).displayName);
        }
    }

    private void updateArabicFontSummary() {
        String current = settings.getFontArabic();
        for (FontHelper.FontOption font : FontHelper.ARABIC_FONTS) {
            if (font.key.equals(current)) {
                binding.textCurrentFontArabic.setText(font.label);
                return;
            }
        }
        if (!FontHelper.ARABIC_FONTS.isEmpty()) {
            binding.textCurrentFontArabic.setText(FontHelper.ARABIC_FONTS.get(0).label);
        }
    }

    private void updateTranslationFontSummary() {
        List<FontHelper.FontOption> fontList = FontHelper.getFontsForLanguage(settings.getTranslation());
        String currentKey = FontHelper.getSelectedFontForLanguage(settings, settings.getTranslation());
        for (FontHelper.FontOption font : fontList) {
            if (font.key.equals(currentKey)) {
                binding.textCurrentFontTranslation.setText(font.label);
                return;
            }
        }
        if (!fontList.isEmpty()) {
            binding.textCurrentFontTranslation.setText(fontList.get(0).label);
        }
    }

    private void updateReciterSummary() {
        String current = settings.getReciterIdentifier();
        for (Reciter reciter : Reciter.ARABIC_RECITERS) {
            if (reciter.identifier.equals(current)) {
                binding.textCurrentReciter.setText(reciter.name);
                return;
            }
        }
        if (!Reciter.ARABIC_RECITERS.isEmpty()) {
            binding.textCurrentReciter.setText(Reciter.ARABIC_RECITERS.get(0).name);
        }
    }

    private void updateTranslationReciterSummary() {
        String current = settings.getTranslationReciterIdentifier();
        for (Reciter reciter : Reciter.TRANSLATION_RECITERS) {
            if (reciter.identifier.equals(current)) {
                binding.textCurrentTranslationReciter.setText(reciter.name);
                return;
            }
        }
        if (!Reciter.TRANSLATION_RECITERS.isEmpty()) {
            binding.textCurrentTranslationReciter.setText(Reciter.TRANSLATION_RECITERS.get(0).name);
        }
    }

    private void updateBitrateSummary(int[] bitrates, String[] labels) {
        int current = settings.getArabicBitrate();
        for (int i = 0; i < bitrates.length; i++) {
            if (bitrates[i] == current) {
                binding.textCurrentBitrate.setText(labels[i]);
                return;
            }
        }
        binding.textCurrentBitrate.setText(labels[3]);
    }

    private void showPickerSheet(
            String title,
            String[] options,
            int selectedIndex,
            OnOptionSelected listener) {
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        DialogSettingsPickerBinding sheetBinding = DialogSettingsPickerBinding.inflate(getLayoutInflater());
        dialog.setContentView(sheetBinding.getRoot());

        sheetBinding.textPickerTitle.setText(title);
        sheetBinding.recyclerPickerOptions.setAdapter(new RecyclerView.Adapter<PickerViewHolder>() {
            @NonNull
            @Override
            public PickerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                ItemSettingsPickerBinding itemBinding = ItemSettingsPickerBinding.inflate(
                        LayoutInflater.from(parent.getContext()), parent, false);
                return new PickerViewHolder(itemBinding);
            }

            @Override
            public void onBindViewHolder(@NonNull PickerViewHolder holder, int position) {
                boolean isSelected = position == selectedIndex;
                holder.itemBinding.textOptionLabel.setText(options[position]);
                holder.itemBinding.iconOptionSelected.setVisibility(isSelected ? View.VISIBLE : View.GONE);

                int bgColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorPrimaryContainer)
                        : Color.TRANSPARENT;
                int textColor = isSelected
                        ? MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnPrimaryContainer)
                        : MaterialColors.getColor(holder.itemView, com.google.android.material.R.attr.colorOnSurface);

                holder.itemBinding.cardOption.setCardBackgroundColor(bgColor);
                holder.itemBinding.textOptionLabel.setTextColor(textColor);
                holder.itemBinding.cardOption.setOnClickListener(v -> {
                    dialog.dismiss();
                    listener.onSelected(position);
                });
            }

            @Override
            public int getItemCount() {
                return options.length;
            }
        });

        dialog.show();
    }

    private static class PickerViewHolder extends RecyclerView.ViewHolder {
        final ItemSettingsPickerBinding itemBinding;

        PickerViewHolder(ItemSettingsPickerBinding itemBinding) {
            super(itemBinding.getRoot());
            this.itemBinding = itemBinding;
        }
    }

    private void updatePreview() {
        binding.textArabicPreview.setVisibility(settings.isShowArabic() ? View.VISIBLE : View.GONE);
        binding.textArabicPreview.setTypeface(FontHelper.getArabicTypeface(requireContext()));
        binding.textArabicPreview.setTextSize(settings.getArabicFontSize());

        binding.textTranslationPreview.setVisibility(settings.isShowTranslation() ? View.VISIBLE : View.GONE);
        binding.textTranslationPreview.setTypeface(FontHelper.getTranslationTypeface(requireContext(), settings));
        binding.textTranslationPreview.setTextSize(settings.getTranslationFontSize());
        String sample = sampleTranslations.get(settings.getTranslation());
        if (sample == null) sample = sampleTranslations.get(UserSettings.TRANS_ENGLISH);
        binding.textTranslationPreview.setText(sample);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
