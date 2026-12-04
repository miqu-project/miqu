package com.miqu.android.doctor.ui.opd

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.miqu.android.doctor.data.OpdCheckupEntity
import com.miqu.android.doctor.data.OpdDatabaseHelper
import com.miqu.android.doctor.data.OpdPatientEntity
import com.miqu.android.doctor.databinding.ActivityOpdPatientDetailBinding

class OpdPatientDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityOpdPatientDetailBinding
    private lateinit var dbHelper: OpdDatabaseHelper
    private lateinit var checkupsAdapter: OpdCheckupsAdapter
    private var patientId: Long = -1L

    companion object {
        private const val EXTRA_PATIENT_ID = "extra_patient_id"

        fun start(context: Context, patientId: Long) {
            val intent = Intent(context, OpdPatientDetailActivity::class.java).apply {
                putExtra(EXTRA_PATIENT_ID, patientId)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivityOpdPatientDetailBinding.inflate(layoutInflater)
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
        if (patientId <= 0L) {
            finish()
            return
        }

        checkupsAdapter = OpdCheckupsAdapter(
            onEditClicked = { checkup ->
                OpdCheckupFormActivity.startEdit(this, patientId, checkup.id)
            },
            onDeleteClicked = { checkup ->
                confirmDeleteCheckup(checkup)
            }
        )

        binding.content.rvCheckups.layoutManager = LinearLayoutManager(this)
        binding.content.rvCheckups.adapter = checkupsAdapter

        binding.content.btnEditPatient.setOnClickListener {
            OpdPatientFormActivity.startEdit(this, patientId)
        }

        binding.content.btnDeletePatient.setOnClickListener {
            confirmDeletePatient()
        }

        binding.content.fabAddCheckup.setOnClickListener {
            OpdCheckupFormActivity.startNew(this, patientId)
        }

        loadData()
    }

    override fun onResume() {
        super.onResume()
        if (patientId > 0L) {
            loadData()
        }
    }

    private fun loadData() {
        val patient = dbHelper.getPatientById(patientId)
        if (patient == null) {
            finish()
            return
        }
        bindPatient(patient)

        val checkups = dbHelper.getCheckupsForPatient(patientId)
        checkupsAdapter.submitList(checkups)
        binding.content.tvCheckupsCountBadge.text =
            if (checkups.size == 1) "1 Checkup" else "${checkups.size} Checkups"
        binding.content.tvEmptyCheckups.visibility =
            if (checkups.isEmpty()) View.VISIBLE else View.GONE

        val nextNumber = dbHelper.getNextCheckupNumber(patientId)
        binding.content.fabAddCheckup.text = "Add Checkup #$nextNumber"
    }

    private fun bindPatient(p: OpdPatientEntity) {
        val c = binding.content
        binding.toolbar.title = p.name
        c.tvDetailName.text = p.name

        val metaParts = buildList {
            if (p.age.isNotBlank()) add("${p.age} yrs")
            if (p.gender.isNotBlank()) add(p.gender)
            if (p.regNo.isNotBlank()) add("Reg: ${p.regNo}")
            if (p.phone.isNotBlank()) add(p.phone)
        }
        c.tvDetailMeta.text = metaParts.joinToString(" • ")
        c.tvDetailMeta.visibility = if (metaParts.isEmpty()) View.GONE else View.VISIBLE

        if (p.address.isNotBlank()) {
            c.tvDetailAddress.text = "Address: ${p.address}"
            c.tvDetailAddress.visibility = View.VISIBLE
        } else {
            c.tvDetailAddress.visibility = View.GONE
        }

        val historyLines = buildList {
            if (p.chiefComplaints.isNotBlank()) add("Chief Complaints: ${p.chiefComplaints}")
            if (p.hpi.isNotBlank()) add("HPI: ${p.hpi}")
            if (p.pastHistory.isNotBlank()) add("Past Illness: ${p.pastHistory}")
            if (p.drugHistory.isNotBlank()) add("Drug History: ${p.drugHistory}")
            if (p.allergicHistory.isNotBlank()) add("Allergic History: ${p.allergicHistory}")
            if (p.medicineHistory.isNotBlank()) add("Medicine History: ${p.medicineHistory}")
        }

        if (historyLines.isNotEmpty()) {
            c.dividerHistory.visibility = View.VISIBLE
            c.tvDetailHistory.visibility = View.VISIBLE
            c.tvDetailHistory.text = historyLines.joinToString("\n\n")
        } else {
            c.dividerHistory.visibility = View.GONE
            c.tvDetailHistory.visibility = View.GONE
        }
    }

    private fun confirmDeletePatient() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete Patient Record")
            .setMessage("Delete this patient and all their serialized checkups? This cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                dbHelper.deletePatient(patientId)
                Toast.makeText(this, "Patient deleted", Toast.LENGTH_SHORT).show()
                finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDeleteCheckup(checkup: OpdCheckupEntity) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete Checkup #${checkup.checkupNumber}")
            .setMessage("Remove this checkup from the monitor?")
            .setPositiveButton("Delete") { _, _ ->
                dbHelper.deleteCheckup(checkup.id, patientId)
                Toast.makeText(this, "Checkup deleted", Toast.LENGTH_SHORT).show()
                loadData()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
