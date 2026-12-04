package com.miqu.android.doctor.ui.opd

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.miqu.android.doctor.data.OpdCheckupEntity
import com.miqu.android.doctor.databinding.ItemOpdCheckupBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OpdCheckupsAdapter(
    private val onEditClicked: (OpdCheckupEntity) -> Unit,
    private val onDeleteClicked: (OpdCheckupEntity) -> Unit
) : RecyclerView.Adapter<OpdCheckupsAdapter.CheckupViewHolder>() {

    private var items: List<OpdCheckupEntity> = emptyList()
    private val dateTimeFormatter = SimpleDateFormat("MMM dd, yyyy • hh:mm a", Locale.getDefault())

    fun submitList(newItems: List<OpdCheckupEntity>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CheckupViewHolder {
        val binding = ItemOpdCheckupBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return CheckupViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CheckupViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class CheckupViewHolder(
        private val binding: ItemOpdCheckupBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(c: OpdCheckupEntity) {
            binding.tvCheckupNumber.text = "Checkup #${c.checkupNumber}"
            binding.tvCheckupDate.text = dateTimeFormatter.format(Date(c.checkupDate))
            binding.tvCheckupBody.text = formatCheckupSummary(c)

            binding.root.setOnClickListener { onEditClicked(c) }
            binding.btnEditCheckup.setOnClickListener { onEditClicked(c) }
            binding.btnDeleteCheckup.setOnClickListener { onDeleteClicked(c) }
        }

        private fun formatCheckupSummary(c: OpdCheckupEntity): String {
            val lines = mutableListOf<String>()

            val genParts = buildList {
                if (c.bp.isNotBlank()) add("BP: ${c.bp}")
                if (c.pr.isNotBlank()) add("PR: ${c.pr}")
                if (c.spo2.isNotBlank()) add("SpO2: ${c.spo2}")
                if (c.rr.isNotBlank()) add("RR: ${c.rr}")
                if (c.temp.isNotBlank()) add("Temp: ${c.temp}")
                if (c.weight.isNotBlank()) add("Wt: ${c.weight}")
                if (c.build.isNotBlank()) add("Build: ${c.build}")
                if (c.appearance.isNotBlank()) add("Appearance: ${c.appearance}")
            }
            if (genParts.isNotEmpty()) {
                lines.add("General Exam: ${genParts.joinToString(" | ")}")
            }

            val picdo = c.picdoSummary()
            if (picdo.isNotBlank()) {
                lines.add("PICDO: $picdo")
            }

            val sysParts = buildList {
                if (c.cns.isNotBlank()) add("CNS: ${c.cns}")
                if (c.cvs.isNotBlank()) add("CVS: ${c.cvs}")
                if (c.chest.isNotBlank()) add("Chest: ${c.chest}")
                if (c.perAbdomen.isNotBlank()) add("P/A: ${c.perAbdomen}")
            }
            if (sysParts.isNotEmpty()) {
                lines.add("Systemic: ${sysParts.joinToString(" | ")}")
            }

            if (c.localExamination.isNotBlank()) lines.add("Local Exam: ${c.localExamination}")
            if (c.diagnosis.isNotBlank()) lines.add("Diagnosis: ${c.diagnosis}")
            if (c.drugsGiven.isNotBlank()) lines.add("Drugs Given: ${c.drugsGiven}")
            if (c.specialRemarks.isNotBlank()) lines.add("Remarks: ${c.specialRemarks}")

            return if (lines.isEmpty()) "No findings recorded" else lines.joinToString("\n")
        }
    }
}
