package com.miqu.android.doctor.ui.opd

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.miqu.android.doctor.data.OpdPatientSummary
import com.miqu.android.doctor.databinding.ItemOpdPatientBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OpdPatientsAdapter(
    private val onPatientClicked: (OpdPatientSummary) -> Unit
) : RecyclerView.Adapter<OpdPatientsAdapter.PatientViewHolder>() {

    private var items: List<OpdPatientSummary> = emptyList()
    private val dateFormatter = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())

    fun submitList(newItems: List<OpdPatientSummary>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PatientViewHolder {
        val binding = ItemOpdPatientBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return PatientViewHolder(binding)
    }

    override fun onBindViewHolder(holder: PatientViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class PatientViewHolder(
        private val binding: ItemOpdPatientBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(summary: OpdPatientSummary) {
            val p = summary.patient
            binding.tvPatientName.text = p.name

            val checkupLabel = if (summary.checkupCount == 1) "1 Checkup" else "${summary.checkupCount} Checkups"
            binding.tvCheckupCount.text = checkupLabel

            val metaParts = buildList {
                if (p.age.isNotBlank()) add("${p.age} yrs")
                if (p.gender.isNotBlank()) add(p.gender)
                if (p.regNo.isNotBlank()) add("Reg: ${p.regNo}")
                if (p.phone.isNotBlank()) add(p.phone)
            }
            binding.tvPatientMeta.text = metaParts.joinToString(" • ")
            binding.tvPatientMeta.visibility = if (metaParts.isEmpty()) View.GONE else View.VISIBLE

            if (p.chiefComplaints.isNotBlank()) {
                binding.tvChiefComplaint.text = "C/C: ${p.chiefComplaints}"
                binding.tvChiefComplaint.visibility = View.VISIBLE
            } else {
                binding.tvChiefComplaint.visibility = View.GONE
            }

            val dxParts = buildList {
                if (summary.lastDiagnosis.isNotBlank()) add("Dx: ${summary.lastDiagnosis}")
                if (summary.lastCheckupAt != null) add(dateFormatter.format(Date(summary.lastCheckupAt)))
            }
            if (dxParts.isNotEmpty()) {
                binding.tvLastDiagnosis.text = dxParts.joinToString(" • ")
                binding.tvLastDiagnosis.visibility = View.VISIBLE
            } else {
                binding.tvLastDiagnosis.visibility = View.GONE
            }

            binding.root.setOnClickListener { onPatientClicked(summary) }
        }
    }
}
