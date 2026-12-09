package com.miqu.android.doctor.ui.rabies;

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
import com.miqu.android.doctor.databinding.FragmentRabiesBinding;
import com.miqu.android.doctor.databinding.ItemDoseVisitBinding;
import com.miqu.android.doctor.model.DoseVisit;
import com.miqu.android.doctor.model.RabiesCalculator;
import com.miqu.android.doctor.model.RabiesSchedule;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

public class RabiesFragment extends Fragment {

    private FragmentRabiesBinding binding;

    private LocalDate selectedDay0Date = LocalDate.now();
    private boolean isIdMode = true;
    private boolean isPriorVaccinated = false;

    private final DateTimeFormatter dateFormatter =
            DateTimeFormatter.ofPattern("EEE, MMM dd, yyyy", Locale.getDefault());

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentRabiesBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        setupListeners();
        updateDateButtonLabel();
        recalculate();
    }

    private void setupListeners() {
        binding.btnPickDay0Date.setOnClickListener(v -> {
            MaterialDatePicker<Long> picker = MaterialDatePicker.Builder.datePicker()
                    .setTitleText("Select Day 0 Date")
                    .setSelection(selectedDay0Date.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli())
                    .build();

            picker.addOnPositiveButtonClickListener(millis -> {
                selectedDay0Date = Instant.ofEpochMilli(millis)
                        .atZone(ZoneId.of("UTC"))
                        .toLocalDate();
                updateDateButtonLabel();
                recalculate();
            });
            picker.show(getParentFragmentManager(), "RABIES_DATE_PICKER");
        });

        binding.btnToday.setOnClickListener(v -> {
            selectedDay0Date = LocalDate.now();
            updateDateButtonLabel();
            recalculate();
        });

        binding.toggleRegimen.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (isChecked) {
                isIdMode = (checkedId == R.id.btnRegimenId);
                recalculate();
            }
        });

        binding.switchPriorVaccine.setOnCheckedChangeListener((buttonView, isChecked) -> {
            isPriorVaccinated = isChecked;
            binding.toggleRegimen.setVisibility(isChecked ? View.GONE : View.VISIBLE);
            binding.cardRig.setVisibility(isChecked ? View.GONE : View.VISIBLE);
            recalculate();
        });

        binding.etWeight.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                recalculate();
            }
        });
    }

    private void updateDateButtonLabel() {
        binding.btnPickDay0Date.setText("Day 0: " + selectedDay0Date.format(dateFormatter));
    }

    private void recalculate() {
        Double weight = null;
        if (binding.etWeight.getText() != null) {
            try {
                weight = Double.parseDouble(binding.etWeight.getText().toString().trim());
            } catch (NumberFormatException ignored) {
            }
        }
        RabiesSchedule schedule = RabiesCalculator.calculate(selectedDay0Date, weight);
        displaySchedule(schedule);
    }

    private void displaySchedule(RabiesSchedule schedule) {
        List<DoseVisit> visits;
        if (isPriorVaccinated) {
            binding.tvScheduleHeading.setText("Re-Exposure Regimen Schedule");
            binding.tvScheduleSubheading.setText("Previously fully vaccinated patients — 2 visits only (No RIG)");
            visits = schedule.reExposureVisits;
        } else if (isIdMode) {
            binding.tvScheduleHeading.setText("Intradermal (ID) Regimen Schedule");
            binding.tvScheduleSubheading.setText("Updated Thai Red Cross (Days 0, 3, 7, 28) — 2 sites (0.1 mL each)");
            visits = schedule.idVisits;
        } else {
            binding.tvScheduleHeading.setText("Intramuscular (IM) Regimen Schedule");
            binding.tvScheduleSubheading.setText("Essen Regimen (Days 0, 3, 7, 14, 28) — 1 standard vial in deltoid");
            visits = schedule.imVisits;
        }

        binding.layoutVisitsContainer.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (DoseVisit visit : visits) {
            ItemDoseVisitBinding itemBinding =
                    ItemDoseVisitBinding.inflate(inflater, binding.layoutVisitsContainer, false);
            itemBinding.tvVisitLabel.setText(visit.label);
            itemBinding.tvVisitDate.setText(visit.date.format(dateFormatter));
            itemBinding.tvVisitDetails.setText(visit.details);
            binding.layoutVisitsContainer.addView(itemBinding.getRoot());
        }

        if (schedule.hrigDoseIu != null && schedule.erigDoseIu != null) {
            binding.tvHrigDose.setText(schedule.hrigDoseIu.intValue() + " IU");
            binding.tvErigDose.setText(schedule.erigDoseIu.intValue() + " IU");
        } else {
            binding.tvHrigDose.setText("--");
            binding.tvErigDose.setText("--");
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
