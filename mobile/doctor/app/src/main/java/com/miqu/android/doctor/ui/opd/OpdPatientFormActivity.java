package com.miqu.android.doctor.ui.opd;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.doctor.R;
import com.miqu.android.doctor.data.OpdDatabaseHelper;
import com.miqu.android.doctor.data.OpdPatientEntity;
import com.miqu.android.doctor.databinding.ActivityOpdPatientFormBinding;
import com.miqu.android.doctor.databinding.FragmentOpdPatientFormBinding;

import java.util.Locale;

public class OpdPatientFormActivity extends AppCompatActivity {

    private static final String EXTRA_PATIENT_ID = "extra_patient_id";

    private ActivityOpdPatientFormBinding binding;
    private OpdDatabaseHelper dbHelper;
    private long editingPatientId = -1L;
    private OpdPatientEntity existingPatient;

    public static void startNew(Context context) {
        context.startActivity(new Intent(context, OpdPatientFormActivity.class));
    }

    public static void startEdit(Context context, long patientId) {
        Intent intent = new Intent(context, OpdPatientFormActivity.class);
        intent.putExtra(EXTRA_PATIENT_ID, patientId);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityOpdPatientFormBinding.inflate(getLayoutInflater());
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
        editingPatientId = getIntent().getLongExtra(EXTRA_PATIENT_ID, -1L);

        if (editingPatientId > 0) {
            binding.toolbar.setTitle("Edit Patient");
            existingPatient = dbHelper.getPatientById(editingPatientId);
            if (existingPatient != null) {
                populateFields(existingPatient);
            }
        } else {
            binding.toolbar.setTitle("New OPD Patient");
        }

        binding.content.btnSavePatient.setOnClickListener(v -> savePatient());
    }

    private void populateFields(OpdPatientEntity p) {
        FragmentOpdPatientFormBinding c = binding.content;
        c.etName.setText(p.name);
        c.etRegNo.setText(p.regNo);
        c.etAge.setText(p.age);
        String gender = p.gender.toLowerCase(Locale.ROOT);
        if ("male".equals(gender)) {
            c.toggleGender.check(R.id.btnGenderMale);
        } else if ("female".equals(gender)) {
            c.toggleGender.check(R.id.btnGenderFemale);
        } else if ("other".equals(gender)) {
            c.toggleGender.check(R.id.btnGenderOther);
        }
        c.etPhone.setText(p.phone);
        c.etAddress.setText(p.address);
        c.etSignificantDisease.setText(p.significantDisease);
        c.etChiefComplaints.setText(p.chiefComplaints);
        c.etHpi.setText(p.hpi);
        c.etPastHistory.setText(p.pastHistory);
        c.etDrugHistory.setText(p.drugHistory);
        c.etAllergicHistory.setText(p.allergicHistory);
        c.etMedicineHistory.setText(p.medicineHistory);
    }

    private String selectedGender() {
        int id = binding.content.toggleGender.getCheckedButtonId();
        if (id == R.id.btnGenderMale) return "Male";
        if (id == R.id.btnGenderFemale) return "Female";
        if (id == R.id.btnGenderOther) return "Other";
        return "";
    }

    private static String trimmedText(TextInputEditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    private void savePatient() {
        FragmentOpdPatientFormBinding c = binding.content;
        String name = trimmedText(c.etName);
        if (name.isEmpty()) {
            c.tilName.setError("Patient name is required");
            c.etName.requestFocus();
            return;
        }
        c.tilName.setError(null);

        long now = System.currentTimeMillis();
        OpdPatientEntity entity = new OpdPatientEntity(
                existingPatient != null ? existingPatient.id : 0L,
                trimmedText(c.etRegNo),
                name,
                trimmedText(c.etAge),
                selectedGender(),
                trimmedText(c.etPhone),
                trimmedText(c.etAddress),
                trimmedText(c.etSignificantDisease),
                trimmedText(c.etChiefComplaints),
                trimmedText(c.etHpi),
                trimmedText(c.etPastHistory),
                trimmedText(c.etDrugHistory),
                trimmedText(c.etAllergicHistory),
                trimmedText(c.etMedicineHistory),
                existingPatient != null ? existingPatient.createdAt : now,
                now
        );

        if (existingPatient != null) {
            dbHelper.updatePatient(entity);
            Toast.makeText(this, "Patient record updated", Toast.LENGTH_SHORT).show();
            finish();
        } else {
            long newId = dbHelper.insertPatient(entity);
            if (newId > 0) {
                Toast.makeText(this, "Patient saved", Toast.LENGTH_SHORT).show();
                OpdPatientDetailActivity.start(this, newId);
                finish();
            } else {
                Toast.makeText(this, "Failed to save patient", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
