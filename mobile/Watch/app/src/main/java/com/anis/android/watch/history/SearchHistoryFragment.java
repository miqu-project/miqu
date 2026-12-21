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
import com.google.android.flexbox.FlexboxLayout;
import com.google.android.material.chip.Chip;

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

    @Override
    public void onResume() {
        super.onResume();
        View view = getView();
        if (historyManager != null && view != null) {
            loadSearchHistory(view);
        }
    }

    private void loadSearchHistory(View view) {
        JSONArray historyArray = historyManager.getSearchHistory();
        TextView historyTv = view.findViewById(R.id.searchHistoryTextView);
        TextView countTv = view.findViewById(R.id.searchHistoryCount);
        FlexboxLayout chipsContainer = view.findViewById(R.id.searchHistoryChips);

        if (historyArray.length() == 0) {
            historyTv.setVisibility(View.VISIBLE);
            historyTv.setText("No search history found.");
            if (chipsContainer != null) chipsContainer.setVisibility(View.GONE);
            if (countTv != null) countTv.setVisibility(View.GONE);
            return;
        }

        if (chipsContainer != null) {
            chipsContainer.removeAllViews();
            int gap = Math.round(6 * getResources().getDisplayMetrics().density);
            int added = 0;
            for (int i = 0; i < historyArray.length(); i++) {
                JSONObject item = historyArray.optJSONObject(i);
                if (item == null) continue;
                String query = item.optString("query", "").trim();
                if (query.isEmpty()) continue;

                Chip chip = new Chip(requireContext());
                chip.setText(query);
                chip.setChipIconResource(R.drawable.ic_search);
                chip.setChipIconVisible(true);
                chip.setCheckable(false);
                chip.setClickable(false);
                FlexboxLayout.LayoutParams lp = new FlexboxLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, gap, gap);
                chip.setLayoutParams(lp);
                chipsContainer.addView(chip);
                added++;
            }
            if (added > 0) {
                chipsContainer.setVisibility(View.VISIBLE);
                historyTv.setVisibility(View.GONE);
                if (countTv != null) {
                    countTv.setVisibility(View.VISIBLE);
                    countTv.setText(added + (added == 1 ? " query" : " queries"));
                }
                return;
            }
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
        historyTv.setVisibility(View.VISIBLE);
        historyTv.setText(sb.toString());
    }
}
