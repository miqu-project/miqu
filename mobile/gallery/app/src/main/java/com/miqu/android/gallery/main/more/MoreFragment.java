package com.miqu.android.gallery.main.more;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.about.AboutActivity;
import com.miqu.android.gallery.settings.SettingsActivity;
import com.miqu.android.gallery.storage.StorageManagerActivity;

public class MoreFragment extends Fragment {

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_more, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        View scrollView = view.findViewById(R.id.more_scroll_view);
        if (scrollView != null) {
            final int appBarHeightPx = getResources().getDimensionPixelSize(R.dimen.main_app_bar_height);
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(scrollView, (v, insets) -> {
                androidx.core.graphics.Insets statusBars = insets.getInsets(
                        androidx.core.view.WindowInsetsCompat.Type.statusBars());
                v.setPadding(v.getPaddingLeft(), statusBars.top + appBarHeightPx, v.getPaddingRight(), v.getPaddingBottom());
                return insets;
            });
        }

        View settings = view.findViewById(R.id.settings);
        if (settings != null) {
            settings.setOnClickListener(v -> startActivity(new Intent(requireContext(), SettingsActivity.class)));
        }

        View about = view.findViewById(R.id.about);
        if (about != null) {
            about.setOnClickListener(v -> startActivity(new Intent(requireContext(), AboutActivity.class)));
        }

        View cleanUp = view.findViewById(R.id.clean_up);
        if (cleanUp != null) {
            cleanUp.setOnClickListener(v -> startActivity(new Intent(requireContext(), StorageManagerActivity.class)));
        }

        View exit = view.findViewById(R.id.exit);
        if (exit != null) {
            exit.setOnClickListener(v -> requireActivity().finishAndRemoveTask());
        }
    }
}
