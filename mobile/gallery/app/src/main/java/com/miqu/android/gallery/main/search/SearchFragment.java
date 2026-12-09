package com.miqu.android.gallery.main.search;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.fragment.app.Fragment;

import com.miqu.android.gallery.R;
import com.miqu.android.gallery.searchactivity.SearchActivity;
import com.google.android.material.search.SearchBar;

public class SearchFragment extends Fragment{


    private SearchBar searchBar;

    public SearchFragment() {
        // Required empty public constructor
    }

    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            ViewGroup container,
            Bundle savedInstanceState
    ) {
        View view = inflater.inflate(R.layout.fragment_search, container, false);

        searchBar = view.findViewById(R.id.search_bar);

        searchBar.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                requireContext().startActivity(new Intent(requireContext(), SearchActivity.class));
            }
        });

        return view;
    }

}