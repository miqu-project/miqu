package com.miqu.android.doctor.ui.more;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.miqu.android.doctor.R;
import com.miqu.android.doctor.ui.about.AboutActivity;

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

        View drawerAbout = view.findViewById(R.id.drawer_about);
        if (drawerAbout != null) {
            drawerAbout.setOnClickListener(v -> startActivity(new Intent(requireContext(), AboutActivity.class)));
        }

        View drawerExit = view.findViewById(R.id.drawer_exit);
        if (drawerExit != null) {
            drawerExit.setOnClickListener(v -> requireActivity().finishAffinity());
        }
    }
}
