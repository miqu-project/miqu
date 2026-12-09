package com.miqu.android.doctor.ui.notes;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.doctor.data.NoteEntity;
import com.miqu.android.doctor.data.NotebookEntity;
import com.miqu.android.doctor.data.NotesDatabaseHelper;
import com.miqu.android.doctor.databinding.FragmentNotebookNotesBinding;

import java.util.ArrayList;
import java.util.List;

public class NotebookNotesFragment extends Fragment {

    private FragmentNotebookNotesBinding binding;
    private NotesDatabaseHelper dbHelper;
    private NotesAdapter adapter;

    private long notebookId = NotesDatabaseHelper.NOTEBOOK_ID_GENERAL;
    private String notebookName = "Notes";

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentNotebookNotesBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        dbHelper = NotesDatabaseHelper.getInstance(requireContext());
        if (getArguments() != null) {
            notebookId = getArguments().getLong("notebookId", NotesDatabaseHelper.NOTEBOOK_ID_GENERAL);
            String nameArg = getArguments().getString("notebookName");
            if (nameArg != null) notebookName = nameArg;
        }

        if (getActivity() instanceof AppCompatActivity) {
            ActionBar actionBar = ((AppCompatActivity) getActivity()).getSupportActionBar();
            if (actionBar != null) actionBar.setTitle(notebookName);
        }

        setupRecyclerView();
        setupListeners();
        loadNotes();
    }

    private void setupRecyclerView() {
        adapter = new NotesAdapter(
                note -> NoteEditorActivity.startView(requireContext(), note.id),
                this::showNoteActionDialog
        );
        binding.rvNotes.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.rvNotes.setAdapter(adapter);
    }

    private void showNoteActionDialog(NoteEntity note) {
        List<String> options = new ArrayList<>();
        options.add(note.isPinned ? "Unpin Note" : "Pin to Top");
        options.add("Move to Notebook...");
        if (!note.isBuiltIn) {
            options.add("Delete Note");
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(note.title)
                .setItems(options.toArray(new String[0]), (dialog, which) -> {
                    if (which == 0) {
                        dbHelper.togglePin(note.id, !note.isPinned);
                        loadNotes();
                    } else if (which == 1) {
                        showMoveToNotebookDialog(note);
                    } else if (which == 2) {
                        dbHelper.deleteNote(note.id);
                        loadNotes();
                    }
                })
                .show();
    }

    private void showMoveToNotebookDialog(NoteEntity note) {
        List<NotebookEntity> all = dbHelper.getAllNotebooksWithCounts();
        List<NotebookEntity> notebooks = new ArrayList<>();
        for (NotebookEntity nb : all) {
            if (nb.id != notebookId && (!nb.isBuiltIn || note.isBuiltIn)) {
                notebooks.add(nb);
            }
        }
        if (notebooks.isEmpty()) return;

        String[] names = new String[notebooks.size()];
        for (int i = 0; i < notebooks.size(); i++) {
            names[i] = notebooks.get(i).name;
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Move '" + note.title + "' to:")
                .setItems(names, (dialog, index) -> {
                    NotebookEntity target = notebooks.get(index);
                    dbHelper.moveNoteToNotebook(note.id, target.id);
                    loadNotes();
                })
                .show();
    }

    private void setupListeners() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.fabAddNote, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            float density = getResources().getDisplayMetrics().density;
            int baseMargin = (int) (96 * density);
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            params.bottomMargin = baseMargin + navBars.bottom;
            params.rightMargin = (int) (16 * density);
            v.setLayoutParams(params);
            return insets;
        });

        binding.rvNotes.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy > 4 && binding.fabAddNote.isExtended()) {
                    binding.fabAddNote.shrink();
                } else if (dy < -4 && !binding.fabAddNote.isExtended()) {
                    binding.fabAddNote.extend();
                }
            }
        });

        binding.fabAddNote.setOnClickListener(v -> showNewNoteTitleDialog());

        binding.etSearchNotes.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                loadNotes();
            }
        });
    }

    private void showNewNoteTitleDialog() {
        TextInputEditText input = new TextInputEditText(requireContext());
        input.setHint("e.g. Ward Rounds, Protocol...");
        input.setSingleLine(true);

        FrameLayout container = new FrameLayout(requireContext());
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);
        container.setPadding(pad, (int) (8 * density), pad, 0);
        container.addView(input);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("New Note Title")
                .setView(container)
                .setPositiveButton("Create", (dialog, which) -> {
                    String raw = input.getText() != null ? input.getText().toString().trim() : "";
                    String title = raw.isEmpty() ? "Untitled Note" : raw;
                    NoteEditorActivity.startCreate(requireContext(), title, notebookId);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void loadNotes() {
        String query = binding.etSearchNotes.getText() != null
                ? binding.etSearchNotes.getText().toString()
                : "";
        List<NoteEntity> notes = dbHelper.getNotesInNotebook(notebookId, query);
        adapter.submitList(notes);
        binding.tvEmptyNotes.setVisibility(notes.isEmpty() ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onResume() {
        super.onResume();
        loadNotes();
        if (getActivity() instanceof AppCompatActivity) {
            ActionBar actionBar = ((AppCompatActivity) getActivity()).getSupportActionBar();
            if (actionBar != null) actionBar.setTitle(notebookName);
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
