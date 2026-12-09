package com.miqu.android.doctor.ui.hub;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;

import com.miqu.android.doctor.R;
import com.miqu.android.doctor.databinding.FragmentCalculatorHubBinding;

public class CalculatorHubFragment extends Fragment {

    private FragmentCalculatorHubBinding binding;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentCalculatorHubBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.cardPregnancy.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_hub_to_pregnancy));

        binding.cardRabies.setOnClickListener(v ->
                NavHostFragment.findNavController(this).navigate(R.id.action_hub_to_rabies));
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
