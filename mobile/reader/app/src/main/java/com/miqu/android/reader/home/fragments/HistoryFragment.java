package com.miqu.android.reader.home.fragments;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.miqu.android.reader.R;
import com.miqu.android.reader.home.utils.HistoryManager;
import com.miqu.android.reader.home.dataclass.HistoryItem;
import com.miqu.android.reader.home.adapters.HistoryAdapter;
import com.miqu.android.reader.home.interfaces.HistoryFragmentController;
import com.miqu.android.reader.home.interfaces.SearchableFragment;
import com.miqu.android.reader.pdfreader.activity.PdfReaderActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;

import java.util.ArrayList;
import java.util.List;

public class HistoryFragment extends Fragment implements SearchableFragment, HistoryFragmentController {
    private RecyclerView historyRecyclerView;
    private TextView emptyTextView;
    private HistoryAdapter adapter;
    private RecyclerView.Adapter<RecyclerView.ViewHolder> headerAdapter;
    private SwipeRefreshLayout swipeRefreshLayout;

    private List<HistoryItem> fullHistoryList;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_history, container, false);

        historyRecyclerView = view.findViewById(R.id.historyRecyclerView);
        emptyTextView = view.findViewById(R.id.emptyTextView);
        swipeRefreshLayout = view.findViewById(R.id.swipe_refresh_layout);
        historyRecyclerView.setLayoutManager(new LinearLayoutManager(getContext()));

        View headerView = inflater.inflate(R.layout.header_history, historyRecyclerView, false);
        headerAdapter = new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                return new RecyclerView.ViewHolder(headerView) {};
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {}

            @Override
            public int getItemCount() {
                return 1;
            }
        };

        loadHistory();

        swipeRefreshLayout.setOnRefreshListener(new SwipeRefreshLayout.OnRefreshListener() {
            @Override
            public void onRefresh() {
              loadHistory();
            }
        });
        return view;
    }

    private void loadHistory() {
        fullHistoryList = HistoryManager.getHistory(requireContext()); // <- Save full list here

        setHistoryVisible(!fullHistoryList.isEmpty());
        if (!fullHistoryList.isEmpty()) {
            adapter = new HistoryAdapter(fullHistoryList, new HistoryAdapter.OnHistoryItemInteractionListener() {
                @Override
                public void onItemClick(HistoryItem item) {
                    // Open PDF
                    Intent intent = new Intent(requireContext(), PdfReaderActivity.class);
                    intent.putExtra("file_uri", Uri.parse(item.getFileUri()));
                    startActivity(intent);
                }

                @Override
                public void onOptionsClick(HistoryItem item, int position) {
                    showOptionsDialog(item, position);
                }
            });

            setHistoryAdapter(adapter);
        }

        swipeRefreshLayout.setRefreshing(false);
    }


    private void applyFilter(String query) {
        if (fullHistoryList == null || fullHistoryList.isEmpty()) return;

        List<HistoryItem> filteredList = new ArrayList<>();
        for (HistoryItem item : fullHistoryList) {
            if (item.getFileName().toLowerCase().contains(query.toLowerCase())) {
                filteredList.add(item);
            }
        }
        adapter = new HistoryAdapter(filteredList, new HistoryAdapter.OnHistoryItemInteractionListener() {
            public void onItemClick(HistoryItem item) {
                // Open PDF
                Intent intent = new Intent(requireContext(), PdfReaderActivity.class);
                intent.putExtra("file_uri", Uri.parse(item.getFileUri()));
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(intent);


            }

            @Override
            public void onOptionsClick(HistoryItem item, int position) {
                showOptionsDialog(item, position);
            }
        });
        setHistoryAdapter(adapter);


        setHistoryVisible(!filteredList.isEmpty());
    }


    @Override
    public void onQueryChange(String query) {
        applyFilter(query);

    }
    private void showOptionsDialog(HistoryItem history, int position) {
        String[] options = {"Share", "Remove"};
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(history.getFileName())
                .setItems(options, (dialog, which) -> {
                    switch (which) {
                        case 0: // Share
                            Uri fileUri = Uri.parse(history.getFileUri());
                            Intent shareIntent = new Intent(Intent.ACTION_SEND);
                            shareIntent.setType("application/pdf");
                            shareIntent.putExtra(Intent.EXTRA_STREAM, fileUri);
                            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(Intent.createChooser(shareIntent, "Share PDF"));
                            break;

                        case 1: // Remove
                            HistoryManager.removeItem(requireContext(), history);
                            fullHistoryList.remove(position); // Update main list
                            adapter.notifyItemRemoved(position);
                            adapter.notifyItemRangeChanged(position, fullHistoryList.size());

                            Snackbar.make(requireActivity().findViewById(android.R.id.content),
                                    "Item removed", Snackbar.LENGTH_SHORT).show();

                            // Show empty state if list is now empty
                            if (fullHistoryList.isEmpty()) {
                                setHistoryVisible(false);
                            }
                            break;
                    }
                })
                .show();
    }

    @Override
    public void onClearAllRequested() {
        // 1. Clear data from SharedPreferences
        HistoryManager.clearHistory(requireContext());

        // 2. Clear local list
        if (fullHistoryList != null) {
            fullHistoryList.clear();
        }

        // 3. Update RecyclerView and UI
        if (adapter != null) {
            adapter = new HistoryAdapter(new ArrayList<>(), new HistoryAdapter.OnHistoryItemInteractionListener() {
                @Override
                public void onItemClick(HistoryItem item) {
                    // Open PDF
                    Intent intent = new Intent(requireContext(), PdfReaderActivity.class);
                    intent.putExtra("file_uri", Uri.parse(item.getFileUri()));
                    startActivity(intent);
                }

                @Override
                public void onOptionsClick(HistoryItem item, int position) {
                    showOptionsDialog(item, position);
                }
            });
            setHistoryAdapter(adapter);

        }

        // 4. Show empty state
        setHistoryVisible(false);
    }

    private void setHistoryAdapter(HistoryAdapter historyAdapter) {
        this.adapter = historyAdapter;
        historyRecyclerView.setAdapter(new ConcatAdapter(headerAdapter, historyAdapter));
    }

    private void setHistoryVisible(boolean visible) {
        emptyTextView.setVisibility(visible ? View.GONE : View.VISIBLE);
        swipeRefreshLayout.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onResume() {
        super.onResume();
        swipeRefreshLayout.setRefreshing(true);
        loadHistory();

    }
}
