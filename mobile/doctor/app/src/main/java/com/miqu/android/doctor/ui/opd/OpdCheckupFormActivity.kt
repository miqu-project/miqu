package com.miqu.android.doctor.ui.opd

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.android.material.datepicker.MaterialDatePicker
import com.miqu.android.doctor.data.OpdCheckupEntity
import com.miqu.android.doctor.data.OpdDatabaseHelper
import com.miqu.android.doctor.databinding.ActivityOpdCheckupFormBinding
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

class OpdCheckupFormActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOpdCheckupFormBinding
    private lateinit var dbHelper: OpdDatabaseHelper
    private var patientId: Long = -1L
    private var checkupId: Long = -1L
    private var existingCheckup: OpdCheckupEntity? = null
    private var checkupNumber: Int = 1
    private var checkupDateMillis: Long = System.currentTimeMillis()

    private val dateFormatter = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())

    companion object {
        private const val EXTRA_PATIENT_ID = "extra_patient_id"
        private const val EXTRA_CHECKUP_ID = "extra_checkup_id"

        fun startNew(context: Context, patientId: Long) {
            val intent = Intent(context, OpdCheckupFormActivity::class.java).apply {
                putExtra(EXTRA_PATIENT_ID, patientId)
            }
            context.startActivity(intent)
        }

        fun startEdit(context: Context, patientId: Long, checkupId: Long) {
            val intent = Intent(context, OpdCheckupFormActivity::class.java).apply {
                putExtra(EXTRA_PATIENT_ID, patientId)
                putExtra(EXTRA_CHECKUP_ID, checkupId)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityOpdCheckupFormBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { _, insets ->
            val statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars())
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            binding.appBarLayout.updatePadding(top = statusBars.top)
            binding.content.root.updatePadding(bottom = navBars.bottom)
            insets
        }

        binding.toolbar.setNavigationOnClickListener { finish() }

        dbHelper = OpdDatabaseHelper.getInstance(this)
        patientId = intent.getLongExtra(EXTRA_PATIENT_ID, -1L)
        checkupId = intent.getLongExtra(EXTRA_CHECKUP_ID, -1L)

        if (patientId <= 0L) {
            finish()
            return
        }

        if (checkupId > 0L) {
            existingCheckup = dbHelper.getCheckupById(checkupId)
            existingCheckup?.let { c ->
                checkupNumber = c.checkupNumber
                checkupDateMillis = c.checkupDate
                populateFields(c)
                binding.toolbar.title = "Edit Checkup #$checkupNumber"
            }
        } else {
            checkupNumber = dbHelper.getNextCheckupNumber(patientId)
            binding.toolbar.title = "New Checkup #$checkupNumber"
        }

        binding.content.tvCheckupSerialBadge.text = "Checkup #$checkupNumber"
        updateDateLabel()

        binding.content.btnPickCheckupDate.setOnClickListener { pickDate() }
        binding.content.btnSaveCheckup.setOnClickListener { saveCheckup() }
    }

    private fun populateFields(ch: OpdCheckupEntity) {
        val c = binding.content
        c.etBp.setText(ch.bp)
        c.etPr.setText(ch.pr)
        c.etSpo2.setText(ch.spo2)
        c.etRr.setText(ch.rr)
        c.etWeight.setText(ch.weight)
        c.etTemp.setText(ch.temp)
        c.etBuild.setText(ch.build)
        c.etAppearance.setText(ch.appearance)

        c.chipPallor.isChecked = ch.pallor
        c.chipIcterus.isChecked = ch.icterus
        c.chipCyanosis.isChecked = ch.cyanosis
        c.chipClubbing.isChecked = ch.clubbingDeformity
        c.chipOedema.isChecked = ch.oedema
        c.etPicdoNotes.setText(ch.picdoNotes)

        c.etCns.setText(ch.cns)
        c.etCvs.setText(ch.cvs)
        c.etChest.setText(ch.chest)
        c.etPerAbdomen.setText(ch.perAbdomen)

        c.etLocalExamination.setText(ch.localExamination)
        c.etDiagnosis.setText(ch.diagnosis)
        c.etDrugsGiven.setText(ch.drugsGiven)
        c.etSpecialRemarks.setText(ch.specialRemarks)
    }

    private fun updateDateLabel() {
        binding.content.btnPickCheckupDate.text = dateFormatter.format(Date(checkupDateMillis))
    }

    private fun pickDate() {
        val currentLocal = Instant.ofEpochMilli(checkupDateMillis)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
        val utcSelection = currentLocal.atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()

        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText("Select Checkup Date")
            .setSelection(utcSelection)
            .build()

        picker.addOnPositiveButtonClickListener { millis ->
            val pickedDate: LocalDate = Instant.ofEpochMilli(millis)
                .atZone(ZoneId.of("UTC"))
                .toLocalDate()
            val currentTime = Instant.ofEpochMilli(checkupDateMillis)
                .atZone(ZoneId.systemDefault())
                .toLocalTime()
            checkupDateMillis = pickedDate.atTime(currentTime)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
            updateDateLabel()
        }
        picker.show(supportFragmentManager, "OPD_CHECKUP_DATE_PICKER")
    }

    private fun saveCheckup() {
        val c = binding.content
        val entity = OpdCheckupEntity(
            id = existingCheckup?.id ?: 0L,
            patientId = patientId,
            checkupNumber = checkupNumber,
            checkupDate = checkupDateMillis,
            bp = c.etBp.text?.toString()?.trim().orEmpty(),
            pr = c.etPr.text?.toString()?.trim().orEmpty(),
            spo2 = c.etSpo2.text?.toString()?.trim().orEmpty(),
            rr = c.etRr.text?.toString()?.trim().orEmpty(),
            weight = c.etWeight.text?.toString()?.trim().orEmpty(),
            temp = c.etTemp.text?.toString()?.trim().orEmpty(),
            build = c.etBuild.text?.toString()?.trim().orEmpty(),
            appearance = c.etAppearance.text?.toString()?.trim().orEmpty(),
            pallor = c.chipPallor.isChecked,
            icterus = c.chipIcterus.isChecked,
            cyanosis = c.chipCyanosis.isChecked,
            clubbingDeformity = c.chipClubbing.isChecked,
            oedema = c.chipOedema.isChecked,
            picdoNotes = c.etPicdoNotes.text?.toString()?.trim().orEmpty(),
            cns = c.etCns.text?.toString()?.trim().orEmpty(),
            cvs = c.etCvs.text?.toString()?.trim().orEmpty(),
            chest = c.etChest.text?.toString()?.trim().orEmpty(),
            perAbdomen = c.etPerAbdomen.text?.toString()?.trim().orEmpty(),
            localExamination = c.etLocalExamination.text?.toString()?.trim().orEmpty(),
            diagnosis = c.etDiagnosis.text?.toString()?.trim().orEmpty(),
            specialRemarks = c.etSpecialRemarks.text?.toString()?.trim().orEmpty(),
            drugsGiven = c.etDrugsGiven.text?.toString()?.trim().orEmpty(),
            createdAt = existingCheckup?.createdAt ?: System.currentTimeMillis()
        )

        if (existingCheckup != null) {
            dbHelper.updateCheckup(entity)
            Toast.makeText(this, "Checkup #$checkupNumber updated", Toast.LENGTH_SHORT).show()
        } else {
            dbHelper.insertCheckup(entity)
            Toast.makeText(this, "Checkup #$checkupNumber saved", Toast.LENGTH_SHORT).show()
        }
        finish()
    }
}
