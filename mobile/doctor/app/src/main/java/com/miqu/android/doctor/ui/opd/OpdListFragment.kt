package com.miqu.android.doctor.ui.opd

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.miqu.android.doctor.data.OpdDatabaseHelper
import com.miqu.android.doctor.databinding.FragmentOpdListBinding

class OpdListFragment : Fragment() {

    private var _binding: FragmentOpdListBinding? = null
    private val binding get() = _binding!!

    private lateinit var dbHelper: OpdDatabaseHelper
    private lateinit var adapter: OpdPatientsAdapter
    private var currentQuery: String = ""

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentOpdListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        dbHelper = OpdDatabaseHelper.getInstance(requireContext())
        adapter = OpdPatientsAdapter { summary ->
            OpdPatientDetailActivity.start(requireContext(), summary.patient.id)
        }

        binding.rvOpdPatients.layoutManager = LinearLayoutManager(requireContext())
        binding.rvOpdPatients.adapter = adapter

        binding.fabNewPatient.setOnClickListener {
            OpdPatientFormActivity.startNew(requireContext())
        }

        binding.etSearchOpd.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                currentQuery = s?.toString().orEmpty()
                loadPatients()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        loadPatients()
    }

    override fun onResume() {
        super.onResume()
        loadPatients()
    }

    private fun loadPatients() {
        val list = if (currentQuery.isBlank()) {
            dbHelper.getAllPatientSummaries()
        } else {
            dbHelper.searchPatientSummaries(currentQuery)
        }
        adapter.submitList(list)

        if (list.isEmpty()) {
            binding.layoutEmptyOpd.visibility = View.VISIBLE
            binding.tvEmptyOpd.text = if (currentQuery.isBlank()) {
                "No OPD patients yet.\nTap + New Patient to record a case."
            } else {
                "No patients match \"$currentQuery\""
            }
        } else {
            binding.layoutEmptyOpd.visibility = View.GONE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
