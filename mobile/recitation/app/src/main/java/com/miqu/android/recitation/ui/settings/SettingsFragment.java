package com.miqu.android.recitation.ui.settings;

import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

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
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.TafsirRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.DialogSettingsPickerBinding;
import com.miqu.android.recitation.databinding.FragmentSettingsBinding;
import com.miqu.android.recitation.databinding.ItemSettingsPickerBinding;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.util.FontHelper;

import java.util.ArrayList;
import java.util.Arrays;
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

        // Display Mode segmented toggle group
        boolean showArabic = settings.isShowArabic();
        boolean showTranslation = settings.isShowTranslation();
        if (showArabic && showTranslation) {
            binding.toggleDisplayMode.check(R.id.btnDisplayBoth);
        } else if (!showArabic && showTranslation) {
            binding.toggleDisplayMode.check(R.id.btnDisplayTranslation);
        } else {
            binding.toggleDisplayMode.check(R.id.btnDisplayArabic);
        }

        binding.toggleDisplayMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            boolean arabic = checkedId == R.id.btnDisplayArabic || checkedId == R.id.btnDisplayBoth;
            boolean translation = checkedId == R.id.btnDisplayTranslation || checkedId == R.id.btnDisplayBoth;
            settings.setShowArabic(arabic);
            settings.setShowTranslation(translation);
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
        float arabicSize = Math.max(18f, Math.min(42f, Math.round(settings.getArabicFontSize())));
        binding.sliderArabicFontSize.setValue(arabicSize);
        binding.textArabicSizeValue.setText((int) arabicSize + " sp");
        binding.sliderArabicFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setArabicFontSize(value);
            binding.textArabicSizeValue.setText((int) value + " sp");
            updatePreview();
        });

        // Translation font size slider
        float transSize = Math.max(12f, Math.min(24f, Math.round(settings.getTranslationFontSize())));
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
        binding.layoutSettingsArabicReciter.setVisibility(
                (curMode == 0 || curMode == 2) ? View.VISIBLE : View.GONE);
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
            binding.layoutSettingsArabicReciter.setVisibility(
                    (mode == 0 || mode == 2) ? View.VISIBLE : View.GONE);
            binding.layoutSettingsTranslationReciter.setVisibility(
                    (mode == 1 || mode == 2) ? View.VISIBLE : View.GONE);
        });

        // Arabic Reciter
        updateReciterSummary();
        binding.rowReciter.setOnClickListener(v -> openArabicReciterPicker());

        // Translation Voice
        updateTranslationReciterSummary();
        binding.rowTranslationReciter.setOnClickListener(v -> openTranslationReciterPicker());

        // Audio Quality (Arabic & Translation Bitrates)
        updateBitrateSummary();
        updateTranslationBitrateSummary();
        binding.rowBitrate.setOnClickListener(v -> openBitratePicker(false));
        binding.rowTranslationBitrate.setOnClickListener(v -> openBitratePicker(true));

        // Speak displayed translation (TTS fallback) switch
        binding.switchSettingsTranslationTts.setChecked(settings.isTranslationTtsEnabled());
        binding.rowTranslationTts.setOnClickListener(v -> binding.switchSettingsTranslationTts.toggle());
        binding.switchSettingsTranslationTts.setOnCheckedChangeListener((buttonView, isChecked) ->
                settings.setTranslationTtsEnabled(isChecked));

        // Auto-play next surah switch
        binding.switchSettingsAutoplayNext.setChecked(settings.isAutoplayNextSurah());
        binding.rowAutoplayNext.setOnClickListener(v -> binding.switchSettingsAutoplayNext.toggle());
        binding.switchSettingsAutoplayNext.setOnCheckedChangeListener((buttonView, isChecked) ->
                settings.setAutoplayNextSurah(isChecked));
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding == null) return;
        updateReciterSummary();
        updateTranslationReciterSummary();
        updateBitrateSummary();
        updateTranslationBitrateSummary();
        ensureCompatibleBitrate(
                ReciterCatalogRepository.findReciterById(requireContext(), settings.getReciterIdentifier()),
                false,
                false);
        ensureCompatibleBitrate(
                ReciterCatalogRepository.findReciterById(requireContext(), settings.getTranslationReciterIdentifier()),
                true,
                false);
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
        Reciter current = ReciterCatalogRepository.findReciterById(
                requireContext(), settings.getReciterIdentifier());
        binding.textCurrentReciter.setText(current.name);
    }

    private void updateTranslationReciterSummary() {
        Reciter current = ReciterCatalogRepository.findReciterById(
                requireContext(), settings.getTranslationReciterIdentifier());
        binding.textCurrentTranslationReciter.setText(current.name);
    }

    private void updateBitrateSummary() {
        binding.textCurrentBitrate.setText(settings.getArabicBitrate() + " kbps");
    }

    private void updateTranslationBitrateSummary() {
        binding.textCurrentTranslationBitrate.setText(settings.getTranslationBitrate() + " kbps");
    }

    private void openArabicReciterPicker() {
        final List<Reciter> currentList = new ArrayList<>(
                ReciterCatalogRepository.getArabicReciters(requireContext()));
        DynamicPickerController controller = showDynamicPickerSheet(
                "Arabic Reciter (Qari)",
                extractReciterNames(currentList),
                findReciterIndex(currentList, settings.getReciterIdentifier()),
                "Refreshing available reciters...",
                pos -> {
                    if (pos < 0 || pos >= currentList.size()) return;
                    Reciter chosen = currentList.get(pos);
                    settings.setReciterIdentifier(chosen.identifier);
                    updateReciterSummary();
                    ensureCompatibleBitrate(chosen, false, true);
                });

        ReciterCatalogRepository.syncCatalog(requireContext(), result -> {
            if (!isAdded() || !controller.isShowing()) return;
            currentList.clear();
            currentList.addAll(result.arabicReciters);
            controller.updateOptions(
                    extractReciterNames(currentList),
                    findReciterIndex(currentList, settings.getReciterIdentifier()));
            controller.hideSyncStatus();
        });
    }

    private void openTranslationReciterPicker() {
        final List<Reciter> currentList = new ArrayList<>(
                ReciterCatalogRepository.getTranslationReciters(requireContext()));
        DynamicPickerController controller = showDynamicPickerSheet(
                "Translation Voice",
                extractReciterNames(currentList),
                findReciterIndex(currentList, settings.getTranslationReciterIdentifier()),
                "Refreshing available voices...",
                pos -> {
                    if (pos < 0 || pos >= currentList.size()) return;
                    Reciter chosen = currentList.get(pos);
                    settings.setTranslationReciterIdentifier(chosen.identifier);
                    updateTranslationReciterSummary();
                    ensureCompatibleBitrate(chosen, true, true);
                });

        ReciterCatalogRepository.syncCatalog(requireContext(), result -> {
            if (!isAdded() || !controller.isShowing()) return;
            currentList.clear();
            currentList.addAll(result.translationReciters);
            controller.updateOptions(
                    extractReciterNames(currentList),
                    findReciterIndex(currentList, settings.getTranslationReciterIdentifier()));
            controller.hideSyncStatus();
        });
    }

    private void openBitratePicker(boolean isTranslation) {
        String reciterId = isTranslation
                ? settings.getTranslationReciterIdentifier()
                : settings.getReciterIdentifier();
        Reciter reciter = ReciterCatalogRepository.findReciterById(requireContext(), reciterId);
        final List<Integer> bitrates = new ArrayList<>(
                ReciterCatalogRepository.getCachedBitrates(requireContext(), reciterId));

        int currentSaved = isTranslation ? settings.getTranslationBitrate() : settings.getArabicBitrate();
        DynamicPickerController controller = showDynamicPickerSheet(
                (isTranslation ? "Translation Quality • " : "Arabic Quality • ") + reciter.name,
                formatBitrateLabels(bitrates),
                findBitrateIndex(bitrates, currentSaved),
                "Checking supported bitrates...",
                pos -> {
                    if (pos < 0 || pos >= bitrates.size()) return;
                    if (isTranslation) {
                        settings.setTranslationBitrate(bitrates.get(pos));
                        updateTranslationBitrateSummary();
                    } else {
                        settings.setArabicBitrate(bitrates.get(pos));
                        updateBitrateSummary();
                    }
                });

        ReciterCatalogRepository.probeBitratesStrict(requireContext(), reciterId, available -> {
            if (!isAdded() || !controller.isShowing()) return;
            if (!available.isEmpty()) {
                bitrates.clear();
                bitrates.addAll(available);
                int current = isTranslation ? settings.getTranslationBitrate() : settings.getArabicBitrate();
                if (!bitrates.contains(current)) {
                    int best = ReciterCatalogRepository.pickBestBitrate(bitrates, current, reciter.bitrate);
                    if (isTranslation) {
                        settings.setTranslationBitrate(best);
                        updateTranslationBitrateSummary();
                    } else {
                        settings.setArabicBitrate(best);
                        updateBitrateSummary();
                    }
                }
                int updatedCurrent = isTranslation ? settings.getTranslationBitrate() : settings.getArabicBitrate();
                controller.updateOptions(
                        formatBitrateLabels(bitrates),
                        findBitrateIndex(bitrates, updatedCurrent));
            }
            controller.hideSyncStatus();
        });
    }

    private void ensureCompatibleBitrate(Reciter reciter, boolean isTranslation, boolean showToast) {
        int current = isTranslation ? settings.getTranslationBitrate() : settings.getArabicBitrate();
        int cachedBest = ReciterCatalogRepository.resolveBitrateForPlayback(
                requireContext(), reciter.identifier, current, reciter.bitrate);
        if (cachedBest != current) {
            if (isTranslation) {
                settings.setTranslationBitrate(cachedBest);
                updateTranslationBitrateSummary();
            } else {
                settings.setArabicBitrate(cachedBest);
                updateBitrateSummary();
            }
            if (showToast) {
                Toast.makeText(requireContext(),
                        "Adjusted quality to " + cachedBest + " kbps for " + reciter.name,
                        Toast.LENGTH_SHORT).show();
            }
        }
        ReciterCatalogRepository.probeBitratesStrict(requireContext(), reciter.identifier, available -> {
            if (!isAdded() || binding == null || available.isEmpty()) return;
            String activeId = isTranslation
                    ? settings.getTranslationReciterIdentifier()
                    : settings.getReciterIdentifier();
            if (!reciter.identifier.equals(activeId)) return;
            int latest = isTranslation ? settings.getTranslationBitrate() : settings.getArabicBitrate();
            if (!available.contains(latest)) {
                int best = ReciterCatalogRepository.pickBestBitrate(available, latest, reciter.bitrate);
                if (isTranslation) {
                    settings.setTranslationBitrate(best);
                    updateTranslationBitrateSummary();
                } else {
                    settings.setArabicBitrate(best);
                    updateBitrateSummary();
                }
                if (showToast) {
                    Toast.makeText(requireContext(),
                            "Adjusted quality to " + best + " kbps for " + reciter.name,
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private static String[] extractReciterNames(List<Reciter> list) {
        String[] names = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            names[i] = list.get(i).name;
        }
        return names;
    }

    private static int findReciterIndex(List<Reciter> list, String id) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).identifier.equals(id)) return i;
        }
        return 0;
    }

    private static String[] formatBitrateLabels(List<Integer> bitrates) {
        String[] labels = new String[bitrates.size()];
        for (int i = 0; i < bitrates.size(); i++) {
            labels[i] = bitrates.get(i) + " kbps";
        }
        return labels;
    }

    private static int findBitrateIndex(List<Integer> bitrates, int target) {
        for (int i = 0; i < bitrates.size(); i++) {
            if (bitrates.get(i) == target) return i;
        }
        return 0;
    }

    private void showPickerSheet(
            String title,
            String[] options,
            int selectedIndex,
            OnOptionSelected listener) {
        showDynamicPickerSheet(title, options, selectedIndex, null, listener);
    }

    private DynamicPickerController showDynamicPickerSheet(
            String title,
            String[] initialOptions,
            int initialSelectedIndex,
            @Nullable String syncMessage,
            OnOptionSelected listener) {
        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        DialogSettingsPickerBinding sheetBinding = DialogSettingsPickerBinding.inflate(getLayoutInflater());
        dialog.setContentView(sheetBinding.getRoot());

        sheetBinding.textPickerTitle.setText(title);
        if (syncMessage != null) {
            sheetBinding.layoutPickerSyncStatus.setVisibility(View.VISIBLE);
            sheetBinding.textPickerSyncStatus.setText(syncMessage);
        } else {
            sheetBinding.layoutPickerSyncStatus.setVisibility(View.GONE);
        }

        final List<String> optionList = new ArrayList<>(Arrays.asList(initialOptions));
        final int[] selectedHolder = {initialSelectedIndex};

        RecyclerView.Adapter<PickerViewHolder> adapter = new RecyclerView.Adapter<PickerViewHolder>() {
            @NonNull
            @Override
            public PickerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                ItemSettingsPickerBinding itemBinding = ItemSettingsPickerBinding.inflate(
                        LayoutInflater.from(parent.getContext()), parent, false);
                return new PickerViewHolder(itemBinding);
            }

            @Override
            public void onBindViewHolder(@NonNull PickerViewHolder holder, int position) {
                boolean isSelected = position == selectedHolder[0];
                holder.itemBinding.textOptionLabel.setText(optionList.get(position));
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
                return optionList.size();
            }
        };

        sheetBinding.recyclerPickerOptions.setAdapter(adapter);
        dialog.show();

        return new DynamicPickerController() {
            @Override
            public boolean isShowing() {
                return dialog.isShowing();
            }

            @Override
            public void updateOptions(String[] newOptions, int newSelectedIndex) {
                optionList.clear();
                optionList.addAll(Arrays.asList(newOptions));
                selectedHolder[0] = newSelectedIndex;
                adapter.notifyDataSetChanged();
            }

            @Override
            public void hideSyncStatus() {
                sheetBinding.layoutPickerSyncStatus.setVisibility(View.GONE);
            }
        };
    }

    private interface DynamicPickerController {
        boolean isShowing();
        void updateOptions(String[] newOptions, int newSelectedIndex);
        void hideSyncStatus();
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
