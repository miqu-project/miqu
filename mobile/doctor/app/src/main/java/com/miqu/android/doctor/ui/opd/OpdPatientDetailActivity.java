package com.miqu.android.doctor.ui.opd;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.miqu.android.doctor.data.OpdCheckupEntity;
import com.miqu.android.doctor.data.OpdDatabaseHelper;
import com.miqu.android.doctor.data.OpdPatientEntity;
import com.miqu.android.doctor.databinding.ActivityOpdPatientDetailBinding;
import com.miqu.android.doctor.databinding.FragmentOpdPatientDetailBinding;

import java.util.ArrayList;
import java.util.List;

public class OpdPatientDetailActivity extends AppCompatActivity {

    private static final String EXTRA_PATIENT_ID = "extra_patient_id";

    private ActivityOpdPatientDetailBinding binding;
    private OpdDatabaseHelper dbHelper;
    private OpdCheckupsAdapter checkupsAdapter;
    private long patientId = -1L;

    public static void start(Context context, long patientId) {
        Intent intent = new Intent(context, OpdPatientDetailActivity.class);
        intent.putExtra(EXTRA_PATIENT_ID, patientId);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityOpdPatientDetailBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            binding.appBarLayout.setPadding(
                    binding.appBarLayout.getPaddingLeft(),
                    statusBars.top,
                    binding.appBarLayout.getPaddingRight(),
                    binding.appBarLayout.getPaddingBottom());
            binding.content.getRoot().setPadding(
                    binding.content.getRoot().getPaddingLeft(),
                    binding.content.getRoot().getPaddingTop(),
                    binding.content.getRoot().getPaddingRight(),
                    navBars.bottom);
            return insets;
        });

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        dbHelper = OpdDatabaseHelper.getInstance(this);
        patientId = getIntent().getLongExtra(EXTRA_PATIENT_ID, -1L);
        if (patientId <= 0L) {
            finish();
            return;
        }

        checkupsAdapter = new OpdCheckupsAdapter(
                checkup -> OpdCheckupFormActivity.startEdit(this, patientId, checkup.id),
                this::confirmDeleteCheckup
        );

        binding.content.rvCheckups.setLayoutManager(new LinearLayoutManager(this));
        binding.content.rvCheckups.setAdapter(checkupsAdapter);

        binding.content.btnEditPatient.setOnClickListener(v ->
                OpdPatientFormActivity.startEdit(this, patientId));

        binding.content.btnDeletePatient.setOnClickListener(v -> confirmDeletePatient());

        binding.content.fabAddCheckup.setOnClickListener(v ->
                OpdCheckupFormActivity.startNew(this, patientId));

        loadData();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (patientId > 0L) {
            loadData();
        }
    }

    private void loadData() {
        OpdPatientEntity patient = dbHelper.getPatientById(patientId);
        if (patient == null) {
            finish();
            return;
        }
        bindPatient(patient);

        List<OpdCheckupEntity> checkups = dbHelper.getCheckupsForPatient(patientId);
        checkupsAdapter.submitList(checkups);
        binding.content.tvCheckupsCountBadge.setText(
                checkups.size() == 1 ? "1 Checkup" : checkups.size() + " Checkups");
        binding.content.tvEmptyCheckups.setVisibility(checkups.isEmpty() ? View.VISIBLE : View.GONE);

        int nextNumber = dbHelper.getNextCheckupNumber(patientId);
        binding.content.fabAddCheckup.setText("Add Checkup #" + nextNumber);
    }

    private void bindPatient(OpdPatientEntity p) {
        FragmentOpdPatientDetailBinding c = binding.content;
        binding.toolbar.setTitle(p.name);

        if (!p.regNo.trim().isEmpty()) {
            c.tvParticularsLabel.setText("PATIENT PARTICULARS • REG: " + p.regNo.trim());
        } else {
            c.tvParticularsLabel.setText("PATIENT PARTICULARS");
        }

        List<String> metaParts = new ArrayList<>();
        if (!p.age.trim().isEmpty()) metaParts.add("Age: " + p.age.trim() + " yrs");
        if (!p.gender.trim().isEmpty()) metaParts.add("Sex: " + p.gender.trim());
        c.tvDetailMeta.setText(metaParts.isEmpty() ? "Age / Sex: Not recorded" : String.join(" • ", metaParts));

        if (!p.phone.trim().isEmpty()) {
            c.tvDetailPhone.setText("Phone: " + p.phone.trim());
            c.tvDetailPhone.setVisibility(View.VISIBLE);
        } else {
            c.tvDetailPhone.setVisibility(View.GONE);
        }

        if (!p.address.trim().isEmpty()) {
            c.tvDetailAddress.setText("Address: " + p.address.trim());
            c.tvDetailAddress.setVisibility(View.VISIBLE);
        } else {
            c.tvDetailAddress.setVisibility(View.GONE);
        }

        if (!p.significantDisease.trim().isEmpty()) {
            c.tvDetailSignificantDisease.setText("Significant Disease: " + p.significantDisease.trim());
            c.cardSignificantDisease.setVisibility(View.VISIBLE);
        } else {
            c.cardSignificantDisease.setVisibility(View.GONE);
        }

        List<String> historyLines = new ArrayList<>();
        if (!p.chiefComplaints.trim().isEmpty()) historyLines.add("Chief Complaints: " + p.chiefComplaints);
        if (!p.hpi.trim().isEmpty()) historyLines.add("HPI: " + p.hpi);
        if (!p.pastHistory.trim().isEmpty()) historyLines.add("Past Illness: " + p.pastHistory);
        if (!p.drugHistory.trim().isEmpty()) historyLines.add("Drug History: " + p.drugHistory);
        if (!p.allergicHistory.trim().isEmpty()) historyLines.add("Allergic History: " + p.allergicHistory);
        if (!p.medicineHistory.trim().isEmpty()) historyLines.add("Medicine History: " + p.medicineHistory);

        if (!historyLines.isEmpty()) {
            c.dividerHistory.setVisibility(View.VISIBLE);
            c.tvDetailHistory.setVisibility(View.VISIBLE);
            c.tvDetailHistory.setText(String.join("\n\n", historyLines));
        } else {
            c.dividerHistory.setVisibility(View.GONE);
            c.tvDetailHistory.setVisibility(View.GONE);
        }
    }

    private void confirmDeletePatient() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Delete Patient Record")
                .setMessage("Delete this patient and all their serialized checkups? This cannot be undone.")
                .setPositiveButton("Delete", (dialog, which) -> {
                    dbHelper.deletePatient(patientId);
                    Toast.makeText(this, "Patient deleted", Toast.LENGTH_SHORT).show();
                    finish();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteCheckup(OpdCheckupEntity checkup) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Delete Checkup #" + checkup.checkupNumber)
                .setMessage("Remove this checkup from the monitor?")
                .setPositiveButton("Delete", (dialog, which) -> {
                    dbHelper.deleteCheckup(checkup.id, patientId);
                    Toast.makeText(this, "Checkup deleted", Toast.LENGTH_SHORT).show();
                    loadData();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
