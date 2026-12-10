package com.miqu.android.recitation.ui.favorites;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.miqu.android.recitation.R;
import com.miqu.android.recitation.data.FavoritesRepository;
import com.miqu.android.recitation.data.SurahRepository;
import com.miqu.android.recitation.databinding.FragmentFavoritesBinding;
import com.miqu.android.recitation.model.FavoriteVerse;
import com.miqu.android.recitation.model.Surah;
import com.miqu.android.recitation.ui.reader.ReaderActivity;

import java.util.List;

public class FavoritesFragment extends Fragment {

    private FragmentFavoritesBinding binding;
    private FavoritesRepository favoritesRepo;
    private SurahRepository surahRepo;
    private FavoritesAdapter adapter;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentFavoritesBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        favoritesRepo = new FavoritesRepository(requireContext());
        surahRepo = new SurahRepository(requireContext());

        adapter = new FavoritesAdapter(requireContext(), new FavoritesAdapter.OnFavoriteActionListener() {
            @Override
            public void onOpen(FavoriteVerse item) {
                openInReader(item);
            }

            @Override
            public void onEditNote(FavoriteVerse item) {
                showEditNoteDialog(item);
            }

            @Override
            public void onRemove(FavoriteVerse item, int position) {
                removeWithUndo(item);
            }
        });

        binding.recyclerFavorites.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.recyclerFavorites.setAdapter(adapter);
        binding.swipeRefresh.setOnRefreshListener(() -> {
            loadFavorites();
            binding.swipeRefresh.setRefreshing(false);
        });

        loadFavorites();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding != null) {
            loadFavorites();
        }
    }

    private void loadFavorites() {
        List<FavoriteVerse> list = favoritesRepo.getAllFavorites();
        adapter.submitList(list);
        boolean empty = list.isEmpty();
        binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.recyclerFavorites.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void openInReader(FavoriteVerse item) {
        Surah surah = surahRepo.getSurahById(item.surahNumber);
        Intent intent = new Intent(requireContext(), ReaderActivity.class);
        intent.putExtra(ReaderActivity.EXTRA_SURAH_ID, item.surahNumber);
        intent.putExtra(ReaderActivity.EXTRA_TARGET_VERSE, item.verseNumber);
        if (surah != null) {
            intent.putExtra(ReaderActivity.EXTRA_SURAH_NAME, surah.name);
            intent.putExtra(ReaderActivity.EXTRA_SURAH_TRANSLITERATION, surah.transliteration);
            intent.putExtra(ReaderActivity.EXTRA_TOTAL_VERSES, surah.totalVerses);
        }
        startActivity(intent);
    }

    private void showEditNoteDialog(FavoriteVerse item) {
        View dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_text_input, null);
        TextInputLayout inputLayout = dialogView.findViewById(R.id.textInputLayout);
        TextInputEditText input = dialogView.findViewById(R.id.editText);
        inputLayout.setHint(R.string.note_hint);
        input.setText(item.note);
        if (input.getText() != null) {
            input.setSelection(input.getText().length());
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.edit_note)
                .setView(dialogView)
                .setPositiveButton(R.string.save, (dialog, which) -> {
                    String newNote = input.getText() != null ? input.getText().toString().trim() : "";
                    favoritesRepo.saveFavorite(new FavoriteVerse(
                            item.surahNumber,
                            item.surahName,
                            item.verseNumber,
                            item.arabic,
                            item.translation,
                            newNote,
                            System.currentTimeMillis()
                    ));
                    loadFavorites();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void removeWithUndo(FavoriteVerse item) {
        favoritesRepo.removeFavorite(item.surahNumber, item.verseNumber);
        loadFavorites();
        Snackbar.make(binding.getRoot(), R.string.favorite_removed, Snackbar.LENGTH_LONG)
                .setAction(R.string.undo, v -> {
                    favoritesRepo.saveFavorite(item);
                    loadFavorites();
                })
                .show();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
