package com.miqu.android.recitation.ui.settings;

import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.slider.Slider;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.TafsirRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.FragmentSettingsBinding;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.model.TranslationEdition;
import com.miqu.android.recitation.ui.settings.SettingsPickerHelper.DynamicPickerController;
import com.miqu.android.recitation.ui.settings.SettingsPickerHelper.PickerItem;
import com.miqu.android.recitation.util.FontHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Interactive Material 3 Settings screen managing Reading Studio, Text & Tafsir, Audio & TTS.
 */
public class SettingsFragment extends Fragment {

    private static final float DEFAULT_ARABIC_SIZE = 26f;
    private static final float DEFAULT_TRANSLATION_SIZE = 15f;
    private static final String TTS_UTTERANCE_ID = "settings_tts_preview";

    private FragmentSettingsBinding binding;
    private UserSettings settings;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private boolean isGuideExpanded = false;
    private TextToSpeech previewTts;
    private boolean previewTtsReady = false;
    private boolean previewTtsInitializing = false;
    private boolean isPreviewTtsPlaying = false;

    private interface FloatGetter {
        float get();
    }

    private interface FloatSetter {
        void set(float value);
    }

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

        setupReadingAndTypography();
        setupTextAndTafsirPickers();
        setupAudioAndPlayback();
        updatePreview();
    }

    // -------------------------------------------------------------------------
    // Domain 1: Reading & Typography Studio
    // -------------------------------------------------------------------------

    private void setupReadingAndTypography() {
        // Display Mode Segmented Control
        updateDisplayModeUi();
        binding.toggleDisplayMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.btnDisplayArabic) {
                settings.setShowArabic(true);
                settings.setShowTranslation(false);
            } else if (checkedId == R.id.btnDisplayTranslation) {
                settings.setShowArabic(false);
                settings.setShowTranslation(true);
            } else {
                settings.setShowArabic(true);
                settings.setShowTranslation(true);
            }
            beginSmoothTransition();
            updateDisplayModeStatusLabel();
            updatePreview();
            updateTypographyVisibilityState();
        });

        // Inline Translation Typeface Chips
        updateTranslationFontChips();

        // Arabic & Translation Font Size Sliders + Stepper Controls
        setupFontSizeControl(
                binding.sliderArabicFontSize,
                binding.textArabicSizeValue,
                binding.btnArabicSizeMinus,
                binding.btnArabicSizePlus,
                18,
                42,
                settings::getArabicFontSize,
                settings::setArabicFontSize);

        setupFontSizeControl(
                binding.sliderTranslationFontSize,
                binding.textTranslationSizeValue,
                binding.btnTranslationSizeMinus,
                binding.btnTranslationSizePlus,
                12,
                24,
                settings::getTranslationFontSize,
                settings::setTranslationFontSize);

        binding.btnResetFontSizes.setOnClickListener(v -> {
            settings.setArabicFontSize(DEFAULT_ARABIC_SIZE);
            settings.setTranslationFontSize(DEFAULT_TRANSLATION_SIZE);
            binding.sliderArabicFontSize.setValue(DEFAULT_ARABIC_SIZE);
            binding.sliderTranslationFontSize.setValue(DEFAULT_TRANSLATION_SIZE);
            binding.textArabicSizeValue.setText(((int) DEFAULT_ARABIC_SIZE) + " sp");
            binding.textTranslationSizeValue.setText(((int) DEFAULT_TRANSLATION_SIZE) + " sp");
            beginSmoothTransition();
            updateResetSizesVisibility();
            updatePreview();
        });

        updateTypographyVisibilityState();
        updateResetSizesVisibility();
    }

    private void setupFontSizeControl(
            @NonNull Slider slider,
            @NonNull TextView valueBadge,
            @NonNull View minusBtn,
            @NonNull View plusBtn,
            int minSp,
            int maxSp,
            @NonNull FloatGetter getter,
            @NonNull FloatSetter setter) {
        int clamped = Math.max(minSp, Math.min(maxSp, Math.round(getter.get())));
        slider.setValue(clamped);
        valueBadge.setText(clamped + " sp");

        slider.addOnChangeListener((s, value, fromUser) -> {
            int sp = Math.round(value);
            setter.set(sp);
            valueBadge.setText(sp + " sp");
            updateResetSizesVisibility();
            updatePreview();
        });

        minusBtn.setOnClickListener(v -> {
            int next = Math.max(minSp, Math.round(getter.get()) - 1);
            slider.setValue(next);
        });
        plusBtn.setOnClickListener(v -> {
            int next = Math.min(maxSp, Math.round(getter.get()) + 1);
            slider.setValue(next);
        });
    }

    private void updateDisplayModeUi() {
        boolean showArabic = settings.isShowArabic();
        boolean showTranslation = settings.isShowTranslation();
        if (showArabic && showTranslation) {
            binding.toggleDisplayMode.check(R.id.btnDisplayBoth);
        } else if (showArabic) {
            binding.toggleDisplayMode.check(R.id.btnDisplayArabic);
        } else {
            binding.toggleDisplayMode.check(R.id.btnDisplayTranslation);
        }
        updateDisplayModeStatusLabel();
    }

    private void updateDisplayModeStatusLabel() {
        boolean showArabic = settings.isShowArabic();
        boolean showTranslation = settings.isShowTranslation();
        if (showArabic && showTranslation) {
            binding.textDisplayModeStatus.setText("Arabic & Translation");
        } else if (showArabic) {
            binding.textDisplayModeStatus.setText("Arabic only");
        } else {
            binding.textDisplayModeStatus.setText("Translation only");
        }
    }

    private void updateTypographyVisibilityState() {
        boolean showArabic = settings.isShowArabic();
        boolean showTranslation = settings.isShowTranslation();

        binding.layoutArabicSizeControl.setAlpha(showArabic ? 1f : 0.48f);
        binding.textArabicHiddenTag.setVisibility(showArabic ? View.GONE : View.VISIBLE);

        binding.layoutTranslationSizeControl.setAlpha(showTranslation ? 1f : 0.48f);
        binding.textTranslationHiddenTag.setVisibility(showTranslation ? View.GONE : View.VISIBLE);
        binding.layoutTranslationFontGroup.setAlpha(showTranslation ? 1f : 0.48f);
    }

    private void updateResetSizesVisibility() {
        boolean isDefault = Math.round(settings.getArabicFontSize()) == Math.round(DEFAULT_ARABIC_SIZE)
                && Math.round(settings.getTranslationFontSize()) == Math.round(DEFAULT_TRANSLATION_SIZE);
        binding.btnResetFontSizes.setVisibility(isDefault ? View.GONE : View.VISIBLE);
    }

    private void updateTranslationFontChips() {
        String transKey = settings.getTranslation();
        List<FontHelper.FontOption> fonts = FontHelper.getFontsForLanguage(transKey);
        if (fonts.size() <= 1) {
            binding.layoutTranslationFontGroup.setVisibility(View.GONE);
            binding.chipGroupTranslationFont.setOnCheckedStateChangeListener(null);
            binding.chipGroupTranslationFont.removeAllViews();
            return;
        }

        binding.layoutTranslationFontGroup.setVisibility(View.VISIBLE);
        binding.chipGroupTranslationFont.setOnCheckedStateChangeListener(null);
        binding.chipGroupTranslationFont.removeAllViews();

        String selectedKey = FontHelper.getSelectedFontForLanguage(settings, transKey);
        int selectedChipId = View.NO_ID;

        for (int i = 0; i < fonts.size(); i++) {
            FontHelper.FontOption opt = fonts.get(i);
            Chip chip = inflateFilterChip(binding.chipGroupTranslationFont);
            int chipId = View.generateViewId();
            chip.setId(chipId);
            chip.setText(opt.label);
            chip.setTag(opt.key);
            if (opt.key.equals(selectedKey)) {
                selectedChipId = chipId;
            }
            binding.chipGroupTranslationFont.addView(chip);
        }

        if (selectedChipId == View.NO_ID && binding.chipGroupTranslationFont.getChildCount() > 0) {
            selectedChipId = binding.chipGroupTranslationFont.getChildAt(0).getId();
        }
        if (selectedChipId != View.NO_ID) {
            binding.chipGroupTranslationFont.check(selectedChipId);
        }

        binding.chipGroupTranslationFont.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            Chip checked = group.findViewById(checkedIds.get(0));
            if (checked != null && checked.getTag() instanceof String) {
                FontHelper.setSelectedFontForLanguage(
                        settings, settings.getTranslation(), (String) checked.getTag());
                updatePreview();
            }
        });
    }

    private void setupTextAndTafsirPickers() {
        updateTranslationSummary();
        binding.rowTranslation.setOnClickListener(v -> openPrimaryTranslationPicker());

        updateTafsirSummary();
        binding.rowTafsir.setOnClickListener(v -> openTafsirPicker());
    }

    private void openPrimaryTranslationPicker() {
        List<TranslationEdition> editions = TranslationEdition.ALL;
        List<PickerItem> items = new ArrayList<>(editions.size());
        String currentKey = settings.getTranslation();
        int currentIdx = 0;

        for (int i = 0; i < editions.size(); i++) {
            TranslationEdition ed = editions.get(i);
            if (ed.key.equals(currentKey)) {
                currentIdx = i;
            }
            items.add(new PickerItem(ed.title, null, null, false));
        }

        SettingsPickerHelper.showPickerSheet(
                requireContext(),
                getLayoutInflater(),
                getString(R.string.settings_translation_title),
                items,
                currentIdx,
                pos -> {
                    TranslationEdition chosen = editions.get(pos);
                    settings.setTranslation(chosen.key);
                    stopTtsPreview();
                    beginSmoothTransition();
                    updateTranslationSummary();
                    updateTranslationFontChips();
                    updateTranslationAudioSection(false);
                    updatePreview();
                });
    }

    private void openTafsirPicker() {
        List<TafsirRepository.TafsirBook> tafsirs = TafsirRepository.AVAILABLE_TAFSIRS;
        List<PickerItem> items = new ArrayList<>(tafsirs.size());
        String current = settings.getTafsir();
        int currentIdx = 0;

        for (int i = 0; i < tafsirs.size(); i++) {
            TafsirRepository.TafsirBook book = tafsirs.get(i);
            if (book.fileName.equals(current)) {
                currentIdx = i;
            }
            items.add(new PickerItem(book.displayName, book.author, book.language, false));
        }

        SettingsPickerHelper.showPickerSheet(
                requireContext(),
                getLayoutInflater(),
                getString(R.string.settings_tafsir_title),
                items,
                currentIdx,
                pos -> {
                    settings.setTafsir(tafsirs.get(pos).fileName);
                    updateTafsirSummary();
                });
    }

    private void updateTranslationSummary() {
        TranslationEdition edition = TranslationEdition.findOrDefault(settings.getTranslation());
        binding.textCurrentTranslation.setText(edition.title);
    }

    private void updateTafsirSummary() {
        String current = settings.getTafsir();
        for (TafsirRepository.TafsirBook book : TafsirRepository.AVAILABLE_TAFSIRS) {
            if (book.fileName.equals(current)) {
                binding.textCurrentTafsir.setText(book.displayName);
                return;
            }
        }
        binding.textCurrentTafsir.setText(TafsirRepository.AVAILABLE_TAFSIRS.get(0).displayName);
    }

    private void updatePreview() {
        boolean showArabic = settings.isShowArabic();
        boolean showTranslation = settings.isShowTranslation();

        binding.textArabicScriptTag.setVisibility(showArabic ? View.VISIBLE : View.GONE);
        binding.textArabicPreview.setVisibility(showArabic ? View.VISIBLE : View.GONE);
        binding.textArabicPreview.setTypeface(FontHelper.getArabicTypeface(requireContext()));
        binding.textArabicPreview.setTextSize(settings.getArabicFontSize());

        binding.textTranslationPreview.setVisibility(showTranslation ? View.VISIBLE : View.GONE);
        binding.textTranslationPreview.setTypeface(
                FontHelper.getTranslationTypeface(requireContext(), settings));
        binding.textTranslationPreview.setTextSize(settings.getTranslationFontSize());
        binding.textTranslationPreview.setText(
                TranslationEdition.findOrDefault(settings.getTranslation()).sampleText);
    }

    // -------------------------------------------------------------------------
    // Domain 2: Audio & Recitation Studio
    // -------------------------------------------------------------------------

    private void setupAudioAndPlayback() {
        // Audio Playback Mode Segmented Control
        int currentMode = settings.getAudioRecitationMode();
        if (currentMode == 1) {
            binding.toggleAudioMode.check(R.id.btnModeTranslation);
        } else if (currentMode == 2) {
            binding.toggleAudioMode.check(R.id.btnModeBoth);
        } else {
            binding.toggleAudioMode.check(R.id.btnModeArabic);
        }
        updateAudioModeVisibility(currentMode);

        binding.toggleAudioMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int mode = 0;
            if (checkedId == R.id.btnModeTranslation) mode = 1;
            else if (checkedId == R.id.btnModeBoth) mode = 2;
            settings.setAudioRecitationMode(mode);
            if (mode == 0) {
                stopTtsPreview();
            }
            beginSmoothTransition();
            updateAudioModeVisibility(mode);
        });

        // Arabic Reciter Picker + Bitrate Chips
        updateArabicReciterAndQuality(false);
        binding.rowReciter.setOnClickListener(v -> openArabicReciterPicker());

        // Translation Audio Master Toggle (Speak Displayed Translation) FIRST
        binding.switchSettingsTranslationTts.setChecked(settings.isTranslationTtsEnabled());
        binding.rowTranslationTts.setOnClickListener(v -> binding.switchSettingsTranslationTts.toggle());
        binding.switchSettingsTranslationTts.setOnCheckedChangeListener((buttonView, isChecked) -> {
            settings.setTranslationTtsEnabled(isChecked);
            if (!isChecked) {
                stopTtsPreview();
            }
            beginSmoothTransition();
            updateTranslationAudioSection(false);
        });

        // Translation Voice Manual Picker (visible when switch OFF)
        binding.rowTranslationReciter.setOnClickListener(v -> openTranslationReciterPicker());

        // TTS Card Buttons
        binding.btnTestTtsVoice.setOnClickListener(v -> toggleTtsPreview());
        binding.btnOpenTtsSettings.setOnClickListener(v -> openDeviceTtsSettings());

        // Populate Translation Audio Sub-section cleanly
        updateTranslationAudioSection(false);

        // Auto-play Next Surah
        binding.switchSettingsAutoplayNext.setChecked(settings.isAutoplayNextSurah());
        binding.rowAutoplayNext.setOnClickListener(v -> binding.switchSettingsAutoplayNext.toggle());
        binding.switchSettingsAutoplayNext.setOnCheckedChangeListener((buttonView, isChecked) ->
                settings.setAutoplayNextSurah(isChecked));

        // Collapsible Help Guide
        binding.rowTtsGuideHeader.setOnClickListener(v -> {
            isGuideExpanded = !isGuideExpanded;
            beginSmoothTransition();
            binding.layoutTtsGuideContent.setVisibility(isGuideExpanded ? View.VISIBLE : View.GONE);
            binding.iconTtsGuideExpand.animate()
                    .rotation(isGuideExpanded ? 180f : 0f)
                    .setDuration(200)
                    .start();
        });
    }

    private void updateAudioModeVisibility(int mode) {
        boolean showArabic = (mode == 0 || mode == 2);
        boolean showTranslation = (mode == 1 || mode == 2);

        binding.layoutSettingsArabicReciter.setVisibility(showArabic ? View.VISIBLE : View.GONE);
        binding.layoutSettingsTranslationReciter.setVisibility(showTranslation ? View.VISIBLE : View.GONE);

        if (mode == 1) {
            binding.textAudioModeStatus.setText("Translation only");
        } else if (mode == 2) {
            binding.textAudioModeStatus.setText("Arabic + Translation");
        } else {
            binding.textAudioModeStatus.setText("Arabic only");
        }
    }

    private void updateArabicReciterAndQuality(boolean showToastOnAdjust) {
        Reciter current = ReciterCatalogRepository.findReciterById(
                requireContext(), settings.getReciterIdentifier());
        binding.textCurrentReciter.setText(current.name);
        refreshBitrateChips(false, current.identifier, showToastOnAdjust);
    }

    @Nullable
    private String resolveEffectiveTranslationReciterId() {
        if (!settings.isTranslationTtsEnabled()) {
            return settings.getTranslationReciterIdentifier();
        }
        TranslationEdition edition = TranslationEdition.findByKey(settings.getTranslation());
        if (edition == null || edition.audioReciterId == null) {
            return null;
        }
        for (Reciter r : ReciterCatalogRepository.getTranslationReciters(requireContext())) {
            if (edition.audioReciterId.equalsIgnoreCase(r.identifier)) {
                return r.identifier;
            }
        }
        return null;
    }

    private void updateTranslationAudioSection(boolean showQualityToast) {
        boolean ttsMode = settings.isTranslationTtsEnabled();
        TranslationEdition edition = TranslationEdition.findOrDefault(settings.getTranslation());
        String effectiveId = resolveEffectiveTranslationReciterId();

        if (!ttsMode) {
            binding.textTranslationTtsSubtitle.setText("Off • Choose any spoken voice below");
            binding.cardAutoMatchedTranslationVoice.setVisibility(View.GONE);
            binding.cardTtsFallbackStatus.setVisibility(View.GONE);
            binding.rowTranslationReciter.setVisibility(View.VISIBLE);
            binding.layoutTranslationQuality.setVisibility(View.VISIBLE);

            Reciter manual = ReciterCatalogRepository.findReciterById(
                    requireContext(), settings.getTranslationReciterIdentifier());
            binding.textCurrentTranslationReciter.setText(manual.name);
            refreshBitrateChips(true, manual.identifier, showQualityToast);
        } else if (effectiveId != null) {
            Reciter matched = ReciterCatalogRepository.findReciterById(requireContext(), effectiveId);
            binding.textTranslationTtsSubtitle.setText("Matches your selected translation");
            binding.cardAutoMatchedTranslationVoice.setVisibility(View.VISIBLE);
            binding.textMatchedTranslationReciter.setText(matched.name);
            binding.cardTtsFallbackStatus.setVisibility(View.GONE);
            binding.rowTranslationReciter.setVisibility(View.GONE);
            binding.layoutTranslationQuality.setVisibility(View.VISIBLE);

            refreshBitrateChips(true, matched.identifier, showQualityToast);
        } else {
            binding.textTranslationTtsSubtitle.setText("Using your phone's reading voice");
            binding.cardAutoMatchedTranslationVoice.setVisibility(View.GONE);
            binding.cardTtsFallbackStatus.setVisibility(View.VISIBLE);
            binding.textTtsFallbackEdition.setText(edition.title);
            binding.rowTranslationReciter.setVisibility(View.GONE);
            binding.layoutTranslationQuality.setVisibility(View.GONE);
            binding.progressTranslationBitrate.setVisibility(View.GONE);
        }
    }

    private void refreshBitrateChips(
            boolean isTranslation,
            @NonNull String reciterId,
            boolean showToastOnAdjust) {

        ChipGroup chipGroup = isTranslation
                ? binding.chipGroupTranslationBitrate
                : binding.chipGroupArabicBitrate;
        ProgressBar progressBar = isTranslation
                ? binding.progressTranslationBitrate
                : binding.progressArabicBitrate;
        TextView hintView = isTranslation
                ? binding.textTranslationQualityHint
                : binding.textArabicQualityHint;

        Reciter reciter = ReciterCatalogRepository.findReciterById(requireContext(), reciterId);
        List<Integer> cached = ReciterCatalogRepository.getCachedBitrates(requireContext(), reciterId);
        int currentSaved = isTranslation ? settings.getTranslationBitrate() : settings.getArabicBitrate();
        int resolvedCached = ReciterCatalogRepository.resolveBitrateForPlayback(
                requireContext(), reciterId, currentSaved, reciter.bitrate);

        if (resolvedCached != currentSaved) {
            saveBitrate(isTranslation, resolvedCached);
            currentSaved = resolvedCached;
            if (showToastOnAdjust) {
                Toast.makeText(requireContext(),
                        "Adjusted quality to " + resolvedCached + " kbps for " + reciter.name,
                        Toast.LENGTH_SHORT).show();
            }
        }

        populateBitrateChips(chipGroup, hintView, cached, currentSaved, chosenBitrate ->
                saveBitrate(isTranslation, chosenBitrate));

        progressBar.setVisibility(View.VISIBLE);
        ReciterCatalogRepository.probeBitratesStrict(requireContext(), reciterId, available -> {
            if (!isAdded() || binding == null) return;
            String stillActiveId = isTranslation
                    ? resolveEffectiveTranslationReciterId()
                    : settings.getReciterIdentifier();
            if (!reciterId.equals(stillActiveId)) return;

            progressBar.setVisibility(View.GONE);
            if (!available.isEmpty()) {
                int latestSaved = isTranslation
                        ? settings.getTranslationBitrate()
                        : settings.getArabicBitrate();
                int selected = latestSaved;
                if (!available.contains(latestSaved)) {
                    selected = ReciterCatalogRepository.pickBestBitrate(
                            available, latestSaved, reciter.bitrate);
                    saveBitrate(isTranslation, selected);
                    if (showToastOnAdjust) {
                        Toast.makeText(requireContext(),
                                "Adjusted quality to " + selected + " kbps for " + reciter.name,
                                Toast.LENGTH_SHORT).show();
                    }
                }
                populateBitrateChips(chipGroup, hintView, available, selected, chosenBitrate ->
                        saveBitrate(isTranslation, chosenBitrate));
            }
        });
    }

    private void saveBitrate(boolean isTranslation, int bitrate) {
        if (isTranslation) {
            settings.setTranslationBitrate(bitrate);
        } else {
            settings.setArabicBitrate(bitrate);
        }
    }

    private interface BitrateSelectedListener {
        void onBitrateSelected(int bitrate);
    }

    private void populateBitrateChips(
            @NonNull ChipGroup chipGroup,
            @NonNull TextView hintView,
            @NonNull List<Integer> bitrates,
            int selectedBitrate,
            @NonNull BitrateSelectedListener listener) {
        chipGroup.setOnCheckedStateChangeListener(null);
        chipGroup.removeAllViews();

        if (bitrates.size() == 1) {
            hintView.setText("Only option available");
            hintView.setVisibility(View.VISIBLE);
        } else {
            hintView.setVisibility(View.GONE);
        }

        int checkedId = View.NO_ID;
        for (int bitrate : bitrates) {
            Chip chip = inflateFilterChip(chipGroup);
            int chipId = View.generateViewId();
            chip.setId(chipId);
            chip.setText(bitrate + " kbps");
            chip.setTag(bitrate);
            if (bitrate == selectedBitrate) {
                checkedId = chipId;
            }
            chipGroup.addView(chip);
        }

        if (checkedId == View.NO_ID && chipGroup.getChildCount() > 0) {
            checkedId = chipGroup.getChildAt(0).getId();
        }
        if (checkedId != View.NO_ID) {
            chipGroup.check(checkedId);
        }

        chipGroup.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            Chip chosen = group.findViewById(checkedIds.get(0));
            if (chosen != null && chosen.getTag() instanceof Integer) {
                listener.onBitrateSelected((Integer) chosen.getTag());
            }
        });
    }

    private void openArabicReciterPicker() {
        final List<Reciter> currentList = new ArrayList<>(
                ReciterCatalogRepository.getArabicReciters(requireContext()));
        DynamicPickerController controller = SettingsPickerHelper.showDynamicPickerSheet(
                requireContext(),
                getLayoutInflater(),
                "Arabic Reciter (Qari)",
                buildReciterPickerItems(currentList),
                findReciterIndex(currentList, settings.getReciterIdentifier()),
                "Refreshing available reciters...",
                true,
                pos -> {
                    if (pos < 0 || pos >= currentList.size()) return;
                    Reciter chosen = currentList.get(pos);
                    settings.setReciterIdentifier(chosen.identifier);
                    updateArabicReciterAndQuality(true);
                });

        ReciterCatalogRepository.syncCatalog(requireContext(), result -> {
            if (!isAdded() || !controller.isShowing()) return;
            currentList.clear();
            currentList.addAll(result.arabicReciters);
            controller.updateOptions(
                    buildReciterPickerItems(currentList),
                    findReciterIndex(currentList, settings.getReciterIdentifier()));
            controller.hideSyncStatus();
        });
    }

    private void openTranslationReciterPicker() {
        if (settings.isTranslationTtsEnabled()) return;
        final List<Reciter> currentList = new ArrayList<>(
                ReciterCatalogRepository.getTranslationReciters(requireContext()));
        DynamicPickerController controller = SettingsPickerHelper.showDynamicPickerSheet(
                requireContext(),
                getLayoutInflater(),
                "Translation Voice",
                buildReciterPickerItems(currentList),
                findReciterIndex(currentList, settings.getTranslationReciterIdentifier()),
                "Refreshing available voices...",
                false,
                pos -> {
                    if (pos < 0 || pos >= currentList.size()) return;
                    Reciter chosen = currentList.get(pos);
                    settings.setTranslationReciterIdentifier(chosen.identifier);
                    updateTranslationAudioSection(true);
                });

        ReciterCatalogRepository.syncCatalog(requireContext(), result -> {
            if (!isAdded() || !controller.isShowing()) return;
            currentList.clear();
            currentList.addAll(result.translationReciters);
            controller.updateOptions(
                    buildReciterPickerItems(currentList),
                    findReciterIndex(currentList, settings.getTranslationReciterIdentifier()));
            controller.hideSyncStatus();
        });
    }

    private List<PickerItem> buildReciterPickerItems(@NonNull List<Reciter> reciters) {
        List<PickerItem> items = new ArrayList<>(reciters.size());
        for (Reciter r : reciters) {
            String badge = r.bitrate > 0 ? (r.bitrate + " kbps") : null;
            items.add(new PickerItem(r.name, r.identifier, badge, false));
        }
        return items;
    }

    private static int findReciterIndex(@NonNull List<Reciter> list, @NonNull String id) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).identifier.equals(id)) return i;
        }
        return 0;
    }

    // -------------------------------------------------------------------------
    // Device TTS Preview & System Settings
    // -------------------------------------------------------------------------

    private void toggleTtsPreview() {
        if (isPreviewTtsPlaying) {
            stopTtsPreview();
            return;
        }
        if (previewTts != null && previewTtsReady) {
            speakPreviewSample();
            return;
        }
        if (previewTtsInitializing) {
            return;
        }
        previewTtsInitializing = true;
        updateTtsPreviewButtonUi(true, true);

        previewTts = new TextToSpeech(requireContext().getApplicationContext(), status ->
                mainHandler.post(() -> {
                    previewTtsInitializing = false;
                    if (!isAdded() || binding == null) return;
                    if (status == TextToSpeech.SUCCESS && previewTts != null) {
                        previewTtsReady = true;
                        previewTts.setAudioAttributes(new AudioAttributes.Builder()
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .build());
                        previewTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                            @Override
                            public void onStart(String utteranceId) {
                                mainHandler.post(() -> {
                                    isPreviewTtsPlaying = true;
                                    updateTtsPreviewButtonUi(false, true);
                                });
                            }

                            @Override
                            public void onDone(String utteranceId) {
                                mainHandler.post(() -> {
                                    isPreviewTtsPlaying = false;
                                    updateTtsPreviewButtonUi(false, false);
                                });
                            }

                            @Override
                            public void onError(String utteranceId) {
                                mainHandler.post(() -> {
                                    isPreviewTtsPlaying = false;
                                    updateTtsPreviewButtonUi(false, false);
                                });
                            }
                        });
                        speakPreviewSample();
                    } else {
                        updateTtsPreviewButtonUi(false, false);
                        Toast.makeText(requireContext(),
                                "Unable to initialize device TTS engine",
                                Toast.LENGTH_SHORT).show();
                    }
                }));
    }

    private void speakPreviewSample() {
        if (previewTts == null || !previewTtsReady || !isAdded()) return;
        TranslationEdition edition = TranslationEdition.findOrDefault(settings.getTranslation());
        Locale locale = edition.ttsLocale != null ? edition.ttsLocale : Locale.US;
        int avail = previewTts.isLanguageAvailable(locale);
        if (avail == TextToSpeech.LANG_MISSING_DATA || avail == TextToSpeech.LANG_NOT_SUPPORTED) {
            updateTtsPreviewButtonUi(false, false);
            Toast.makeText(requireContext(),
                    "Voice pack for " + edition.title + " is missing — tap Phone voice settings",
                    Toast.LENGTH_LONG).show();
            return;
        }
        previewTts.setLanguage(locale);
        Bundle params = new Bundle();
        params.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, TTS_UTTERANCE_ID);
        isPreviewTtsPlaying = true;
        updateTtsPreviewButtonUi(false, true);
        previewTts.speak(edition.sampleText, TextToSpeech.QUEUE_FLUSH, params, TTS_UTTERANCE_ID);
    }

    private void stopTtsPreview() {
        isPreviewTtsPlaying = false;
        if (previewTts != null) {
            try {
                previewTts.stop();
            } catch (Exception ignored) {
            }
        }
        updateTtsPreviewButtonUi(false, false);
    }

    private void shutdownTtsPreview() {
        isPreviewTtsPlaying = false;
        previewTtsReady = false;
        previewTtsInitializing = false;
        if (previewTts != null) {
            try {
                previewTts.stop();
                previewTts.shutdown();
            } catch (Exception ignored) {
            }
            previewTts = null;
        }
    }

    private void updateTtsPreviewButtonUi(boolean preparing, boolean active) {
        if (binding == null) return;
        if (preparing) {
            binding.btnTestTtsVoice.setText("Loading...");
            binding.btnTestTtsVoice.setIconResource(R.drawable.ic_volume_up);
        } else if (active) {
            binding.btnTestTtsVoice.setText("Stop");
            binding.btnTestTtsVoice.setIconResource(R.drawable.ic_pause);
        } else {
            binding.btnTestTtsVoice.setText("Test voice");
            binding.btnTestTtsVoice.setIconResource(R.drawable.ic_volume_up);
        }
    }

    private void openDeviceTtsSettings() {
        try {
            Intent intent = new Intent("com.android.settings.TTS_SETTINGS");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(
                    requireContext(),
                    "Open Android Settings > System > Text-to-speech output",
                    Toast.LENGTH_LONG).show();
        }
    }

    // -------------------------------------------------------------------------
    // Helpers & Lifecycle
    // -------------------------------------------------------------------------

    private Chip inflateFilterChip(@NonNull ViewGroup parent) {
        return (Chip) getLayoutInflater().inflate(
                R.layout.item_settings_filter_chip, parent, false);
    }

    private void beginSmoothTransition() {
        if (binding == null) return;
        AutoTransition transition = new AutoTransition();
        transition.setDuration(180);
        TransitionManager.beginDelayedTransition(binding.layoutSettingsRoot, transition);
    }

    @Override
    public void onPause() {
        super.onPause();
        stopTtsPreview();
    }

    @Override
    public void onDestroyView() {
        shutdownTtsPreview();
        super.onDestroyView();
        binding = null;
    }
}
