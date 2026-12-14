package com.miqu.android.recitation.ui.reader;

import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.recitation.data.ReciterCatalogRepository;
import com.miqu.android.recitation.data.UserSettings;
import com.miqu.android.recitation.databinding.BottomSheetReaderAppearanceBinding;
import com.miqu.android.recitation.databinding.DialogSettingsPickerBinding;
import com.miqu.android.recitation.databinding.ItemSettingsPickerBinding;
import com.miqu.android.recitation.model.Reciter;
import com.miqu.android.recitation.ui.settings.SettingsActivity;
import com.miqu.android.recitation.util.FontHelper;

import java.util.ArrayList;
import java.util.List;

public class ReaderAppearanceBottomSheetFragment extends BottomSheetDialogFragment {

    public static final String REQUEST_KEY = "reader_appearance_changed";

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

    private final OptionPair<String>[] translationOptions = new OptionPair[]{
            new OptionPair<>("English (Sahih International)", UserSettings.TRANS_ENGLISH),
            new OptionPair<>("Bengali (মুহিউদ্দীন খান / ইসলামিক ফাউন্ডেশন)", UserSettings.TRANS_BENGALI),
            new OptionPair<>("Urdu (احمد علی)", UserSettings.TRANS_URDU),
            new OptionPair<>("Indonesian (Bahasa Indonesia)", UserSettings.TRANS_INDONESIAN),
            new OptionPair<>("Assamese (অসমীয়া)", UserSettings.TRANS_ASSAMESE),
            new OptionPair<>("English (Abdullah Yusuf Ali)", UserSettings.TRANS_YUSUF_ALI)
    };

    public ReaderAppearanceBottomSheetFragment() {}

