package com.miqu.android.doctor.ui.pregnancy;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.datepicker.MaterialDatePicker;
import com.miqu.android.doctor.R;
import com.miqu.android.doctor.databinding.FragmentPregnancyBinding;
import com.miqu.android.doctor.databinding.ItemMilestoneBinding;
import com.miqu.android.doctor.model.Milestone;
import com.miqu.android.doctor.model.PregnancyCalculator;
import com.miqu.android.doctor.model.PregnancyResult;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public class PregnancyFragment extends Fragment {

    private interface DateConsumer {
        void accept(LocalDate date);
    }

    private FragmentPregnancyBinding binding;

    private LocalDate selectedLmpDate = LocalDate.now().minusWeeks(8);
    private LocalDate selectedScanDate = LocalDate.now();
    private int cycleLength = 28;
    private boolean isLmpMode = true;

    private final DateTimeFormatter dateFormatter =
            DateTimeFormatter.ofPattern("MMM dd, yyyy", Locale.getDefault());
    private final DateTimeFormatter rangeFormatter =
            DateTimeFormatter.ofPattern("MMM dd", Locale.getDefault());

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentPregnancyBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        setupListeners();
        updateDateButtonLabels();
        recalculate();
    }

    private void setupListeners() {
        binding.toggleMethod.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                isLmpMode = (checkedId == R.id.btnMethodLmp);
                binding.layoutLmpInput.setVisibility(isLmpMode ? View.VISIBLE : View.GONE);
                binding.layoutUltrasoundInput.setVisibility(isLmpMode ? View.GONE : View.VISIBLE);
                recalculate();
            }
        });

        binding.btnPickLmpDate.setOnClickListener(v -> showDatePicker(selectedLmpDate, pickedDate -> {
            selectedLmpDate = pickedDate;
            updateDateButtonLabels();
            recalculate();
        }));

        binding.btnPickScanDate.setOnClickListener(v -> showDatePicker(selectedScanDate, pickedDate -> {
            selectedScanDate = pickedDate;
            updateDateButtonLabels();
            recalculate();
        }));

        binding.sliderCycleLength.addOnChangeListener((slider, value, fromUser) -> {
            cycleLength = (int) value;
            binding.labelCycleLength.setText("Average Cycle Length: " + cycleLength + " Days");
            recalculate();
        });

        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                recalculate();
            }
        };
        binding.etScanWeeks.addTextChangedListener(watcher);
        binding.etScanDays.addTextChangedListener(watcher);
    }

    private void showDatePicker(LocalDate initialDate, DateConsumer onDateSelected) {
        MaterialDatePicker<Long> picker = MaterialDatePicker.Builder.datePicker()
                .setTitleText("Select Date")
                .setSelection(initialDate.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli())
                .build();

        picker.addOnPositiveButtonClickListener(selectionMillis -> {
            LocalDate date = Instant.ofEpochMilli(selectionMillis)
                    .atZone(ZoneId.of("UTC"))
                    .toLocalDate();
            onDateSelected.accept(date);
        });
        picker.show(getParentFragmentManager(), "PREGNANCY_DATE_PICKER");
    }

    private void updateDateButtonLabels() {
        binding.btnPickLmpDate.setText("LMP: " + selectedLmpDate.format(dateFormatter));
        binding.btnPickScanDate.setText("Scan: " + selectedScanDate.format(dateFormatter));
    }

    private void recalculate() {
        PregnancyResult result;
        if (isLmpMode) {
            result = PregnancyCalculator.calculateFromLmp(selectedLmpDate, cycleLength);
        } else {
            int weeks = parseIntOrDefault(
                    binding.etScanWeeks.getText() != null ? binding.etScanWeeks.getText().toString() : "", 12);
            int days = parseIntOrDefault(
                    binding.etScanDays.getText() != null ? binding.etScanDays.getText().toString() : "", 0);
            result = PregnancyCalculator.calculateFromUltrasound(selectedScanDate, weeks, days);
        }
        displayResult(result);
    }

    private static int parseIntOrDefault(String text, int fallback) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void displayResult(PregnancyResult result) {
        binding.tvEddDate.setText(result.edd.format(dateFormatter));
        binding.tvGestationalAge.setText(result.gestationalWeeks + " Weeks, " + result.gestationalDays + " Days");
        binding.chipTrimester.setText("Trimester " + result.trimester);
        binding.tvProgressLabel.setText("Pregnancy Progress: " + result.progressPercent + "%");
        binding.progressPregnancy.setProgress(result.progressPercent);

        binding.layoutMilestonesContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (Milestone milestone : result.milestones) {
            ItemMilestoneBinding itemBinding =
                    ItemMilestoneBinding.inflate(inflater, binding.layoutMilestonesContainer, false);
            itemBinding.tvMilestoneTitle.setText(milestone.title);
            itemBinding.tvMilestoneDates.setText(
                    milestone.windowStart.format(rangeFormatter) + " – " + milestone.windowEnd.format(rangeFormatter));
            itemBinding.tvMilestoneDescription.setText(milestone.description);
            binding.layoutMilestonesContainer.addView(itemBinding.getRoot());
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
