package com.miqu.android.recitation.ui.settings;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.miqu.android.recitation.data.TafsirRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.FragmentSettingsBinding;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.util.FontHelper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SettingsFragment extends Fragment {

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

        // Arabic Font dropdown
        List<FontHelper.FontOption> arabicFontList = FontHelper.ARABIC_FONTS;
        String[] arabicDisplayList = new String[arabicFontList.size()];
        int currentArabicIndex = 0;
        for (int i = 0; i < arabicFontList.size(); i++) {
            arabicDisplayList[i] = arabicFontList.get(i).label;
            if (arabicFontList.get(i).key.equals(settings.getFontArabic())) currentArabicIndex = i;
        }
        binding.dropdownFontArabic.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, arabicDisplayList));
        binding.dropdownFontArabic.setText(arabicDisplayList[currentArabicIndex], false);
        binding.dropdownFontArabic.setOnItemClickListener((parent, v, position, id) -> {
            settings.setFontArabic(arabicFontList.get(position).key);
            updatePreview();
        });

        // Translation dropdown
        String[] transDisplayList = new String[translationOptions.length];
        int currentTransIndex = 0;
        for (int i = 0; i < translationOptions.length; i++) {
            transDisplayList[i] = translationOptions[i].label;
            if (translationOptions[i].value.equals(settings.getTranslation())) currentTransIndex = i;
        }
        binding.dropdownTranslation.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, transDisplayList));
        binding.dropdownTranslation.setText(transDisplayList[currentTransIndex], false);
        binding.dropdownTranslation.setOnItemClickListener((parent, v, position, id) -> {
            settings.setTranslation(translationOptions[position].value);
            setupTranslationFontDropdown();
            updatePreview();
        });

        setupTranslationFontDropdown();

        // Tafsir dropdown
        List<TafsirRepository.TafsirBook> tafsirList = TafsirRepository.AVAILABLE_TAFSIRS;
        String[] tafsirDisplayList = new String[tafsirList.size()];
        int currentTafsirIndex = 0;
        for (int i = 0; i < tafsirList.size(); i++) {
            tafsirDisplayList[i] = tafsirList.get(i).displayName;
            if (tafsirList.get(i).fileName.equals(settings.getTafsir())) currentTafsirIndex = i;
        }
        binding.dropdownTafsir.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, tafsirDisplayList));
        binding.dropdownTafsir.setText(tafsirDisplayList[currentTafsirIndex], false);
        binding.dropdownTafsir.setOnItemClickListener((parent, v, position, id) ->
                settings.setTafsir(tafsirList.get(position).fileName));

        // Arabic font size slider
        binding.sliderArabicFontSize.setValue(settings.getArabicFontSize());
        binding.textFontSizeLabel.setText("Arabic Font Size (" + (int) settings.getArabicFontSize() + "sp)");
        binding.sliderArabicFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setArabicFontSize(value);
            binding.textFontSizeLabel.setText("Arabic Font Size (" + (int) value + "sp)");
            updatePreview();
        });

        // Translation font size slider
        binding.sliderTranslationFontSize.setValue(settings.getTranslationFontSize());
        binding.textTranslationFontSizeLabel.setText(
                "Translation Font Size (" + (int) settings.getTranslationFontSize() + "sp)");
        binding.sliderTranslationFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setTranslationFontSize(value);
            binding.textTranslationFontSizeLabel.setText("Translation Font Size (" + (int) value + "sp)");
            updatePreview();
        });

        // Text display switches
        binding.switchSettingsShowArabic.setChecked(settings.isShowArabic());
        binding.switchSettingsShowArabic.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!isChecked && !settings.isShowTranslation()) {
                binding.switchSettingsShowArabic.setChecked(true);
                return;
            }
            settings.setShowArabic(isChecked);
            updatePreview();
        });

        binding.switchSettingsShowTranslation.setChecked(settings.isShowTranslation());
        binding.switchSettingsShowTranslation.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!isChecked && !settings.isShowArabic()) {
                binding.switchSettingsShowTranslation.setChecked(true);
                return;
            }
            settings.setShowTranslation(isChecked);
            updatePreview();
        });

        // Arabic Reciter dropdown
        List<Reciter> arabicReciters = Reciter.ARABIC_RECITERS;
        String[] reciterNames = new String[arabicReciters.size()];
        int currentReciterIdx = 0;
        for (int i = 0; i < arabicReciters.size(); i++) {
            reciterNames[i] = arabicReciters.get(i).name;
            if (arabicReciters.get(i).identifier.equals(settings.getReciterIdentifier())) currentReciterIdx = i;
        }
        binding.dropdownSettingsReciter.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, reciterNames));
        binding.dropdownSettingsReciter.setText(reciterNames[currentReciterIdx], false);
        binding.dropdownSettingsReciter.setOnItemClickListener((parent, v, position, id) ->
                settings.setReciterIdentifier(arabicReciters.get(position).identifier));

        // Audio Mode dropdown
        OptionPair<Integer>[] audioModeOptions = new OptionPair[]{
                new OptionPair<>("Arabic Only", 0),
                new OptionPair<>("Translation Only", 1),
                new OptionPair<>("Both (Arabic + Translation)", 2)
        };
        String[] modeNames = new String[audioModeOptions.length];
        int currentModeIdx = 0;
        for (int i = 0; i < audioModeOptions.length; i++) {
            modeNames[i] = audioModeOptions[i].label;
            if (audioModeOptions[i].value == settings.getAudioRecitationMode()) currentModeIdx = i;
        }
        binding.dropdownSettingsAudioMode.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, modeNames));
        binding.dropdownSettingsAudioMode.setText(modeNames[currentModeIdx], false);
        int curMode = settings.getAudioRecitationMode();
        binding.layoutSettingsTranslationReciter.setVisibility(
                (curMode == 1 || curMode == 2) ? View.VISIBLE : View.GONE);
        binding.dropdownSettingsAudioMode.setOnItemClickListener((parent, v, position, id) -> {
            int mode = audioModeOptions[position].value;
            settings.setAudioRecitationMode(mode);
            binding.layoutSettingsTranslationReciter.setVisibility(
                    (mode == 1 || mode == 2) ? View.VISIBLE : View.GONE);
        });

        // Translation Reciter dropdown
        List<Reciter> transReciters = Reciter.TRANSLATION_RECITERS;
        String[] transReciterNames = new String[transReciters.size()];
        int currentTransReciterIdx = 0;
        for (int i = 0; i < transReciters.size(); i++) {
            transReciterNames[i] = transReciters.get(i).name;
            if (transReciters.get(i).identifier.equals(settings.getTranslationReciterIdentifier())) {
                currentTransReciterIdx = i;
            }
        }
        binding.dropdownSettingsTranslationReciter.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, transReciterNames));
        binding.dropdownSettingsTranslationReciter.setText(transReciterNames[currentTransReciterIdx], false);
        binding.dropdownSettingsTranslationReciter.setOnItemClickListener((parent, v, position, id) ->
                settings.setTranslationReciterIdentifier(transReciters.get(position).identifier));

        // Bitrate dropdown
        int[] bitrates = {32, 48, 64, 128, 192};
        String[] bitrateLabels = {"32 kbps", "48 kbps", "64 kbps", "128 kbps", "192 kbps"};
        int currentBitrateIdx = 3; // 128 default
        for (int i = 0; i < bitrates.length; i++) {
            if (bitrates[i] == settings.getArabicBitrate()) {
                currentBitrateIdx = i;
                break;
            }
        }
        binding.dropdownSettingsBitrate.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, bitrateLabels));
        binding.dropdownSettingsBitrate.setText(bitrateLabels[currentBitrateIdx], false);
        binding.dropdownSettingsBitrate.setOnItemClickListener((parent, v, position, id) ->
                settings.setArabicBitrate(bitrates[position]));

        // Auto-play next surah switch
        binding.switchSettingsAutoplayNext.setChecked(settings.isAutoplayNextSurah());
        binding.switchSettingsAutoplayNext.setOnCheckedChangeListener((buttonView, isChecked) ->
                settings.setAutoplayNextSurah(isChecked));

        updatePreview();
    }

    private void setupTranslationFontDropdown() {
        List<FontHelper.FontOption> fontList = FontHelper.getFontsForLanguage(settings.getTranslation());
        String[] displayList = new String[fontList.size()];
        String currentSelectedKey = FontHelper.getSelectedFontForLanguage(settings, settings.getTranslation());
        int selectedIndex = 0;
        for (int i = 0; i < fontList.size(); i++) {
            displayList[i] = fontList.get(i).label;
            if (fontList.get(i).key.equals(currentSelectedKey)) selectedIndex = i;
        }
        binding.dropdownFontTranslation.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, displayList));
        binding.dropdownFontTranslation.setText(displayList[selectedIndex], false);
        binding.dropdownFontTranslation.setOnItemClickListener((parent, v, position, id) -> {
            FontHelper.setSelectedFontForLanguage(settings, settings.getTranslation(), fontList.get(position).key);
            updatePreview();
        });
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
