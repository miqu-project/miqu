package com.anis.android.watch.reelviewer;

import android.os.Bundle;
import android.util.SparseArray;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.anis.android.watch.R;
import com.anis.android.watch.home.model.MediaItem;

import java.util.ArrayList;

public class ReelViewerActivity extends AppCompatActivity {

    private ArrayList<MediaItem> reelList;
    private int clickedPosition;
    private ViewPager2 viewPager;
    private int previousPosition = -1;
    private WebViewPool webViewPool;
    private SparseArray<ReelFragment> fragmentMap = new SparseArray<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_reel_viewer);

        WindowInsetsControllerCompat controller =
                new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);
        controller.hide(WindowInsetsCompat.Type.systemBars());

        webViewPool = new WebViewPool(this, 3); // max 3 pooled WebViews

        reelList = getIntent().getParcelableArrayListExtra("reel_list");
        clickedPosition = getIntent().getIntExtra("clicked_position", 0);

        viewPager = findViewById(R.id.viewPager);
        viewPager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
        viewPager.setOffscreenPageLimit(2);

        if (reelList != null && !reelList.isEmpty()) {
            setupViewPager();
            viewPager.setCurrentItem(clickedPosition, false);
        }
    }

    private void setupViewPager() {
        FragmentStateAdapter adapter = new FragmentStateAdapter(this) {
            @Override
            public int getItemCount() {
                return reelList.size();
            }

            @NonNull
            @Override
            public Fragment createFragment(int position) {
                ReelFragment fragment = ReelFragment.newInstance(reelList.get(position).id);
                fragment.setWebViewPool(webViewPool);
                fragmentMap.put(position, fragment);
                return fragment;
            }
        };
        viewPager.setAdapter(adapter);

        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                handlePageChange(position);
            }
        });
    }

    private void handlePageChange(int position) {
        if (previousPosition != -1) {
            ReelFragment prevFragment = getFragment(previousPosition);
            if (prevFragment != null) prevFragment.setVisibleToUser(false);
        }

        ReelFragment currentFragment = getFragment(position);
        if (currentFragment != null) currentFragment.setVisibleToUser(true);

        // Preload next 2 fragments
        preloadFragment(position + 1);
        preloadFragment(position + 2);

        previousPosition = position;
    }

    private void preloadFragment(int position) {
        if (position < 0 || position >= reelList.size()) return;
        ReelFragment fragment = getFragment(position);
        if (fragment != null && fragment.getView() == null) {
            getSupportFragmentManager()
                    .beginTransaction()
                    .add(R.id.viewPager, fragment)
                    .commitNowAllowingStateLoss();
        }
    }

    private ReelFragment getFragment(int position) {
        return fragmentMap.get(position);
    }

    @Override
    protected void onDestroy() {
        webViewPool.releaseAll();
        super.onDestroy();
    }
}
