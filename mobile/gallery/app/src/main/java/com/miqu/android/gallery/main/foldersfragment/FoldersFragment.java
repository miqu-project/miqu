package com.miqu.android.gallery.main.foldersfragment;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.miqu.android.gallery.R;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FoldersFragment extends Fragment {

    private ExecutorService executorService;
    private FoldersAdapter foldersAdapter;

    private TextView emptyText;
    private LinearProgressIndicator progressBar;

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_album, container, false);

        executorService = Executors.newSingleThreadExecutor();

        RecyclerView recyclerAlbums = view.findViewById(R.id.recyclerAlbums);
         progressBar = view.findViewById(R.id.progressBar);
         emptyText = view.findViewById(R.id.emptyText);

        // Setup grid layout for albums (2 columns)
        GridLayoutManager layoutManager = new GridLayoutManager(requireContext(), 2);
        recyclerAlbums.setLayoutManager(layoutManager);

        List<Album> albumList = new ArrayList<>();
        foldersAdapter = new FoldersAdapter(requireContext(), albumList);

        recyclerAlbums.setAdapter(foldersAdapter);

        // Load albums
        loadAlbums();

        return view;
    }

    private void loadAlbums() {
        executorService.execute(() -> {
            try {
                List<Album> albums = new AlbumLoader().getAllAlbums(requireContext());


                requireActivity().runOnUiThread(() -> {
                    progressBar.setVisibility(View.GONE);

                    if (albums.isEmpty()) {
                        emptyText.setVisibility(View.VISIBLE);
                    } else {
                        emptyText.setVisibility(View.GONE);
                        foldersAdapter.updateAlbums(albums);
                    }
                });
            } catch (Exception e) {
                requireActivity().runOnUiThread(() -> {
                    progressBar.setVisibility(View.GONE);
                    emptyText.setVisibility(View.VISIBLE);
                    emptyText.setText("Error loading albums");
                });
            }
        });
    }


    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executorService != null) {
            executorService.shutdown();
        }
    }
}