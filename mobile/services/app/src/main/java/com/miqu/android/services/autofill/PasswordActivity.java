package com.miqu.android.services.autofill;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.miqu.android.services.R;

import java.util.ArrayList;
import java.util.List;

public class PasswordActivity extends AppCompatActivity {
    private DatabaseHelper dbHelper;
    private CredentialAdapter adapter;
    private View emptyState;
    private RecyclerView recyclerView;

    private final ActivityResultLauncher<Intent> addLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    dbHelper.addNewPassword(
                            data.getStringExtra("name"),
                            data.getStringExtra("url"),
                            data.getStringExtra("username"),
                            data.getStringExtra("password")
                    );
                    Toast.makeText(this, "Credential saved", Toast.LENGTH_SHORT).show();
                    loadCredentials();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_password);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        dbHelper = new DatabaseHelper(this);
        emptyState = findViewById(R.id.empty_state);
        recyclerView = findViewById(R.id.credentials_recycler_view);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new CredentialAdapter(item ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Delete credential?")
                        .setMessage("Remove saved login for " + item.target + "?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete", (d, w) -> {
                            dbHelper.deleteCredential(item.id);
                            loadCredentials();
                        })
                        .show());
        recyclerView.setAdapter(adapter);

        FloatingActionButton fab = findViewById(R.id.fab_add_credential);
        fab.setOnClickListener(v -> addLauncher.launch(new Intent(this, NewPasswordActivity.class)));

        loadCredentials();
    }

    private void loadCredentials() {
        List<DatabaseHelper.Credential> items = dbHelper.getAllCredentialItems();
        adapter.submitList(items);
        boolean isEmpty = items.isEmpty();
        emptyState.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private static class CredentialAdapter extends RecyclerView.Adapter<CredentialAdapter.ViewHolder> {
        interface OnDeleteListener {
            void onDelete(DatabaseHelper.Credential item);
        }

        private final List<DatabaseHelper.Credential> items = new ArrayList<>();
        private final OnDeleteListener deleteListener;

        CredentialAdapter(OnDeleteListener deleteListener) {
            this.deleteListener = deleteListener;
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
            holder.title.setText(item.name);
            holder.username.setText(item.username == null || item.username.isEmpty()
                    ? "(password only)"
                    : item.username);
            String passMask = (item.password != null && !item.password.isEmpty()) ? " • ••••••••" : "";
            holder.target.setText(item.target + passMask);
            holder.deleteBtn.setOnClickListener(v -> deleteListener.onDelete(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class ViewHolder extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView username;
            final TextView target;
            final ImageButton deleteBtn;

            ViewHolder(@NonNull View itemView) {
                super(itemView);
                title = itemView.findViewById(R.id.item_title);
                username = itemView.findViewById(R.id.item_username);
                target = itemView.findViewById(R.id.item_target);
                deleteBtn = itemView.findViewById(R.id.btn_delete);
            }
        }
    }
}
