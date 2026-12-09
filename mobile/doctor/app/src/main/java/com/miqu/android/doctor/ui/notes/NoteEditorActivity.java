package com.miqu.android.doctor.ui.notes;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.miqu.android.doctor.R;
import com.miqu.android.doctor.data.NoteEntity;
import com.miqu.android.doctor.data.NotebookEntity;
import com.miqu.android.doctor.data.NotesDatabaseHelper;
import com.miqu.android.doctor.databinding.ActivityNoteEditorBinding;

import java.util.ArrayList;
import java.util.List;

import io.noties.markwon.Markwon;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;
import io.noties.markwon.ext.tables.TablePlugin;
import io.noties.markwon.image.ImagesPlugin;

public class NoteEditorActivity extends AppCompatActivity {

    public static final String EXTRA_NOTE_ID = "extra_note_id";
    public static final String EXTRA_NOTE_TITLE = "extra_note_title";
    public static final String EXTRA_START_IN_EDIT = "extra_start_in_edit";
    public static final String EXTRA_NOTEBOOK_ID = "extra_notebook_id";

    private static final int MENU_BOLD = 1001;
    private static final int MENU_ITALIC = 1002;
    private static final int MENU_H1 = 1003;
    private static final int MENU_H2 = 1004;
    private static final int MENU_STRIKE = 1005;
    private static final int MENU_CODE = 1006;
    private static final int MENU_LINK = 1007;
    private static final int MENU_IMAGE = 1008;

    private ActivityNoteEditorBinding binding;
    private NotesDatabaseHelper dbHelper;
    private Markwon markwon;

    private long noteId = 0L;
    private String noteTitle = "";
    private String noteCategory = "General";
    private long notebookId = NotesDatabaseHelper.NOTEBOOK_ID_GENERAL;
    private boolean isPinned = false;
    private boolean isBuiltIn = false;
    private String initialContent = "";
    private boolean isEditMode = false;

    public static void startView(Context context, long noteId) {
        Intent intent = new Intent(context, NoteEditorActivity.class);
        intent.putExtra(EXTRA_NOTE_ID, noteId);
        intent.putExtra(EXTRA_START_IN_EDIT, false);
        context.startActivity(intent);
    }

