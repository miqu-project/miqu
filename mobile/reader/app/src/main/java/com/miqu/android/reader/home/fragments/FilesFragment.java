package com.miqu.android.reader.home.fragments;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.miqu.android.reader.R;
import com.miqu.android.reader.home.adapters.ListAdapter;
import com.miqu.android.reader.home.utils.PdfIndexDatabaseHelper;
import com.miqu.android.reader.home.interfaces.FilesFragmentController;
import com.miqu.android.reader.home.interfaces.SearchableFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textview.MaterialTextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FilesFragment extends Fragment implements SearchableFragment, FilesFragmentController {

    private RecyclerView pdfRecyclerView;

    private ExecutorService executorService;
    private Handler mainHandler;
    private PdfIndexDatabaseHelper dbHelper;

    private static final int REQUEST_PERMISSION = 100;
    private int sorting = 2;
    private List<File> pdfFiles = new ArrayList<>();
    private ListAdapter listAdapter;
private  SwipeRefreshLayout swipeRefreshLayout;
    private LinearLayout initialMessageLayout;
    private MaterialTextView initialMessage;
    private MaterialButton grantPermissionBtn, refreshBtn;
    private final ActivityResultLauncher<String> requestPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), isGranted -> {
                if (isGranted) {
                   onPermissionAvailable();
                } else {
                    // ❌ Permission denied
                    Toast.makeText(getContext(), "Permission denied", Toast.LENGTH_SHORT).show();
                }
            });

    // -------------------- Fragment Lifecycle --------------------

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater,
                             @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_files, container, false);

        // Initialize
        mainHandler = new Handler(Looper.getMainLooper());
        if (executorService == null){
            executorService = Executors.newSingleThreadExecutor();
        }
        if (executorService.isShutdown()){
            executorService = Executors.newSingleThreadExecutor();
        }


        pdfRecyclerView = view.findViewById(R.id.index_recycler_view);
        swipeRefreshLayout = view.findViewById(R.id.swipe_refresh_layout);
        initialMessageLayout = view.findViewById(R.id.initial_message_layout);
        initialMessage = view.findViewById(R.id.initial_message);
        grantPermissionBtn = view.findViewById(R.id.grant_permission_button);
        refreshBtn = view.findViewById(R.id.refresh_button);

        dbHelper = new PdfIndexDatabaseHelper(requireContext());
        pdfRecyclerView.setLayoutManager(new LinearLayoutManager(requireContext()));


        if(checkFileAccess()){
            if (isPdfIndexAvailable()) {
                loadFiles();
                initialMessageLayout.setVisibility(View.GONE);
            } else {
                onPermissionAvailable();
            }
        } else {
            initialMessageLayout.setVisibility(View.VISIBLE);
            initialMessage.setText(R.string.message_no_all_file_permission);
            grantPermissionBtn.setVisibility(View.VISIBLE);
            refreshBtn.setVisibility(View.GONE);
            grantPermissionBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                        Uri uri = Uri.fromParts("package", requireContext().getPackageName(), null);
                        intent.setData(uri);
                        startActivity(intent);
                        requireActivity().finish();

                    } else {
                        requestPermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE);
                    }
                }
            });
        }



        swipeRefreshLayout.setOnRefreshListener(new SwipeRefreshLayout.OnRefreshListener() {
            @Override
            public void onRefresh() {
           showRefreshConfirmationDialog();


            }
        });



        return view;
    }

    private void onPermissionAvailable() {
        initialMessageLayout.setVisibility(View.VISIBLE);
        initialMessage.setText(R.string.message_no_index_db);
        grantPermissionBtn.setVisibility(View.GONE);
        refreshBtn.setVisibility(View.VISIBLE);
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scheduleLoadingPdfFiles();
                refreshBtn.setEnabled(false);
            }
        });
    }


    private boolean checkFileAccess(){
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        } else {
            return ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.READ_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
    }


    @Override
    public void onDestroyView() {
        super.onDestroyView();
        mainHandler.removeCallbacksAndMessages(null);

    }


    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executorService != null && !executorService.isShutdown()) {
            executorService.shutdown();
        }
    }

    private boolean isPdfIndexAvailable() {
        boolean isAvailable = false;
        try (SQLiteDatabase db = dbHelper.getReadableDatabase();
             Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM " + PdfIndexDatabaseHelper.TABLE_NAME, null)) {
            if (cursor.moveToFirst()) {
                isAvailable = cursor.getInt(0) > 0;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return isAvailable;
    }

    // -------------------- Load from DB --------------------

    private void loadFiles() {
        swipeRefreshLayout.setRefreshing(true);
        executorService.execute(() -> {
            pdfFiles.clear();
            String orderBy;
            switch (sorting) {
                case 0: orderBy = PdfIndexDatabaseHelper.COLUMN_NAME + " COLLATE NOCASE ASC"; break;
                case 1: orderBy = PdfIndexDatabaseHelper.COLUMN_NAME + " COLLATE NOCASE DESC"; break;
                case 2: orderBy = PdfIndexDatabaseHelper.COLUMN_MODIFIED + " DESC"; break;
                case 3: orderBy = PdfIndexDatabaseHelper.COLUMN_MODIFIED + " ASC"; break;
                case 4: orderBy = PdfIndexDatabaseHelper.COLUMN_SIZE + " DESC"; break;
                case 5: orderBy = PdfIndexDatabaseHelper.COLUMN_SIZE + " ASC"; break;
                default: orderBy = PdfIndexDatabaseHelper.COLUMN_MODIFIED + " DESC";
            }
            try (SQLiteDatabase db = dbHelper.getReadableDatabase();

                 Cursor cursor = db.query(
                         PdfIndexDatabaseHelper.TABLE_NAME,
                         null,
                         null,
                         null,
                         null,
                         null,
                         orderBy)) {
                while (cursor.moveToNext()) {
                    String path = cursor.getString(cursor.getColumnIndexOrThrow(PdfIndexDatabaseHelper.COLUMN_PATH));
                    File file = new File(path);
                    if (file.exists()) {
                        pdfFiles.add(file);
                    }
                }
            }

            mainHandler.post(() -> {
                if (!isAdded()) return;
                displayPdfFiles();
                swipeRefreshLayout.setRefreshing(false);

            });

        });
    }

    private void displayPdfFiles() {
        listAdapter = new ListAdapter(requireContext(), pdfFiles);
        pdfRecyclerView.setAdapter(listAdapter);
        initialMessageLayout.setVisibility(View.GONE);
        pdfRecyclerView.setVisibility(View.VISIBLE);
    }

    // -------------------- Scan & Index --------------------

    private void scheduleLoadingPdfFiles() {
        swipeRefreshLayout.setRefreshing(true);
        pdfRecyclerView.setVisibility(View.GONE);

        mainHandler.postDelayed(() -> executorService.execute(() -> {
            File root = Environment.getExternalStorageDirectory();
            List<File> foundPdfs = findPdfFiles(root);

            pdfFiles.clear();
            SQLiteDatabase db = dbHelper.getWritableDatabase();


            db.delete(PdfIndexDatabaseHelper.TABLE_NAME, null, null);


            for (File file : foundPdfs) {
                pdfFiles.add(file);

                ContentValues values = new ContentValues();
                values.put(PdfIndexDatabaseHelper.COLUMN_PATH, file.getAbsolutePath());
                values.put(PdfIndexDatabaseHelper.COLUMN_NAME, file.getName());
                values.put(PdfIndexDatabaseHelper.COLUMN_MODIFIED, file.lastModified());
                values.put(PdfIndexDatabaseHelper.COLUMN_SIZE, file.length());
                db.insertWithOnConflict(PdfIndexDatabaseHelper.TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_IGNORE);

            }

            db.close();
            loadFiles();

        }), 500);
    }

    private List<File> findPdfFiles(File dir) {
        List<File> pdfList = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    pdfList.addAll(findPdfFiles(file));
                } else if (file.getName().toLowerCase().endsWith(".pdf")) {
                    pdfList.add(file);
                }
            }
        }
        return pdfList;
    }
    private void applyFilter(String query) {
        if (pdfFiles == null || pdfFiles.isEmpty()) return;

        List<File> filteredList = new ArrayList<>();
        for (File file : pdfFiles) {
            String name = file.getName().toLowerCase();
            if (name.contains(query.toLowerCase())) {
                filteredList.add(file);
            }
        }

        if (listAdapter != null) {
            listAdapter.updateList(filteredList);
        }
    }
    @Override
    public void onQueryChange(String query) {
        applyFilter(query);
    }
    private void showRefreshConfirmationDialog() {
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Confirm Refresh")
                .setMessage("Are you sure you want to refresh the files? This will take time.")
                .setPositiveButton("Refresh", (dialog, which) -> {
                    scheduleLoadingPdfFiles();
                })
                .setNegativeButton("Cancel", (dialog, which) -> {
                    dialog.dismiss();
                    // Stop the refreshing animation when cancelled
                    if (swipeRefreshLayout != null) {
                        swipeRefreshLayout.setRefreshing(false);
                    }
                })
                .setOnCancelListener(dialog -> {
                    // Also handle when dialog is cancelled by back press or outside touch
                    if (swipeRefreshLayout != null) {
                        swipeRefreshLayout.setRefreshing(false);
                    }
                })
                .show();
    }





    @Override
    public void onSortRequested(int sortType) {
        this.sorting = sortType;
        loadFiles(); // reload with new sort order
    }


}