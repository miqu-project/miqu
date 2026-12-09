package com.anis.android.watch.history;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.viewpager2.adapter.FragmentStateAdapter;

public class HistoryPagerAdapter extends FragmentStateAdapter {

    public HistoryPagerAdapter(@NonNull FragmentActivity fragmentActivity) {
        super(fragmentActivity);
    }

    @NonNull
    @Override
    public Fragment createFragment(int position) {
        switch (position) {
            case 0:
                return new WatchHistoryFragment();
            case 1:
                return new SearchHistoryFragment();
            default:
                return new WatchHistoryFragment();
        }
    }

    @Override
    public int getItemCount() {
        return 2;
    }
}
