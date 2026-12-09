package com.miqu.android.reader.home.adapters;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;

import com.miqu.android.reader.home.fragments.FilesFragment;
import com.miqu.android.reader.home.fragments.HistoryFragment;

public class HomePagerAdapter extends FragmentStateAdapter {

    private final Fragment[] fragments;

    public HomePagerAdapter(@NonNull FragmentActivity fragmentActivity) {
        super(fragmentActivity);
        fragments = new Fragment[] {
                new HistoryFragment(),
                new FilesFragment()
        };
    }

    @NonNull
    @Override
    public Fragment createFragment(int position) {
        return fragments[position];
    }

    public Fragment getFragment(int position) {
        return fragments[position];
    }

    @Override
    public int getItemCount() {
        return fragments.length;
    }
}
