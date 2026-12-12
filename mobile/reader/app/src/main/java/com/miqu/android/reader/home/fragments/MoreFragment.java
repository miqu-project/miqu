package com.miqu.android.reader.home.fragments;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.miqu.android.reader.R;
import com.miqu.android.reader.about.AboutActivity;
import com.miqu.android.reader.home.activity.HomeActivity;
import com.miqu.android.reader.settings.SettingsActivity;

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

        TextView versionText = view.findViewById(R.id.drawer_app_version);
        if (versionText != null) {
            try {
                String versionName = requireContext().getPackageManager()
                        .getPackageInfo(requireContext().getPackageName(), 0).versionName;
                if (versionName != null && !versionName.isEmpty()) {
                    versionText.setText("Version " + versionName);
                }
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }

        View drawerSettings = view.findViewById(R.id.drawer_settings);
        if (drawerSettings != null) {
            drawerSettings.setOnClickListener(v -> startActivity(new Intent(requireContext(), SettingsActivity.class)));
        }

        View drawerClearHistory = view.findViewById(R.id.drawer_clear_history);
        if (drawerClearHistory != null) {
            drawerClearHistory.setOnClickListener(v -> {
                if (getActivity() instanceof HomeActivity) {
                    ((HomeActivity) getActivity()).requestClearHistory();
                }
            });
        }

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
