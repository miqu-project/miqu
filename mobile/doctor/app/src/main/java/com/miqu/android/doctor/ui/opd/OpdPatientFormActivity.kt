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
import com.miqu.android.doctor.R
import com.miqu.android.doctor.data.OpdDatabaseHelper
import com.miqu.android.doctor.data.OpdPatientEntity
import com.miqu.android.doctor.databinding.ActivityOpdPatientFormBinding

class OpdPatientFormActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOpdPatientFormBinding
    private lateinit var dbHelper: OpdDatabaseHelper
    private var editingPatientId: Long = -1L
    private var existingPatient: OpdPatientEntity? = null

    companion object {
        private const val EXTRA_PATIENT_ID = "extra_patient_id"

        fun startNew(context: Context) {
            context.startActivity(Intent(context, OpdPatientFormActivity::class.java))
        }

        fun startEdit(context: Context, patientId: Long) {
            val intent = Intent(context, OpdPatientFormActivity::class.java).apply {
                putExtra(EXTRA_PATIENT_ID, patientId)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityOpdPatientFormBinding.inflate(layoutInflater)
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
        editingPatientId = intent.getLongExtra(EXTRA_PATIENT_ID, -1L)

        if (editingPatientId > 0) {
            binding.toolbar.title = "Edit Patient"
            existingPatient = dbHelper.getPatientById(editingPatientId)
            existingPatient?.let { populateFields(it) }
        } else {
            binding.toolbar.title = "New OPD Patient"
        }

        binding.content.btnSavePatient.setOnClickListener { savePatient() }
    }

    private fun populateFields(p: OpdPatientEntity) {
        val c = binding.content
        c.etName.setText(p.name)
        c.etRegNo.setText(p.regNo)
        c.etAge.setText(p.age)
        when (p.gender.lowercase()) {
            "male" -> c.toggleGender.check(R.id.btnGenderMale)
            "female" -> c.toggleGender.check(R.id.btnGenderFemale)
            "other" -> c.toggleGender.check(R.id.btnGenderOther)
        }
        c.etPhone.setText(p.phone)
        c.etAddress.setText(p.address)
        c.etChiefComplaints.setText(p.chiefComplaints)
        c.etHpi.setText(p.hpi)
        c.etPastHistory.setText(p.pastHistory)
        c.etDrugHistory.setText(p.drugHistory)
        c.etAllergicHistory.setText(p.allergicHistory)
        c.etMedicineHistory.setText(p.medicineHistory)
    }

    private fun selectedGender(): String {
        return when (binding.content.toggleGender.checkedButtonId) {
            R.id.btnGenderMale -> "Male"
            R.id.btnGenderFemale -> "Female"
            R.id.btnGenderOther -> "Other"
            else -> ""
        }
    }

    private fun savePatient() {
        val c = binding.content
        val name = c.etName.text?.toString()?.trim().orEmpty()
        if (name.isEmpty()) {
            c.tilName.error = "Patient name is required"
            c.etName.requestFocus()
            return
        }
        c.tilName.error = null

        val entity = OpdPatientEntity(
            id = existingPatient?.id ?: 0L,
            regNo = c.etRegNo.text?.toString()?.trim().orEmpty(),
            name = name,
            age = c.etAge.text?.toString()?.trim().orEmpty(),
            gender = selectedGender(),
            phone = c.etPhone.text?.toString()?.trim().orEmpty(),
            address = c.etAddress.text?.toString()?.trim().orEmpty(),
            chiefComplaints = c.etChiefComplaints.text?.toString()?.trim().orEmpty(),
            hpi = c.etHpi.text?.toString()?.trim().orEmpty(),
            pastHistory = c.etPastHistory.text?.toString()?.trim().orEmpty(),
            drugHistory = c.etDrugHistory.text?.toString()?.trim().orEmpty(),
            allergicHistory = c.etAllergicHistory.text?.toString()?.trim().orEmpty(),
            medicineHistory = c.etMedicineHistory.text?.toString()?.trim().orEmpty(),
            createdAt = existingPatient?.createdAt ?: System.currentTimeMillis()
        )

        if (existingPatient != null) {
            dbHelper.updatePatient(entity)
            Toast.makeText(this, "Patient record updated", Toast.LENGTH_SHORT).show()
            finish()
        } else {
            val newId = dbHelper.insertPatient(entity)
            if (newId > 0) {
                Toast.makeText(this, "Patient saved", Toast.LENGTH_SHORT).show()
                OpdPatientDetailActivity.start(this, newId)
                finish()
            } else {
                Toast.makeText(this, "Failed to save patient", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