    private void notifyAppearanceChanged() {
        getParentFragmentManager().setFragmentResult(REQUEST_KEY, Bundle.EMPTY);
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

        // 1. Display Mode segmented control
        boolean showArabic = settings.isShowArabic();
        boolean showTranslation = settings.isShowTranslation();
        if (showArabic && showTranslation) {
            binding.toggleDisplayMode.check(com.miqu.android.recitation.R.id.btnDisplayBoth);
        } else if (!showArabic && showTranslation) {
            binding.toggleDisplayMode.check(com.miqu.android.recitation.R.id.btnDisplayTranslation);
        } else {
            binding.toggleDisplayMode.check(com.miqu.android.recitation.R.id.btnDisplayArabic);
        }
        binding.toggleDisplayMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            boolean arabic = checkedId == com.miqu.android.recitation.R.id.btnDisplayArabic
                    || checkedId == com.miqu.android.recitation.R.id.btnDisplayBoth;
            boolean translation = checkedId == com.miqu.android.recitation.R.id.btnDisplayTranslation
                    || checkedId == com.miqu.android.recitation.R.id.btnDisplayBoth;
            settings.setShowArabic(arabic);
            settings.setShowTranslation(translation);
            notifyAppearanceChanged();
        });

        // 2. Translation & font rows
        updateTranslationLabels();
        binding.rowTranslation.setOnClickListener(v -> showTranslationPicker());
        binding.rowTranslationFont.setOnClickListener(v -> showTranslationFontPicker());

        // 3. Font size sliders
        float arabicSize = Math.max(18f, Math.min(42f, Math.round(settings.getArabicFontSize())));
        binding.sliderFontSize.setValue(arabicSize);
        binding.textFontSizeLabel.setText("Arabic Font Size (" + (int) arabicSize + "sp)");
        binding.sliderFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setArabicFontSize(value);
            binding.textFontSizeLabel.setText("Arabic Font Size (" + (int) value + "sp)");
            notifyAppearanceChanged();
        });

        float transSize = Math.max(12f, Math.min(24f, Math.round(settings.getTranslationFontSize())));
        binding.sliderTranslationFontSize.setValue(transSize);
        binding.textTranslationFontSizeLabel.setText(
                "Translation Font Size (" + (int) transSize + "sp)");
        binding.sliderTranslationFontSize.addOnChangeListener((slider, value, fromUser) -> {
            settings.setTranslationFontSize(value);
            binding.textTranslationFontSizeLabel.setText("Translation Font Size (" + (int) value + "sp)");
            notifyAppearanceChanged();
        });

        // 4. Audio recitation segmented control + pickers
        int curAudioMode = settings.getAudioRecitationMode();
        if (curAudioMode == 1) {
            binding.toggleAudioMode.check(com.miqu.android.recitation.R.id.btnAudioTranslation);
        } else if (curAudioMode == 2) {
            binding.toggleAudioMode.check(com.miqu.android.recitation.R.id.btnAudioBoth);
        } else {
            binding.toggleAudioMode.check(com.miqu.android.recitation.R.id.btnAudioArabic);
        }
        binding.toggleAudioMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            int mode = 0;
            if (checkedId == com.miqu.android.recitation.R.id.btnAudioTranslation) {
                mode = 1;
            } else if (checkedId == com.miqu.android.recitation.R.id.btnAudioBoth) {
                mode = 2;
            }
            settings.setAudioRecitationMode(mode);
            updateAudioLabels();
            notifyAppearanceChanged();
        });
        updateAudioLabels();
        binding.rowReciter.setOnClickListener(v -> showReciterPicker());
        binding.rowTranslationReciter.setOnClickListener(v -> showTranslationReciterPicker());

        // 5. All Settings jump button
        binding.btnAllSettings.setOnClickListener(v -> {
            dismiss();
            startActivity(new Intent(requireContext(), SettingsActivity.class));
        });
    }

    private void updateTranslationLabels() {
        String transLabel = translationOptions[0].label;
        for (OptionPair<String> option : translationOptions) {
            if (option.value.equals(settings.getTranslation())) {
                transLabel = option.label;
                break;
            }
        }
        binding.textCurrentTranslation.setText(transLabel);

        List<FontHelper.FontOption> fontList = FontHelper.getFontsForLanguage(settings.getTranslation());
        String currentFontKey = FontHelper.getSelectedFontForLanguage(settings, settings.getTranslation());
        String fontLabel = fontList.isEmpty() ? "" : fontList.get(0).label;
        for (FontHelper.FontOption opt : fontList) {
            if (opt.key.equals(currentFontKey)) {
                fontLabel = opt.label;
                break;
            }
        }
        binding.textCurrentTranslationFont.setText(fontLabel);
    }

    private void updateAudioLabels() {
        List<Reciter> arabicReciters = com.miqu.android.recitation.data.ReciterCatalogRepository
                .getArabicReciters(requireContext());
        String reciterName = arabicReciters.isEmpty() ? "" : arabicReciters.get(0).name;
        for (Reciter r : arabicReciters) {
            if (r.identifier.equals(settings.getReciterIdentifier())) {
                reciterName = r.name;
                break;
            }
        }
        binding.textCurrentReciter.setText(reciterName);

        int currentMode = settings.getAudioRecitationMode();
        binding.layoutArabicReciter.setVisibility(
                (currentMode == 0 || currentMode == 2) ? View.VISIBLE : View.GONE);
        binding.layoutTranslationReciter.setVisibility(
                (currentMode == 1 || currentMode == 2) ? View.VISIBLE : View.GONE);

        List<Reciter> transReciters = com.miqu.android.recitation.data.ReciterCatalogRepository
                .getTranslationReciters(requireContext());
        String transReciterName = transReciters.isEmpty() ? "" : transReciters.get(0).name;
        for (Reciter r : transReciters) {
            if (r.identifier.equals(settings.getTranslationReciterIdentifier())) {
                transReciterName = r.name;
                break;
            }
        }
        binding.textCurrentTranslationReciter.setText(transReciterName);
    }

    private void showTranslationPicker() {
        String[] labels = new String[translationOptions.length];
        int selected = 0;
        for (int i = 0; i < translationOptions.length; i++) {
            labels[i] = translationOptions[i].label;
            if (translationOptions[i].value.equals(settings.getTranslation())) {
                selected = i;
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Translation Language")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    settings.setTranslation(translationOptions[which].value);
                    updateTranslationLabels();
                    notifyAppearanceChanged();
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showTranslationFontPicker() {
        List<FontHelper.FontOption> fontList = FontHelper.getFontsForLanguage(settings.getTranslation());
        if (fontList.isEmpty()) return;
        String[] labels = new String[fontList.size()];
        String currentKey = FontHelper.getSelectedFontForLanguage(settings, settings.getTranslation());
        int selected = 0;
        for (int i = 0; i < fontList.size(); i++) {
            labels[i] = fontList.get(i).label;
            if (fontList.get(i).key.equals(currentKey)) {
                selected = i;
            }
        }
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Translation Font")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    FontHelper.setSelectedFontForLanguage(
                            settings, settings.getTranslation(), fontList.get(which).key);
                    updateTranslationLabels();
                    notifyAppearanceChanged();
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showReciterPicker() {
        showReciterSyncSheet(false);
    }

    private void showTranslationReciterPicker() {
        showReciterSyncSheet(true);
    }

    private void showReciterSyncSheet(boolean isTranslation) {
        final List<Reciter> currentList = new ArrayList<>(isTranslation
                ? ReciterCatalogRepository.getTranslationReciters(requireContext())
                : ReciterCatalogRepository.getArabicReciters(requireContext()));
        if (currentList.isEmpty()) return;

        String currentId = isTranslation
                ? settings.getTranslationReciterIdentifier()
                : settings.getReciterIdentifier();
        final int[] selectedHolder = {findReciterIndex(currentList, currentId)};

        BottomSheetDialog dialog = new BottomSheetDialog(requireContext());
        DialogSettingsPickerBinding sheetBinding = DialogSettingsPickerBinding.inflate(getLayoutInflater());
        dialog.setContentView(sheetBinding.getRoot());

        sheetBinding.textPickerTitle.setText(isTranslation ? "Translation Reciter" : "Arabic Reciter (Qari)");
        sheetBinding.layoutPickerSyncStatus.setVisibility(View.VISIBLE);
        sheetBinding.textPickerSyncStatus.setText(
                isTranslation ? "Refreshing available voices..." : "Refreshing available reciters...");

        RecyclerView.Adapter<ReciterPickerHolder> adapter = new RecyclerView.Adapter<ReciterPickerHolder>() {
            @NonNull
            @Override
            public ReciterPickerHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                ItemSettingsPickerBinding itemBinding = ItemSettingsPickerBinding.inflate(
                        LayoutInflater.from(parent.getContext()), parent, false);
                return new ReciterPickerHolder(itemBinding);
            }

            @Override
            public void onBindViewHolder(@NonNull ReciterPickerHolder holder, int position) {
                boolean isSelected = position == selectedHolder[0];
                holder.itemBinding.textOptionLabel.setText(currentList.get(position).name);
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
                    Reciter chosen = currentList.get(position);
                    if (isTranslation) {
                        settings.setTranslationReciterIdentifier(chosen.identifier);
                    } else {
                        settings.setReciterIdentifier(chosen.identifier);
                    }
                    updateAudioLabels();
                    notifyAppearanceChanged();
                    ensureCompatibleBitrate(chosen, isTranslation);
                });
            }

            @Override
            public int getItemCount() {
                return currentList.size();
            }
        };

        sheetBinding.recyclerPickerOptions.setAdapter(adapter);
        dialog.show();

        ReciterCatalogRepository.syncCatalog(requireContext(), result -> {
            if (!isAdded() || !dialog.isShowing()) return;
            currentList.clear();
            currentList.addAll(isTranslation ? result.translationReciters : result.arabicReciters);
            String latestId = isTranslation
                    ? settings.getTranslationReciterIdentifier()
                    : settings.getReciterIdentifier();
            selectedHolder[0] = findReciterIndex(currentList, latestId);
            adapter.notifyDataSetChanged();
            sheetBinding.layoutPickerSyncStatus.setVisibility(View.GONE);
        });
    }

    private void ensureCompatibleBitrate(Reciter reciter, boolean isTranslation) {
        final android.content.Context appCtx = requireContext().getApplicationContext();
        int current = isTranslation ? settings.getTranslationBitrate() : settings.getArabicBitrate();
        int cachedBest = ReciterCatalogRepository.resolveBitrateForPlayback(
                appCtx, reciter.identifier, current, reciter.bitrate);
        if (cachedBest != current) {
            if (isTranslation) {
                settings.setTranslationBitrate(cachedBest);
            } else {
                settings.setArabicBitrate(cachedBest);
            }
            Toast.makeText(appCtx,
                    "Adjusted quality to " + cachedBest + " kbps for " + reciter.name,
                    Toast.LENGTH_SHORT).show();
        }
        ReciterCatalogRepository.probeBitratesStrict(appCtx, reciter.identifier, available -> {
            if (available.isEmpty()) return;
            String activeId = isTranslation
                    ? settings.getTranslationReciterIdentifier()
                    : settings.getReciterIdentifier();
            if (!reciter.identifier.equals(activeId)) return;
            int latest = isTranslation ? settings.getTranslationBitrate() : settings.getArabicBitrate();
            if (!available.contains(latest)) {
                int best = ReciterCatalogRepository.pickBestBitrate(available, latest, reciter.bitrate);
                if (isTranslation) {
                    settings.setTranslationBitrate(best);
                } else {
                    settings.setArabicBitrate(best);
                }
                Toast.makeText(appCtx,
                        "Adjusted quality to " + best + " kbps for " + reciter.name,
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static int findReciterIndex(List<Reciter> list, String id) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).identifier.equals(id)) return i;
        }
        return 0;
    }

    private static class ReciterPickerHolder extends RecyclerView.ViewHolder {
        final ItemSettingsPickerBinding itemBinding;

        ReciterPickerHolder(ItemSettingsPickerBinding itemBinding) {
            super(itemBinding.getRoot());
            this.itemBinding = itemBinding;
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
