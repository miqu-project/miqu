package com.miqu.android.doctor.ui.notes;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.doctor.R;
import com.miqu.android.doctor.data.NotebookEntity;
import com.miqu.android.doctor.data.NotesDatabaseHelper;
import com.miqu.android.doctor.data.SearchResultNote;
import com.miqu.android.doctor.databinding.FragmentNotesListBinding;

import java.util.List;

public class NotesListFragment extends Fragment {

    private FragmentNotesListBinding binding;
    private NotesDatabaseHelper dbHelper;
    private NotebooksAdapter notebooksAdapter;
    private SearchResultsAdapter searchResultsAdapter;

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        binding = FragmentNotesListBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        dbHelper = NotesDatabaseHelper.getInstance(requireContext());
        setupRecyclerViews();
        setupListeners();
        loadNotebooks();
    }

    private void setupRecyclerViews() {
        notebooksAdapter = new NotebooksAdapter(
                notebook -> {
                    Bundle bundle = new Bundle();
                    bundle.putLong("notebookId", notebook.id);
                    bundle.putString("notebookName", notebook.name);
                    NavHostFragment.findNavController(this)
                            .navigate(R.id.action_hub_to_notebook_notes, bundle);
                },
                this::showNotebookOptionsDialog
        );
        binding.rvNotebooks.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.rvNotebooks.setAdapter(notebooksAdapter);

        searchResultsAdapter = new SearchResultsAdapter(
                searchResult -> NoteEditorActivity.startView(requireContext(), searchResult.note.id)
        );
        binding.rvSearchResults.setLayoutManager(new LinearLayoutManager(requireContext()));
        binding.rvSearchResults.setAdapter(searchResultsAdapter);
    }

    private void showNotebookOptionsDialog(NotebookEntity notebook) {
        if (notebook.isBuiltIn) {
            Toast.makeText(requireContext(), "Clinical Guides notebook is permanent", Toast.LENGTH_SHORT).show();
            return;
        }

        String[] options = {"Rename Notebook", "Delete Notebook"};
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(notebook.name)
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        showRenameNotebookDialog(notebook);
                    } else if (which == 1) {
                        showDeleteNotebookDialog(notebook);
                    }
                })
                .show();
    }

    private void showRenameNotebookDialog(NotebookEntity notebook) {
        TextInputEditText input = new TextInputEditText(requireContext());
        input.setHint("Notebook Name");
        input.setText(notebook.name);
        input.setSingleLine(true);
        if (input.getText() != null) {
            input.setSelection(input.getText().length());
        }

        FrameLayout container = new FrameLayout(requireContext());
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);
        container.setPadding(pad, (int) (8 * density), pad, 0);
        container.addView(input);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Rename Notebook")
                .setView(container)
                .setPositiveButton("Save", (dialog, which) -> {
                    String newName = input.getText() != null ? input.getText().toString().trim() : "";
                    if (!newName.isEmpty() && !newName.equals(notebook.name)) {
                        dbHelper.renameNotebook(notebook.id, newName);
                        loadNotebooks();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDeleteNotebookDialog(NotebookEntity notebook) {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Delete '" + notebook.name + "'")
                .setMessage("What should happen to the notes in this notebook?")
                .setPositiveButton("Move to General", (dialog, which) -> {
                    dbHelper.deleteNotebook(notebook.id, true);
                    loadNotebooks();
                    Toast.makeText(requireContext(), "Notebook deleted, notes moved to General", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Delete Notes Too", (dialog, which) -> {
                    dbHelper.deleteNotebook(notebook.id, false);
                    loadNotebooks();
                    Toast.makeText(requireContext(), "Notebook and notes deleted", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Cancel", null)
                .show();
    }

    private void setupListeners() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.fabAddNotebook, (v, insets) -> {
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            float density = getResources().getDisplayMetrics().density;
            int baseMargin = (int) (96 * density);
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
            params.bottomMargin = baseMargin + navBars.bottom;
            params.rightMargin = (int) (16 * density);
            v.setLayoutParams(params);
            return insets;
        });

        binding.rvNotebooks.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                if (dy > 4 && binding.fabAddNotebook.isExtended()) {
                    binding.fabAddNotebook.shrink();
                } else if (dy < -4 && !binding.fabAddNotebook.isExtended()) {
                    binding.fabAddNotebook.extend();
                }
            }
        });

        binding.fabAddNotebook.setOnClickListener(v -> showCreateNotebookDialog());

        binding.etSearchNotes.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                handleSearch(s != null ? s.toString() : "");
            }
        });
    }

    private void handleSearch(String query) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            binding.rvNotebooks.setVisibility(View.VISIBLE);
            binding.rvSearchResults.setVisibility(View.GONE);
            binding.tvEmptySearch.setVisibility(View.GONE);
            binding.fabAddNotebook.show();
            loadNotebooks();
        } else {
            binding.rvNotebooks.setVisibility(View.GONE);
            binding.rvSearchResults.setVisibility(View.VISIBLE);
            binding.fabAddNotebook.hide();

            List<SearchResultNote> results = dbHelper.smartSearch(trimmed);
            searchResultsAdapter.submitResults(results, trimmed);

            if (results.isEmpty()) {
                binding.tvEmptySearch.setText("No notes found matching '" + trimmed + "'");
                binding.tvEmptySearch.setVisibility(View.VISIBLE);
            } else {
                binding.tvEmptySearch.setVisibility(View.GONE);
            }
        }
    }

    private void showCreateNotebookDialog() {
        TextInputEditText input = new TextInputEditText(requireContext());
        input.setHint("e.g. Pediatrics, ICU, Surgery...");
        input.setSingleLine(true);

        FrameLayout container = new FrameLayout(requireContext());
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);
        container.setPadding(pad, (int) (8 * density), pad, 0);
        container.addView(input);

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("New Notebook")
                .setView(container)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText() != null ? input.getText().toString().trim() : "";
                    if (!name.isEmpty()) {
                        dbHelper.insertNotebook(name, "folder");
                        loadNotebooks();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void loadNotebooks() {
        List<NotebookEntity> notebooks = dbHelper.getAllNotebooksWithCounts();
        notebooksAdapter.submitList(notebooks);
    }

    @Override
    public void onResume() {
        super.onResume();
        String currentQuery = binding.etSearchNotes.getText() != null
                ? binding.etSearchNotes.getText().toString()
                : "";
        if (currentQuery.trim().isEmpty()) {
            loadNotebooks();
        } else {
            handleSearch(currentQuery);
        }
        if (getActivity() instanceof AppCompatActivity) {
            ActionBar actionBar = ((AppCompatActivity) getActivity()).getSupportActionBar();
            if (actionBar != null) {
                actionBar.setTitle("Clinical Notes");
            }
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
