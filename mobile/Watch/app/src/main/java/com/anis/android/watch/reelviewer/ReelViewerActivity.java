package com.anis.android.watch.reelviewer;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.SparseArray;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.anis.android.watch.R;
import com.anis.android.watch.history.HistoryManager;
import com.anis.android.watch.home.homeutils.HomeFeedCache;
import com.anis.android.watch.home.model.MediaItem;
import com.anis.android.watch.pipes.PipeRegistry;

import org.json.JSONObject;

import java.util.ArrayList;

public class ReelViewerActivity extends AppCompatActivity {

    private ArrayList<MediaItem> reelList;
    private int clickedPosition;
    private ViewPager2 viewPager;
    private int previousPosition = -1;
    private WebViewPool webViewPool;
    private boolean useExoPlayer = false;
    private String apiKey;
    private String innerTubeContextJson;
    private SparseArray<ReelFragment> fragmentMap = new SparseArray<>();
    private SharedPreferences prefs;
    private int lastRecordedHistoryPosition = -1;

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

        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        useExoPlayer = PipeRegistry.resolveMode(prefs).usesNativePlayer();

        apiKey = getIntent().getStringExtra("api_key");
        if (apiKey == null || apiKey.isEmpty()) {
            apiKey = HomeFeedCache.getInnerTubeApiKey();
        }
        innerTubeContextJson = getIntent().getStringExtra("inner_tube_context");
        if (innerTubeContextJson == null || innerTubeContextJson.isEmpty()) {
            JSONObject cachedCtx = HomeFeedCache.getInnerTubeContext();
            if (cachedCtx != null) {
                innerTubeContextJson = cachedCtx.toString();
            }
        }

        if (!useExoPlayer) {
            webViewPool = new WebViewPool(this, 3); // max 3 pooled WebViews
        }

        reelList = getIntent().getParcelableArrayListExtra("reel_list");
        clickedPosition = getIntent().getIntExtra("clicked_position", 0);

        viewPager = findViewById(R.id.viewPager);
        viewPager.setOrientation(ViewPager2.ORIENTATION_VERTICAL);
        viewPager.setOffscreenPageLimit(useExoPlayer ? 1 : 2);

        if (reelList != null && !reelList.isEmpty()) {
            setupViewPager();
            viewPager.setCurrentItem(clickedPosition, false);
            recordWatchHistory(clickedPosition);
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
                MediaItem item = reelList.get(position);
                ReelFragment fragment = ReelFragment.newInstance(
                        item.id,
                        item.title,
                        item.channelName,
                        item.views,
                        item.thumbnailUrl,
                        item.channelThumbnail,
                        item.duration,
                        useExoPlayer,
                        apiKey,
                        innerTubeContextJson
                );
                if (webViewPool != null) {
                    fragment.setWebViewPool(webViewPool);
                }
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

        previousPosition = position;
        recordWatchHistory(position);
    }

    private void recordWatchHistory(int position) {
        if (prefs != null && !prefs.getBoolean("pref_watch_history", true)) return;
        if (reelList == null || position < 0 || position >= reelList.size()) return;
        if (position == lastRecordedHistoryPosition) return;
        MediaItem item = reelList.get(position);
        if (item == null || item.id == null || item.id.trim().isEmpty()) return;
        lastRecordedHistoryPosition = position;
        new HistoryManager(this).saveWatchHistory(
                item.id,
                item.title,
                item.thumbnailUrl,
                item.channelName,
                item.channelThumbnail,
                item.duration,
                item.views,
                true
        );
    }

    private ReelFragment getFragment(int position) {
        return fragmentMap.get(position);
    }

    @Override
    protected void onDestroy() {
        if (webViewPool != null) {
            webViewPool.releaseAll();
        }
        super.onDestroy();
    }
}
