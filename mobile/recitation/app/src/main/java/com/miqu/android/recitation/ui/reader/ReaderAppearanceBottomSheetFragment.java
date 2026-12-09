package com.miqu.android.recitation.ui.reader;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.BottomSheetReaderAppearanceBinding;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.ui.settings.SettingsActivity;
import com.miqu.android.recitation.util.FontHelper;

import java.util.List;

public class ReaderAppearanceBottomSheetFragment extends BottomSheetDialogFragment {

    public interface OnAppearanceChangedListener {
        void onAppearanceChanged();
    }

    private static class OptionPair<T> {
        final String label;
        final T value;

        OptionPair(String label, T value) {
            this.label = label;
            this.value = value;
        }
    }

    private BottomSheetReaderAppearanceBinding binding;
    private UserSettings settings;
    private OnAppearanceChangedListener onAppearanceChanged;

    private final OptionPair<String>[] translationOptions = new OptionPair[]{
            new OptionPair<>("English (Sahih International)", UserSettings.TRANS_ENGLISH),
            new OptionPair<>("Bengali (মুহিউদ্দীন খান / ইসলামিক ফাউন্ডেশন)", UserSettings.TRANS_BENGALI),
            new OptionPair<>("Urdu (احمد علی)", UserSettings.TRANS_URDU),
            new OptionPair<>("Indonesian (Bahasa Indonesia)", UserSettings.TRANS_INDONESIAN),
            new OptionPair<>("Assamese (অসমীয়া)", UserSettings.TRANS_ASSAMESE),
            new OptionPair<>("English (Abdullah Yusuf Ali)", UserSettings.TRANS_YUSUF_ALI)
    };

    private final OptionPair<Integer>[] audioModes = new OptionPair[]{
            new OptionPair<>("Arabic Only", 0),
            new OptionPair<>("Translation Only", 1),
            new OptionPair<>("Both (Arabic + Translation)", 2)
    };

    public ReaderAppearanceBottomSheetFragment() {}

    public ReaderAppearanceBottomSheetFragment(OnAppearanceChangedListener onAppearanceChanged) {
        this.onAppearanceChanged = onAppearanceChanged;
    }

    public void setOnAppearanceChangedListener(OnAppearanceChangedListener listener) {
        this.onAppearanceChanged = listener;
    }

