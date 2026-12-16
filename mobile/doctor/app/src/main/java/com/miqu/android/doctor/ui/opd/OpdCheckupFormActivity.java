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

import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.doctor.data.OpdCheckupEntity;
import com.miqu.android.doctor.data.OpdDatabaseHelper;
import com.miqu.android.doctor.databinding.ActivityOpdCheckupFormBinding;
import com.miqu.android.doctor.databinding.FragmentOpdCheckupFormBinding;

import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.Locale;

public class OpdCheckupFormActivity extends AppCompatActivity {

    private static final String EXTRA_PATIENT_ID = "extra_patient_id";
    private static final String EXTRA_CHECKUP_ID = "extra_checkup_id";

    private ActivityOpdCheckupFormBinding binding;
    private OpdDatabaseHelper dbHelper;
    private long patientId = -1L;
    private long checkupId = -1L;
    private OpdCheckupEntity existingCheckup;
    private int checkupNumber = 1;
    private long checkupDateMillis = System.currentTimeMillis();

    private final SimpleDateFormat dateFormatter = new SimpleDateFormat("MMM dd, yyyy", Locale.getDefault());

    public static void startNew(Context context, long patientId) {
        Intent intent = new Intent(context, OpdCheckupFormActivity.class);
        intent.putExtra(EXTRA_PATIENT_ID, patientId);
        context.startActivity(intent);
    }

    public static void startEdit(Context context, long patientId, long checkupId) {
        Intent intent = new Intent(context, OpdCheckupFormActivity.class);
        intent.putExtra(EXTRA_PATIENT_ID, patientId);
        intent.putExtra(EXTRA_CHECKUP_ID, checkupId);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityOpdCheckupFormBinding.inflate(getLayoutInflater());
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
        checkupId = getIntent().getLongExtra(EXTRA_CHECKUP_ID, -1L);

        if (patientId <= 0L) {
            finish();
            return;
        }

        if (checkupId > 0L) {
            existingCheckup = dbHelper.getCheckupById(checkupId);
            if (existingCheckup != null) {
                checkupNumber = existingCheckup.checkupNumber;
                checkupDateMillis = existingCheckup.checkupDate;
                populateFields(existingCheckup);
                binding.toolbar.setTitle("Edit Checkup #" + checkupNumber);
            }
        } else {
            checkupNumber = dbHelper.getNextCheckupNumber(patientId);
            binding.toolbar.setTitle("New Checkup #" + checkupNumber);
        }

        binding.content.tvCheckupSerialBadge.setText("Checkup #" + checkupNumber);
        updateDateLabel();

        binding.content.btnPickCheckupDate.setOnClickListener(v -> pickDate());
        binding.content.btnSaveCheckup.setOnClickListener(v -> saveCheckup());
    }

    private void populateFields(OpdCheckupEntity ch) {
        FragmentOpdCheckupFormBinding c = binding.content;
        c.etBp.setText(ch.bp);
        c.etRbs.setText(ch.rbs);
        c.etPr.setText(ch.pr);
        c.etSpo2.setText(ch.spo2);
        c.etRr.setText(ch.rr);
        c.etWeight.setText(ch.weight);
        c.etTemp.setText(ch.temp);
        c.etBuild.setText(ch.build);
        c.etAppearance.setText(ch.appearance);

        c.chipPallor.setChecked(ch.pallor);
        c.chipIcterus.setChecked(ch.icterus);
        c.chipCyanosis.setChecked(ch.cyanosis);
        c.chipClubbing.setChecked(ch.clubbingDeformity);
        c.chipOedema.setChecked(ch.oedema);
        c.etPicdoNotes.setText(ch.picdoNotes);

        c.etCns.setText(ch.cns);
        c.etCvs.setText(ch.cvs);
        c.etChest.setText(ch.chest);
        c.etPerAbdomen.setText(ch.perAbdomen);

        c.etLocalExamination.setText(ch.localExamination);
        c.etDiagnosis.setText(ch.diagnosis);
        c.etDrugsGiven.setText(ch.drugsGiven);
        c.etBloodReport.setText(ch.bloodReport);
        c.etSpecialRemarks.setText(ch.specialRemarks);
    }

    private void updateDateLabel() {
        binding.content.btnPickCheckupDate.setText(dateFormatter.format(new Date(checkupDateMillis)));
    }

    private void pickDate() {
        LocalDate currentLocal = Instant.ofEpochMilli(checkupDateMillis)
                .atZone(ZoneId.systemDefault())
                .toLocalDate();
        long utcSelection = currentLocal.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli();

        MaterialDatePicker<Long> picker = MaterialDatePicker.Builder.datePicker()
                .setTitleText("Select Checkup Date")
                .setSelection(utcSelection)
                .build();

        picker.addOnPositiveButtonClickListener(millis -> {
            LocalDate pickedDate = Instant.ofEpochMilli(millis)
                    .atZone(ZoneId.of("UTC"))
                    .toLocalDate();
            LocalTime currentTime = Instant.ofEpochMilli(checkupDateMillis)
                    .atZone(ZoneId.systemDefault())
                    .toLocalTime();
            checkupDateMillis = pickedDate.atTime(currentTime)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli();
            updateDateLabel();
        });
        picker.show(getSupportFragmentManager(), "OPD_CHECKUP_DATE_PICKER");
    }

    private static String trimmedText(TextInputEditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    private void saveCheckup() {
        FragmentOpdCheckupFormBinding c = binding.content;
        long now = System.currentTimeMillis();
        OpdCheckupEntity entity = new OpdCheckupEntity(
                existingCheckup != null ? existingCheckup.id : 0L,
                patientId,
                checkupNumber,
                checkupDateMillis,
                trimmedText(c.etBp),
                trimmedText(c.etRbs),
                trimmedText(c.etPr),
                trimmedText(c.etSpo2),
                trimmedText(c.etRr),
                trimmedText(c.etWeight),
                trimmedText(c.etTemp),
                trimmedText(c.etBuild),
                trimmedText(c.etAppearance),
                c.chipPallor.isChecked(),
                c.chipIcterus.isChecked(),
                c.chipCyanosis.isChecked(),
                c.chipClubbing.isChecked(),
                c.chipOedema.isChecked(),
                trimmedText(c.etPicdoNotes),
                trimmedText(c.etCns),
                trimmedText(c.etCvs),
                trimmedText(c.etChest),
                trimmedText(c.etPerAbdomen),
                trimmedText(c.etLocalExamination),
                trimmedText(c.etDiagnosis),
                trimmedText(c.etSpecialRemarks),
                trimmedText(c.etDrugsGiven),
                trimmedText(c.etBloodReport),
                existingCheckup != null ? existingCheckup.createdAt : now,
                now
        );

        if (existingCheckup != null) {
            dbHelper.updateCheckup(entity);
            Toast.makeText(this, "Checkup #" + checkupNumber + " updated", Toast.LENGTH_SHORT).show();
        } else {
            dbHelper.insertCheckup(entity);
            Toast.makeText(this, "Checkup #" + checkupNumber + " saved", Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
