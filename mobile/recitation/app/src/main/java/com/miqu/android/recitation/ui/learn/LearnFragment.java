package com.miqu.android.recitation.ui.learn;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.miqu.android.recitation.databinding.FragmentLearnBinding;
import com.miqu.android.recitation.ui.lexicon.RootsActivity;

public class LearnFragment extends Fragment {

    private FragmentLearnBinding binding;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentLearnBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.cardLearnRoots.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), RootsActivity.class)));

        binding.cardLearnGrammar.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), GrammarActivity.class)));

        binding.cardLearnWords.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), WordsActivity.class)));

        binding.cardLearnMemorise.setOnClickListener(v ->
                MemoriseBottomSheet.show(requireContext()));

        binding.cardLearnMushafs.setOnClickListener(v ->
                MushafsBottomSheet.show(requireContext()));
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
