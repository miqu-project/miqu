package com.miqu.android.miqupass;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.miqu.android.miqupass.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class PasswordActivity extends AppCompatActivity {
    private static final int[] AVATAR_BG = {
            R.color.avatar_bg_1, R.color.avatar_bg_2, R.color.avatar_bg_3,
            R.color.avatar_bg_4, R.color.avatar_bg_5, R.color.avatar_bg_6
    };
    private static final int[] AVATAR_FG = {
            R.color.avatar_fg_1, R.color.avatar_fg_2, R.color.avatar_fg_3,
            R.color.avatar_fg_4, R.color.avatar_fg_5, R.color.avatar_fg_6
    };

    private DatabaseHelper dbHelper;
    private CredentialAdapter adapter;
    private MaterialToolbar toolbar;
    private View emptyState;
    private TextView emptyTitle;
    private TextView emptySubtitle;
    private RecyclerView recyclerView;
    private EditText searchInput;
    private ImageButton clearSearchBtn;

    private List<DatabaseHelper.Credential> allItems = new ArrayList<>();
    private String currentQuery = "";

    private final ActivityResultLauncher<Intent> editorLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    long editId = data.getLongExtra("edit_id", -1L);
                    String name = data.getStringExtra("name");
                    String url = data.getStringExtra("url");
                    String username = data.getStringExtra("username");
                    String password = data.getStringExtra("password");
                    if (editId >= 0) {
                        dbHelper.updateCredential(editId, name, url, username, password);
                        Toast.makeText(this, "Credential updated", Toast.LENGTH_SHORT).show();
                    } else {
                        dbHelper.addNewPassword(name, url, username, password);
                        Toast.makeText(this, "Credential saved", Toast.LENGTH_SHORT).show();
                    }
                    loadCredentials();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_password);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        dbHelper = new DatabaseHelper(this);
        emptyState = findViewById(R.id.empty_state);
        emptyTitle = findViewById(R.id.empty_title);
        emptySubtitle = findViewById(R.id.empty_subtitle);
        searchInput = findViewById(R.id.edit_search);
        clearSearchBtn = findViewById(R.id.btn_clear_search);

        recyclerView = findViewById(R.id.credentials_recycler_view);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new CredentialAdapter(this::showCredentialSheet);
        recyclerView.setAdapter(adapter);

        ExtendedFloatingActionButton fab = findViewById(R.id.fab_add_credential);
        fab.setOnClickListener(v -> editorLauncher.launch(new Intent(this, NewPasswordActivity.class)));

        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy > 8 && fab.isExtended()) {
                    fab.shrink();
                } else if (dy < -8 && !fab.isExtended()) {
                    fab.extend();
                }
            }
        });

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                currentQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                clearSearchBtn.setVisibility(currentQuery.isEmpty() ? View.GONE : View.VISIBLE);
                applyFilter();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        clearSearchBtn.setOnClickListener(v -> searchInput.setText(""));

        loadCredentials();
    }

    private void loadCredentials() {
        allItems = dbHelper.getAllCredentialItems();
        int count = allItems.size();
        toolbar.setSubtitle(count == 0
                ? null
                : (count == 1 ? "1 saved login" : count + " saved logins"));
        applyFilter();
    }

    private void applyFilter() {
        List<DatabaseHelper.Credential> filtered;
        if (currentQuery.isEmpty()) {
            filtered = allItems;
        } else {
            filtered = new ArrayList<>();
            for (DatabaseHelper.Credential item : allItems) {
                String name = item.name == null ? "" : item.name.toLowerCase(Locale.ROOT);
                String target = item.target == null ? "" : item.target.toLowerCase(Locale.ROOT);
                String user = item.username == null ? "" : item.username.toLowerCase(Locale.ROOT);
                if (name.contains(currentQuery) || target.contains(currentQuery) || user.contains(currentQuery)) {
                    filtered.add(item);
                }
            }
        }
        adapter.submitList(filtered);
        boolean isEmpty = filtered.isEmpty();
        emptyState.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        if (isEmpty) {
            if (!allItems.isEmpty() && !currentQuery.isEmpty()) {
                emptyTitle.setText(R.string.vault_empty_search_title);
                emptySubtitle.setText(R.string.vault_empty_search_subtitle);
            } else {
                emptyTitle.setText(R.string.vault_empty_title);
                emptySubtitle.setText(R.string.vault_empty_subtitle);
            }
        }
    }

    private void showCredentialSheet(DatabaseHelper.Credential item) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheet = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_credential, null);

        TextView avatar = sheet.findViewById(R.id.sheet_avatar);
        TextView title = sheet.findViewById(R.id.sheet_title);
        TextView target = sheet.findViewById(R.id.sheet_target);
        View rowUsername = sheet.findViewById(R.id.sheet_row_username);
        TextView username = sheet.findViewById(R.id.sheet_username);
        View divider = sheet.findViewById(R.id.sheet_divider);
        View rowPassword = sheet.findViewById(R.id.sheet_row_password);
        TextView password = sheet.findViewById(R.id.sheet_password);
        ImageButton togglePass = sheet.findViewById(R.id.btn_toggle_password);

        bindAvatar(this, avatar, item.name, item.target);
        title.setText(item.name);
        target.setText(item.target);

        boolean hasUser = item.username != null && !item.username.isEmpty();
        boolean hasPass = item.password != null && !item.password.isEmpty();

        rowUsername.setVisibility(hasUser ? View.VISIBLE : View.GONE);
        divider.setVisibility(hasUser && hasPass ? View.VISIBLE : View.GONE);
        rowPassword.setVisibility(hasPass ? View.VISIBLE : View.GONE);

        if (hasUser) {
            username.setText(item.username);
            sheet.findViewById(R.id.btn_copy_username).setOnClickListener(v ->
                    copyToClipboard("Username", item.username, false));
        }

        if (hasPass) {
            final boolean[] revealed = {false};
            togglePass.setOnClickListener(v -> {
                revealed[0] = !revealed[0];
                if (revealed[0]) {
                    password.setText(item.password);
                    togglePass.setImageResource(R.drawable.ic_visibility_off_24);
                } else {
                    password.setText("••••••••••••");
                    togglePass.setImageResource(R.drawable.ic_visibility_24);
                }
            });
            sheet.findViewById(R.id.btn_copy_password).setOnClickListener(v ->
                    copyToClipboard("Password", item.password, true));
        }

        sheet.findViewById(R.id.btn_sheet_edit).setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(this, NewPasswordActivity.class);
            intent.putExtra("edit_id", item.id);
            intent.putExtra("name", item.name);
            intent.putExtra("url", item.target);
            intent.putExtra("username", item.username);
            intent.putExtra("password", item.password);
            editorLauncher.launch(intent);
        });

        sheet.findViewById(R.id.btn_sheet_delete).setOnClickListener(v -> {
            dialog.dismiss();
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Delete credential?")
                    .setMessage("Remove saved login for " + item.target + "?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete", (d, w) -> {
                        dbHelper.deleteCredential(item.id);
                        Toast.makeText(this, "Credential deleted", Toast.LENGTH_SHORT).show();
                        loadCredentials();
                    })
                    .show();
        });

        dialog.setContentView(sheet);
        dialog.show();
    }

    private void copyToClipboard(String label, String value, boolean sensitive) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        ClipData clip = ClipData.newPlainText(label, value);
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
        }
        cm.setPrimaryClip(clip);
        Toast.makeText(this, label + " copied", Toast.LENGTH_SHORT).show();
    }

    private static void bindAvatar(Context ctx, TextView avatar, String name, String target) {
        String source = (name != null && !name.trim().isEmpty()) ? name.trim() : (target == null ? "?" : target.trim());
        String initial = source.isEmpty() ? "?" : source.substring(0, 1).toUpperCase(Locale.ROOT);
        int idx = Math.abs(source.toLowerCase(Locale.ROOT).hashCode()) % AVATAR_BG.length;
        avatar.setText(initial);
        avatar.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(ctx, AVATAR_BG[idx])));
        avatar.setTextColor(ContextCompat.getColor(ctx, AVATAR_FG[idx]));
    }

    static boolean looksLikePackageName(String target) {
        if (target == null) return false;
        String t = target.toLowerCase(Locale.ROOT);
        return t.startsWith("com.") || t.startsWith("org.") || t.startsWith("net.")
                || t.startsWith("io.") || t.startsWith("in.") || t.startsWith("app.")
                || t.startsWith("me.");
    }

    private static class CredentialAdapter extends RecyclerView.Adapter<CredentialAdapter.ViewHolder> {
        interface OnItemClickListener {
            void onClick(DatabaseHelper.Credential item);
        }

        private final List<DatabaseHelper.Credential> items = new ArrayList<>();
        private final OnItemClickListener listener;

        CredentialAdapter(OnItemClickListener listener) {
            this.listener = listener;
        }

        void submitList(List<DatabaseHelper.Credential> newItems) {
            items.clear();
            items.addAll(newItems);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_credential, parent, false);
            return new ViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            DatabaseHelper.Credential item = items.get(position);
            Context ctx = holder.itemView.getContext();
            bindAvatar(ctx, holder.avatar, item.name, item.target);
            holder.title.setText(item.name);

            boolean hasUser = item.username != null && !item.username.isEmpty();
            boolean hasPass = item.password != null && !item.password.isEmpty();
            holder.username.setText(hasUser ? item.username : "(password only)");
            holder.target.setText(item.target);

            boolean isApp = looksLikePackageName(item.target) && !item.target.endsWith(".com")
                    && !item.target.endsWith(".org") && !item.target.endsWith(".net")
                    && !item.target.endsWith(".io") && !item.target.endsWith(".in");
            holder.targetIcon.setImageResource(isApp ? R.drawable.ic_apps_24 : R.drawable.ic_globe_24);

            holder.badge.setVisibility(hasPass ? View.GONE : View.VISIBLE);
            holder.itemView.setOnClickListener(v -> listener.onClick(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final TextView avatar;
            final TextView title;
            final TextView username;
            final ImageView targetIcon;
            final TextView target;
            final TextView badge;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                avatar = itemView.findViewById(R.id.item_avatar);
                title = itemView.findViewById(R.id.item_title);
                username = itemView.findViewById(R.id.item_username);
                targetIcon = itemView.findViewById(R.id.item_target_icon);
                target = itemView.findViewById(R.id.item_target);
                badge = itemView.findViewById(R.id.item_badge);
            }
        }
    }
}
