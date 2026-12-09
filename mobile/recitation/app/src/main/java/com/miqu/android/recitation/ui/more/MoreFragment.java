package com.miqu.android.recitation.ui.more;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.miqu.android.recitation.databinding.FragmentMoreBinding;
import com.miqu.android.recitation.ui.learn.GrammarActivity;
import com.miqu.android.recitation.ui.learn.WordsActivity;
import com.miqu.android.recitation.ui.lexicon.RootsActivity;
import com.miqu.android.recitation.ui.search.DeepSearchActivity;
import com.miqu.android.recitation.ui.settings.SettingsActivity;

public class MoreFragment extends Fragment {

    private FragmentMoreBinding binding;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentMoreBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.cardMoreDeepSearch.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), DeepSearchActivity.class)));

        binding.cardLearnRoots.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), RootsActivity.class)));

        binding.cardLearnWords.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), WordsActivity.class)));

        binding.cardLearnGrammar.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), GrammarActivity.class)));

        binding.cardMoreTestActivity.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), TestActivty.class)));

        binding.cardMoreSettings.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), SettingsActivity.class)));

        binding.cardMoreAbout.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), AboutActivity.class)));
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
