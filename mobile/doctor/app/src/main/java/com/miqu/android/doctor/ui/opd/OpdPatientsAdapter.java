package com.miqu.android.doctor.ui.opd;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.doctor.data.OpdPatientEntity;
import com.miqu.android.doctor.data.OpdPatientSummary;
import com.miqu.android.doctor.databinding.ItemOpdPatientBinding;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class OpdPatientsAdapter extends RecyclerView.Adapter<OpdPatientsAdapter.PatientViewHolder> {

    public interface OnPatientClickListener {
        void onPatientClick(OpdPatientSummary summary);
    }

    private final OnPatientClickListener onPatientClicked;
    private List<OpdPatientSummary> items = Collections.emptyList();
    private final SimpleDateFormat dateFormatter = new SimpleDateFormat("MMM dd, yyyy", Locale.getDefault());

    public OpdPatientsAdapter(OnPatientClickListener onPatientClicked) {
        this.onPatientClicked = onPatientClicked;
    }

    public void submitList(List<OpdPatientSummary> newItems) {
        this.items = newItems != null ? newItems : Collections.emptyList();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public PatientViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemOpdPatientBinding binding = ItemOpdPatientBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new PatientViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull PatientViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public class PatientViewHolder extends RecyclerView.ViewHolder {
        private final ItemOpdPatientBinding binding;

        public PatientViewHolder(ItemOpdPatientBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(OpdPatientSummary summary) {
            OpdPatientEntity p = summary.patient;
            binding.tvPatientName.setText(p.name);

            String checkupLabel = summary.checkupCount == 1
                    ? "1 Checkup"
                    : summary.checkupCount + " Checkups";
            binding.tvCheckupCount.setText(checkupLabel);

            List<String> metaParts = new ArrayList<>();
            if (!p.age.trim().isEmpty()) metaParts.add(p.age + " yrs");
            if (!p.gender.trim().isEmpty()) metaParts.add(p.gender);
            binding.tvPatientMeta.setText(String.join(" • ", metaParts));
            binding.tvPatientMeta.setVisibility(metaParts.isEmpty() ? View.GONE : View.VISIBLE);

            if (!p.address.trim().isEmpty()) {
                binding.tvPatientAddress.setText(p.address.trim());
                binding.tvPatientAddress.setVisibility(View.VISIBLE);
            } else {
                binding.tvPatientAddress.setVisibility(View.GONE);
            }

            if (!p.significantDisease.trim().isEmpty()) {
                binding.tvChiefComplaint.setText("Dx / History: " + p.significantDisease);
                binding.tvChiefComplaint.setVisibility(View.VISIBLE);
            } else if (!p.chiefComplaints.trim().isEmpty()) {
                binding.tvChiefComplaint.setText("C/C: " + p.chiefComplaints);
                binding.tvChiefComplaint.setVisibility(View.VISIBLE);
            } else {
                binding.tvChiefComplaint.setVisibility(View.GONE);
            }

            List<String> dxParts = new ArrayList<>();
            if (summary.lastDiagnosis != null && !summary.lastDiagnosis.trim().isEmpty()) {
                dxParts.add("Dx: " + summary.lastDiagnosis);
            }
            if (summary.lastCheckupAt != null) {
                dxParts.add(dateFormatter.format(new Date(summary.lastCheckupAt)));
            }
            if (!dxParts.isEmpty()) {
                binding.tvLastDiagnosis.setText(String.join(" • ", dxParts));
                binding.tvLastDiagnosis.setVisibility(View.VISIBLE);
            } else {
                binding.tvLastDiagnosis.setVisibility(View.GONE);
            }

            binding.getRoot().setOnClickListener(v -> onPatientClicked.onPatientClick(summary));
        }
    }
}