    public static void startCreate(Context context, String noteTitle, long notebookId) {
        Intent intent = new Intent(context, NoteEditorActivity.class);
        intent.putExtra(EXTRA_NOTE_TITLE, noteTitle);
        intent.putExtra(EXTRA_NOTEBOOK_ID, notebookId);
        intent.putExtra(EXTRA_START_IN_EDIT, true);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        binding = ActivityNoteEditorBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.appBarLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            v.setPadding(v.getPaddingLeft(), statusBars.top, v.getPaddingRight(), v.getPaddingBottom());
            return insets;
        });

        ViewCompat.setOnApplyWindowInsetsListener(binding.etNoteContent, (v, insets) -> {
            Insets ime = insets.getInsets(WindowInsetsCompat.Type.ime());
            Insets navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars());
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), Math.max(ime.bottom, navBars.bottom));
            return insets;
        });

        dbHelper = NotesDatabaseHelper.getInstance(this);
        markwon = Markwon.builder(this)
                .usePlugin(TablePlugin.create(this))
                .usePlugin(StrikethroughPlugin.create())
                .usePlugin(ImagesPlugin.create())
                .build();

        noteId = getIntent().getLongExtra(EXTRA_NOTE_ID, 0L);
        String titleExtra = getIntent().getStringExtra(EXTRA_NOTE_TITLE);
        noteTitle = titleExtra != null ? titleExtra : "";
        notebookId = getIntent().getLongExtra(EXTRA_NOTEBOOK_ID, NotesDatabaseHelper.NOTEBOOK_ID_GENERAL);
        boolean startInEdit = getIntent().getBooleanExtra(EXTRA_START_IN_EDIT, false);

        loadNoteData();

        isEditMode = startInEdit || noteId == 0L;

        binding.toolbar.setNavigationOnClickListener(v -> handleBackAction());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBackAction();
            }
        });

        binding.toolbar.setOnClickListener(v -> showRenameDialog());

        setupToolbarMenu();
        setupTextSelectionPopup();
        applyMode();
    }

    private void loadNoteData() {
        if (noteId != 0L) {
            NoteEntity existing = dbHelper.getNoteById(noteId);
            if (existing != null) {
                notebookId = existing.notebookId;
                noteTitle = existing.title;
                noteCategory = existing.category;
                isPinned = existing.isPinned;
                isBuiltIn = existing.isBuiltIn;
                initialContent = existing.content;
                binding.etNoteContent.setText(existing.content);
            }
        }
        NotebookEntity nb = dbHelper.getNotebookById(notebookId);
        String nbName = nb != null ? nb.name : "General";
        binding.toolbar.setTitle(noteTitle.isEmpty() ? "Note" : noteTitle);
        binding.toolbar.setSubtitle(isBuiltIn
                ? "Clinical Guides • " + noteCategory
                : nbName + " • " + noteCategory);
    }

    private void applyMode() {
        if (isEditMode) {
            binding.scrollPreviewArea.setVisibility(View.GONE);
            binding.etNoteContent.setVisibility(View.VISIBLE);
            binding.etNoteContent.requestFocus();
        } else {
            WindowCompat.getInsetsController(getWindow(), binding.etNoteContent)
                    .hide(WindowInsetsCompat.Type.ime());

            binding.etNoteContent.setVisibility(View.GONE);
            binding.scrollPreviewArea.setVisibility(View.VISIBLE);

            String content = binding.etNoteContent.getText() != null
                    ? binding.etNoteContent.getText().toString()
                    : "";
            String renderedMarkdown = (!noteTitle.isEmpty() && !content.startsWith("# "))
                    ? "# " + noteTitle + "\n\n" + content
                    : content;
            markwon.setMarkdown(binding.tvEditorPreview, renderedMarkdown);
        }
        updateToolbarMenu();
    }

    private void updateToolbarMenu() {
        Menu menu = binding.toolbar.getMenu();
        MenuItem editItem = menu.findItem(R.id.action_edit);
        MenuItem previewItem = menu.findItem(R.id.action_preview);
        MenuItem saveItem = menu.findItem(R.id.action_save);
        MenuItem pinItem = menu.findItem(R.id.action_pin);
        MenuItem renameItem = menu.findItem(R.id.action_rename);
        MenuItem deleteItem = menu.findItem(R.id.action_delete);
        MenuItem resetItem = menu.findItem(R.id.action_reset_builtin);
        MenuItem moveItem = menu.findItem(R.id.action_move_notebook);

        if (renameItem != null) renameItem.setVisible(true);

        if (isEditMode) {
            if (editItem != null) editItem.setVisible(false);
            if (previewItem != null) previewItem.setVisible(true);
            if (saveItem != null) saveItem.setVisible(true);
            if (pinItem != null) pinItem.setVisible(false);
            if (deleteItem != null) deleteItem.setVisible(false);
            if (resetItem != null) resetItem.setVisible(false);
            if (moveItem != null) moveItem.setVisible(false);
        } else {
            if (editItem != null) editItem.setVisible(true);
            if (previewItem != null) previewItem.setVisible(false);
            if (saveItem != null) saveItem.setVisible(false);
            if (pinItem != null) {
                pinItem.setVisible(true);
                pinItem.setTitle(isPinned ? "Unpin Note" : "Pin to Top");
            }
            if (deleteItem != null) deleteItem.setVisible(!isBuiltIn);
            if (resetItem != null) resetItem.setVisible(isBuiltIn);
            if (moveItem != null) moveItem.setVisible(!isBuiltIn);
        }
    }

    private void setupToolbarMenu() {
        binding.toolbar.setOnMenuItemClickListener(menuItem -> {
            int id = menuItem.getItemId();
            if (id == R.id.action_edit) {
                isEditMode = true;
                applyMode();
                WindowCompat.getInsetsController(getWindow(), binding.etNoteContent)
                        .show(WindowInsetsCompat.Type.ime());
                return true;
            } else if (id == R.id.action_preview) {
                isEditMode = false;
                applyMode();
                return true;
            } else if (id == R.id.action_save) {
                saveNote(false);
                isEditMode = false;
                applyMode();
                return true;
            } else if (id == R.id.action_rename) {
                showRenameDialog();
                return true;
            } else if (id == R.id.action_pin) {
                togglePin();
                return true;
            } else if (id == R.id.action_move_notebook) {
                showMoveNotebookDialog();
                return true;
            } else if (id == R.id.action_delete) {
                confirmDelete();
                return true;
            } else if (id == R.id.action_reset_builtin) {
                confirmReset();
                return true;
            }
            return false;
        });
    }

    private void showRenameDialog() {
        TextInputEditText input = new TextInputEditText(this);
        input.setHint("Note Title");
        input.setText(noteTitle);
        input.setSingleLine(true);
        if (input.getText() != null) {
            input.setSelection(input.getText().length());
        }

        FrameLayout container = new FrameLayout(this);
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);
        container.setPadding(pad, (int) (8 * density), pad, 0);
        container.addView(input);

        new MaterialAlertDialogBuilder(this)
                .setTitle("Rename Note")
                .setView(container)
                .setPositiveButton("Save", (dialog, which) -> {
                    String raw = input.getText() != null ? input.getText().toString().trim() : "";
                    String newTitle = raw.isEmpty() ? "Untitled Note" : raw;
                    if (!newTitle.equals(noteTitle)) {
                        noteTitle = newTitle;
                        binding.toolbar.setTitle(newTitle);

                        if (noteId != 0L) {
                            NoteEntity existing = dbHelper.getNoteById(noteId);
                            if (existing != null) {
                                existing.title = newTitle;
                                existing.updatedAt = System.currentTimeMillis();
                                dbHelper.updateNote(existing);
                            }
                        }

                        if (!isEditMode) {
                            applyMode();
                        }

                        Toast.makeText(this, "Title updated", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showMoveNotebookDialog() {
        List<NotebookEntity> all = dbHelper.getAllNotebooksWithCounts();
        List<NotebookEntity> notebooks = new ArrayList<>();
        for (NotebookEntity nb : all) {
            if (nb.id != notebookId) {
                notebooks.add(nb);
            }
        }
        if (notebooks.isEmpty()) {
            Toast.makeText(this, "No other notebooks available", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[notebooks.size()];
        for (int i = 0; i < notebooks.size(); i++) {
            names[i] = notebooks.get(i).name;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Move to Notebook")
                .setItems(names, (dialog, index) -> {
                    NotebookEntity target = notebooks.get(index);
                    notebookId = target.id;
                    if (noteId != 0L) {
                        dbHelper.moveNoteToNotebook(noteId, target.id);
                    }
                    loadNoteData();
                    Toast.makeText(this, "Moved to " + target.name, Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void togglePin() {
        if (noteId != 0L) {
            boolean newPin = !isPinned;
            dbHelper.togglePin(noteId, newPin);
            isPinned = newPin;
            updateToolbarMenu();
            Toast.makeText(this, newPin ? "Note pinned to top" : "Note unpinned", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDelete() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Delete Note")
                .setMessage("Are you sure you want to delete this clinical note?")
                .setPositiveButton("Delete", (dialog, which) -> {
                    if (noteId != 0L) {
                        dbHelper.deleteNote(noteId);
                    }
                    finish();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmReset() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Reset Clinical Guide")
                .setMessage("Restore this clinical guide to its original built-in template? Any edits will be overwritten.")
                .setPositiveButton("Reset", (dialog, which) -> {
                    if (noteId != 0L) {
                        boolean ok = dbHelper.resetBuiltInNote(noteId);
                        if (ok) {
                            loadNoteData();
                            applyMode();
                            Toast.makeText(this, "Restored to original guide", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void handleBackAction() {
        if (isEditMode) {
            saveNote(true);
        } else {
            finish();
        }
    }

    private void saveNote(boolean finishAfterSave) {
        String trimmedTitle = noteTitle.trim();
        String title = trimmedTitle.isEmpty() ? "Untitled Note" : trimmedTitle;
        String content = binding.etNoteContent.getText() != null
                ? binding.etNoteContent.getText().toString()
                : "";

        if (noteId != 0L) {
            if (!content.equals(initialContent)) {
                NoteEntity existing = dbHelper.getNoteById(noteId);
                if (existing != null) {
                    existing.title = title;
                    existing.content = content;
                    existing.updatedAt = System.currentTimeMillis();
                    dbHelper.updateNote(existing);
                    initialContent = content;
                    Toast.makeText(this, "Note saved", Toast.LENGTH_SHORT).show();
                }
            }
        } else {
            if (!content.trim().isEmpty() || !title.trim().isEmpty()) {
                long now = System.currentTimeMillis();
                NoteEntity newNote = new NoteEntity(0L, title, content, "General", notebookId, false, false, now, now);
                long newId = dbHelper.insertNote(newNote);
                if (newId > 0) {
                    noteId = newId;
                    initialContent = content;
                    Toast.makeText(this, "Note saved", Toast.LENGTH_SHORT).show();
                }
            }
        }

        if (finishAfterSave) {
            finish();
        }
    }

    private void setupTextSelectionPopup() {
        binding.etNoteContent.setCustomSelectionActionModeCallback(new ActionMode.Callback() {
            @Override
            public boolean onCreateActionMode(ActionMode mode, Menu menu) {
                menu.add(Menu.NONE, MENU_BOLD, 1, "Bold");
                menu.add(Menu.NONE, MENU_ITALIC, 2, "Italic");
                menu.add(Menu.NONE, MENU_H1, 3, "H1");
                menu.add(Menu.NONE, MENU_H2, 4, "H2");
                menu.add(Menu.NONE, MENU_STRIKE, 5, "Strike");
                menu.add(Menu.NONE, MENU_CODE, 6, "Code");
                menu.add(Menu.NONE, MENU_LINK, 7, "Link");
                menu.add(Menu.NONE, MENU_IMAGE, 8, "Image");
                return true;
            }

            @Override
            public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
                return true;
            }

            @Override
            public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
                int start = binding.etNoteContent.getSelectionStart();
                int end = binding.etNoteContent.getSelectionEnd();
                if (start < 0 || end < 0 || start == end || binding.etNoteContent.getText() == null) {
                    return false;
                }

                String selectedText = binding.etNoteContent.getText().subSequence(start, end).toString();
                String replacement;
                switch (item.getItemId()) {
                    case MENU_BOLD:
                        replacement = "**" + selectedText + "**";
                        break;
                    case MENU_ITALIC:
                        replacement = "*" + selectedText + "*";
                        break;
                    case MENU_H1:
                        replacement = "# " + selectedText;
                        break;
                    case MENU_H2:
                        replacement = "## " + selectedText;
                        break;
                    case MENU_STRIKE:
                        replacement = "~~" + selectedText + "~~";
                        break;
                    case MENU_CODE:
                        replacement = "`" + selectedText + "`";
                        break;
                    case MENU_LINK:
                        replacement = "[" + selectedText + "](url)";
                        break;
                    case MENU_IMAGE:
                        replacement = "![" + selectedText + "](https://)";
                        break;
                    default:
                        return false;
                }

                binding.etNoteContent.getText().replace(start, end, replacement);
                int newCursor = Math.min(start + replacement.length(), binding.etNoteContent.getText().length());
                binding.etNoteContent.setSelection(newCursor);
                mode.finish();
                return true;
            }

            @Override
            public void onDestroyActionMode(ActionMode mode) {}
        });
    }
}
