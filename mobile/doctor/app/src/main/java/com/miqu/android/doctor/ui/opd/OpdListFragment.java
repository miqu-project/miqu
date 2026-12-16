package com.miqu.android.doctor.ui.opd;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.miqu.android.doctor.data.OpdDatabaseHelper;
import com.miqu.android.doctor.data.OpdPatientSummary;
import com.miqu.android.doctor.databinding.FragmentOpdListBinding;

import java.util.List;

public class OpdListFragment extends Fragment {

    private FragmentOpdListBinding binding;
    private OpdDatabaseHelper dbHelper;
    private OpdPatientsAdapter adapter;
    private String currentQuery = "";

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentOpdListBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        dbHelper = OpdDatabaseHelper.getInstance(requireContext());
        adapter = new OpdPatientsAdapter(summary ->
                OpdPatientDetailActivity.start(requireContext(), summary.patient.id));

        binding.rvOpdPatients.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.rvOpdPatients.setAdapter(adapter);

        binding.fabNewPatient.setOnClickListener(v ->
                OpdPatientFormActivity.startNew(requireContext()));

        final int baseFabBottomMargin = ((ViewGroup.MarginLayoutParams) binding.fabNewPatient.getLayoutParams()).bottomMargin;
        final int baseRvBottomPadding = binding.rvOpdPatients.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(binding.getRoot(), (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            ViewGroup.MarginLayoutParams fabLp =
                    (ViewGroup.MarginLayoutParams) binding.fabNewPatient.getLayoutParams();
            fabLp.bottomMargin = baseFabBottomMargin + navBars.bottom;
            binding.fabNewPatient.setLayoutParams(fabLp);

            binding.rvOpdPatients.setPadding(
                    binding.rvOpdPatients.getPaddingLeft(),
                    binding.rvOpdPatients.getPaddingTop(),
                    binding.rvOpdPatients.getPaddingRight(),
                    baseRvBottomPadding + navBars.bottom);
            return insets;
        });

        binding.etSearchOpd.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                currentQuery = s != null ? s.toString() : "";
                loadPatients();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        loadPatients();
    }

    @Override
    public void onResume() {
        super.onResume();
        loadPatients();
    }

    private void loadPatients() {
        List<OpdPatientSummary> list = currentQuery.trim().isEmpty()
                ? dbHelper.getAllPatientSummaries()
                : dbHelper.searchPatientSummaries(currentQuery);
        adapter.submitList(list);

        if (list.isEmpty()) {
            binding.layoutEmptyOpd.setVisibility(View.VISIBLE);
            binding.tvEmptyOpd.setText(currentQuery.trim().isEmpty()
                    ? "No OPD patients yet.\nTap + New Patient to record a case."
                    : "No patients match \"" + currentQuery + "\"");
        } else {
            binding.layoutEmptyOpd.setVisibility(View.GONE);
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