    private void notifyAppearanceChanged() {
        if (onAppearanceChanged != null) {
            onAppearanceChanged.onAppearanceChanged();
        }
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = BottomSheetReaderAppearanceBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        settings = new UserSettings(requireContext());

        // 1. Text display switches
        binding.switchShowArabic.setChecked(settings.isShowArabic());
        binding.switchShowArabic.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!isChecked && !settings.isShowTranslation()) {
                binding.switchShowArabic.setChecked(true);
                return;
            }
            settings.setShowArabic(isChecked);
            notifyAppearanceChanged();
        });

        binding.switchShowTranslation.setChecked(settings.isShowTranslation());
        binding.switchShowTranslation.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!isChecked && !settings.isShowArabic()) {
                binding.switchShowTranslation.setChecked(true);
                return;
            }
            settings.setShowTranslation(isChecked);
            notifyAppearanceChanged();
        });

        // 2. Audio Reciter Dropdown
        List<Reciter> arabicReciters = Reciter.ARABIC_RECITERS;
        String[] reciterNames = new String[arabicReciters.size()];
        int currentReciterIndex = 0;
        for (int i = 0; i < arabicReciters.size(); i++) {
            reciterNames[i] = arabicReciters.get(i).name;
            if (arabicReciters.get(i).identifier.equals(settings.getReciterIdentifier())) {
                currentReciterIndex = i;
            }
        }
        binding.dropdownReciter.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, reciterNames));
        binding.dropdownReciter.setText(reciterNames[currentReciterIndex], false);
        binding.dropdownReciter.setOnItemClickListener((parent, v, position, id) -> {
            settings.setReciterIdentifier(arabicReciters.get(position).identifier);
            notifyAppearanceChanged();
        });

        // 3. Audio Mode Dropdown
        String[] modeNames = new String[audioModes.length];
        int currentModeIndex = 0;
        for (int i = 0; i < audioModes.length; i++) {
            modeNames[i] = audioModes[i].label;
            if (audioModes[i].value == settings.getAudioRecitationMode()) {
                currentModeIndex = i;
            }
        }
        binding.dropdownAudioMode.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, modeNames));
        binding.dropdownAudioMode.setText(modeNames[currentModeIndex], false);
        updateTranslationReciterVisibility(settings.getAudioRecitationMode());

        binding.dropdownAudioMode.setOnItemClickListener((parent, v, position, id) -> {
            int mode = audioModes[position].value;
            settings.setAudioRecitationMode(mode);
            updateTranslationReciterVisibility(mode);
            notifyAppearanceChanged();
        });

        // 4. Translation Reciter Dropdown
        List<Reciter> transReciters = Reciter.TRANSLATION_RECITERS;
        String[] transReciterNames = new String[transReciters.size()];
        int currentTransReciterIndex = 0;
        for (int i = 0; i < transReciters.size(); i++) {
            transReciterNames[i] = transReciters.get(i).name;
            if (transReciters.get(i).identifier.equals(settings.getTranslationReciterIdentifier())) {
                currentTransReciterIndex = i;
            }
        }
        binding.dropdownTranslationReciter.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, transReciterNames));
        binding.dropdownTranslationReciter.setText(transReciterNames[currentTransReciterIndex], false);
        binding.dropdownTranslationReciter.setOnItemClickListener((parent, v, position, id) -> {
            settings.setTranslationReciterIdentifier(transReciters.get(position).identifier);
            notifyAppearanceChanged();
        });

        // 5. Font size slider
        binding.sliderFontSize.setValue(settings.getArabicFontSize());
        binding.textFontSizeLabel.setText("Arabic Font Size (" + (int) settings.getArabicFontSize() + "sp)");
        binding.sliderFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setArabicFontSize(value);
            binding.textFontSizeLabel.setText("Arabic Font Size (" + (int) value + "sp)");
            notifyAppearanceChanged();
        });

        // 6. Translation font size slider
        binding.sliderTranslationFontSize.setValue(settings.getTranslationFontSize());
        binding.textTranslationFontSizeLabel.setText(
                "Translation Font Size (" + (int) settings.getTranslationFontSize() + "sp)");
        binding.sliderTranslationFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setTranslationFontSize(value);
            binding.textTranslationFontSizeLabel.setText("Translation Font Size (" + (int) value + "sp)");
            notifyAppearanceChanged();
        });

        // 7. Translation dropdown
        String[] transDisplayList = new String[translationOptions.length];
        int currentTransIndex = 0;
        for (int i = 0; i < translationOptions.length; i++) {
            transDisplayList[i] = translationOptions[i].label;
            if (translationOptions[i].value.equals(settings.getTranslation())) {
                currentTransIndex = i;
            }
        }
        binding.dropdownTranslation.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, transDisplayList));
        binding.dropdownTranslation.setText(transDisplayList[currentTransIndex], false);
        binding.dropdownTranslation.setOnItemClickListener((parent, v, position, id) -> {
            settings.setTranslation(translationOptions[position].value);
            setupTranslationFontDropdown();
            notifyAppearanceChanged();
        });

        // 8. Translation Font dropdown
        setupTranslationFontDropdown();

        // 9. More settings button
        binding.btnAllSettings.setOnClickListener(v -> {
            dismiss();
            startActivity(new Intent(requireContext(), SettingsActivity.class));
        });
    }

    private void updateTranslationReciterVisibility(int mode) {
        binding.layoutTranslationReciter.setVisibility((mode == 1 || mode == 2) ? View.VISIBLE : View.GONE);
    }

    private void setupTranslationFontDropdown() {
        List<FontHelper.FontOption> fontList = FontHelper.getFontsForLanguage(settings.getTranslation());
        String[] displayList = new String[fontList.size()];
        String currentSelectedKey = FontHelper.getSelectedFontForLanguage(settings, settings.getTranslation());
        int selectedIndex = 0;
        for (int i = 0; i < fontList.size(); i++) {
            displayList[i] = fontList.get(i).label;
            if (fontList.get(i).key.equals(currentSelectedKey)) {
                selectedIndex = i;
            }
        }
        binding.dropdownTranslationFont.setAdapter(new ArrayAdapter<>(
                requireContext(), android.R.layout.simple_dropdown_item_1line, displayList));
        binding.dropdownTranslationFont.setText(displayList[selectedIndex], false);
        binding.dropdownTranslationFont.setOnItemClickListener((parent, v, position, id) -> {
            FontHelper.setSelectedFontForLanguage(settings, settings.getTranslation(), fontList.get(position).key);
            notifyAppearanceChanged();
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
