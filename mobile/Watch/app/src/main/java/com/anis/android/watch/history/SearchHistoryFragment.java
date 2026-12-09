package com.anis.android.watch.history;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.anis.android.watch.R;

import org.json.JSONArray;
import org.json.JSONObject;

public class SearchHistoryFragment extends Fragment {

    private HistoryManager historyManager;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_search_history, container, false);

        historyManager = new HistoryManager(requireContext());
        loadSearchHistory(view);
        return view;
    }

    private void loadSearchHistory(View view) {
        JSONArray historyArray = historyManager.getSearchHistory();
        TextView historyTv = view.findViewById(R.id.searchHistoryTextView);

        if (historyArray.length() == 0) {
            historyTv.setText("No search history found.");
            return;
        }

        StringBuilder sb = new StringBuilder();

        for (int i = 0; i < historyArray.length(); i++) {
            JSONObject item = historyArray.optJSONObject(i);
            if (item != null) {
                String query = item.optString("query");
                sb.append(query);
                if (i < historyArray.length() - 1) {
                    sb.append(", ");
                }
            }
        }

        historyTv.setText(sb.toString());
    }
}
