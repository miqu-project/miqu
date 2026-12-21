package com.anis.android.watch.history;

import static android.app.Activity.RESULT_OK;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.anis.android.watch.R;
import com.anis.android.watch.home.activity.MainActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class WatchHistoryFragment extends Fragment {

    private HistoryManager historyManager;
    private WatchHistoryAdapter adapter;
    private View emptyStateView;
    private RecyclerView recyclerView;


    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_watch_history, container, false);
        recyclerView = view.findViewById(R.id.recycler_watch_history);
        emptyStateView = view.findViewById(R.id.empty_watch_history);

        historyManager = new HistoryManager(requireContext());
        adapter = new WatchHistoryAdapter();

        recyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));
        adapter.setOnItemClickListener(item -> {
            Intent resultIntent = new Intent();
            resultIntent.putExtra("video_id", item.videoId);
            resultIntent.putExtra("title", item.title);
            resultIntent.putExtra("thumbnail_url", item.thumbnailUrl);
            resultIntent.putExtra("channel_name", item.channelName);
            resultIntent.putExtra("channel_thumb", item.channelThumb);
            resultIntent.putExtra("duration", item.duration);
            resultIntent.putExtra("views", item.views);
            resultIntent.putExtra("is_reel", item.isReel);
            requireActivity().setResult(RESULT_OK, resultIntent);
            requireActivity().finish(); // close HistoryActivity
        });

        recyclerView.setAdapter(adapter);

        loadWatchHistory();
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (historyManager != null && adapter != null) {
            loadWatchHistory();
        }
    }

    private void loadWatchHistory() {
        JSONArray historyArray = historyManager.getWatchHistory();
        List<WatchHistoryItem> list = new ArrayList<>();

        for (int i = 0; i < historyArray.length(); i++) {
            JSONObject obj = historyArray.optJSONObject(i);
            if (obj != null) {
                WatchHistoryItem item = new WatchHistoryItem();
                item.videoId = obj.optString("videoId");
                item.title = obj.optString("title");
                item.thumbnailUrl = obj.optString("thumbnailUrl");
                item.channelName = obj.optString("channelName");
                item.channelThumb = obj.optString("channelThumb");
                item.duration = obj.optString("duration");
                item.views = obj.optString("views");
                item.isReel = obj.optBoolean("isReel", false);
                item.timestamp = obj.optLong("timestamp");
                list.add(item);
            }
        }

        adapter.setItems(list);
        boolean isEmpty = list.isEmpty();
        if (emptyStateView != null) {
            emptyStateView.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        }
        if (recyclerView != null) {
            recyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        }
    }
}
