package com.miqu.android.doctor.ui.opd;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.doctor.data.OpdCheckupEntity;
import com.miqu.android.doctor.databinding.ItemOpdCheckupBinding;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class OpdCheckupsAdapter extends RecyclerView.Adapter<OpdCheckupsAdapter.CheckupViewHolder> {

    public interface OnCheckupClickListener {
        void onCheckupClick(OpdCheckupEntity checkup);
    }

    private final OnCheckupClickListener onEditClicked;
    private final OnCheckupClickListener onDeleteClicked;
    private List<OpdCheckupEntity> items = Collections.emptyList();
    private final SimpleDateFormat dateTimeFormatter =
            new SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault());

    public OpdCheckupsAdapter(
            OnCheckupClickListener onEditClicked,
            OnCheckupClickListener onDeleteClicked) {
        this.onEditClicked = onEditClicked;
        this.onDeleteClicked = onDeleteClicked;
    }

    public void submitList(List<OpdCheckupEntity> newItems) {
        this.items = newItems != null ? newItems : Collections.emptyList();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public CheckupViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemOpdCheckupBinding binding = ItemOpdCheckupBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new CheckupViewHolder(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull CheckupViewHolder holder, int position) {
        holder.bind(items.get(position));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    public class CheckupViewHolder extends RecyclerView.ViewHolder {
        private final ItemOpdCheckupBinding binding;

        public CheckupViewHolder(ItemOpdCheckupBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        public void bind(OpdCheckupEntity c) {
            binding.tvCheckupNumber.setText("Checkup #" + c.checkupNumber);
            binding.tvCheckupDate.setText(dateTimeFormatter.format(new Date(c.checkupDate)));

            boolean hasBp = !c.bp.trim().isEmpty();
            boolean hasRbs = !c.rbs.trim().isEmpty();
            if (hasBp || hasRbs) {
                binding.layoutNcdMetrics.setVisibility(View.VISIBLE);
                if (hasBp) {
                    binding.cardBp.setVisibility(View.VISIBLE);
                    binding.tvCheckupBp.setText("BP: " + c.bp.trim());
                } else {
                    binding.cardBp.setVisibility(View.GONE);
                }
                if (hasRbs) {
                    binding.cardRbs.setVisibility(View.VISIBLE);
                    binding.tvCheckupRbs.setText("RBS: " + c.rbs.trim());
                } else {
                    binding.cardRbs.setVisibility(View.GONE);
                }
            } else {
                binding.layoutNcdMetrics.setVisibility(View.GONE);
            }

            if (!c.drugsGiven.trim().isEmpty()) {
                binding.tvCheckupMedicine.setText("Medicine Suggested: " + c.drugsGiven.trim());
                binding.tvCheckupMedicine.setVisibility(View.VISIBLE);
            } else {
                binding.tvCheckupMedicine.setVisibility(View.GONE);
            }

            if (!c.bloodReport.trim().isEmpty()) {
                binding.tvCheckupBloodReport.setText("Blood Report: " + c.bloodReport.trim());
                binding.tvCheckupBloodReport.setVisibility(View.VISIBLE);
            } else {
                binding.tvCheckupBloodReport.setVisibility(View.GONE);
            }

            String extraSummary = formatExtraSummary(c);
            if (!extraSummary.isEmpty()) {
                binding.tvCheckupBody.setText(extraSummary);
                binding.tvCheckupBody.setVisibility(View.VISIBLE);
            } else if (!hasBp && !hasRbs && c.drugsGiven.trim().isEmpty() && c.bloodReport.trim().isEmpty()) {
                binding.tvCheckupBody.setText("No findings recorded");
                binding.tvCheckupBody.setVisibility(View.VISIBLE);
            } else {
                binding.tvCheckupBody.setVisibility(View.GONE);
            }

            binding.getRoot().setOnClickListener(v -> onEditClicked.onCheckupClick(c));
            binding.btnEditCheckup.setOnClickListener(v -> onEditClicked.onCheckupClick(c));
            binding.btnDeleteCheckup.setOnClickListener(v -> onDeleteClicked.onCheckupClick(c));
        }

        private String formatExtraSummary(OpdCheckupEntity c) {
            List<String> lines = new ArrayList<>();

            List<String> genParts = new ArrayList<>();
            if (!c.pr.trim().isEmpty()) genParts.add("PR: " + c.pr);
            if (!c.spo2.trim().isEmpty()) genParts.add("SpO2: " + c.spo2);
            if (!c.rr.trim().isEmpty()) genParts.add("RR: " + c.rr);
            if (!c.temp.trim().isEmpty()) genParts.add("Temp: " + c.temp);
            if (!c.weight.trim().isEmpty()) genParts.add("Wt: " + c.weight);
            if (!c.build.trim().isEmpty()) genParts.add("Build: " + c.build);
            if (!c.appearance.trim().isEmpty()) genParts.add("Appearance: " + c.appearance);
            if (!genParts.isEmpty()) {
                lines.add("General Exam: " + String.join(" | ", genParts));
            }

            String picdo = c.picdoSummary();
            if (!picdo.trim().isEmpty()) {
                lines.add("PICDO: " + picdo);
            }

            List<String> sysParts = new ArrayList<>();
            if (!c.cns.trim().isEmpty()) sysParts.add("CNS: " + c.cns);
            if (!c.cvs.trim().isEmpty()) sysParts.add("CVS: " + c.cvs);
            if (!c.chest.trim().isEmpty()) sysParts.add("Chest: " + c.chest);
            if (!c.perAbdomen.trim().isEmpty()) sysParts.add("P/A: " + c.perAbdomen);
            if (!sysParts.isEmpty()) {
                lines.add("Systemic: " + String.join(" | ", sysParts));
            }

            if (!c.localExamination.trim().isEmpty()) lines.add("Local Exam: " + c.localExamination);
            if (!c.diagnosis.trim().isEmpty()) lines.add("Diagnosis: " + c.diagnosis);
            if (!c.specialRemarks.trim().isEmpty()) lines.add("Remarks: " + c.specialRemarks);

            return String.join("\n", lines);
        }
    }
}
