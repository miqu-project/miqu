package com.miqu.android.recitation.ui.more;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.miqu.android.recitation.databinding.BottomSheetSourcesBinding;

public class AttributionsBottomSheetFragment extends BottomSheetDialogFragment {

    public static final String TAG = "AttributionsBottomSheet";

    private BottomSheetSourcesBinding binding;

    public static AttributionsBottomSheetFragment newInstance() {
        return new AttributionsBottomSheetFragment();
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = BottomSheetSourcesBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        binding.btnSourcesClose.setOnClickListener(v -> dismiss());
        binding.btnLinkCorpus.setOnClickListener(v -> openUrl("http://corpus.quran.com"));
        binding.btnLinkTanzil.setOnClickListener(v -> openUrl("http://tanzil.info"));
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
