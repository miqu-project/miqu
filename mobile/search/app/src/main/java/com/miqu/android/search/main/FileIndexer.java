package com.miqu.android.search.main;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FileIndexer {

    private static final String TAG = "FileIndexer";
    private static final String DATABASE_NAME = "files_index.db";
    private static final int DATABASE_VERSION = 1;
    private static final String TABLE_NAME = "files";
    public static final String COLUMN_NAME = "name";  // Adjust to your actual column name
    public static final String COLUMN_PATH = "path";  // Adjust to your actual column name

    private static final String CHANNEL_ID = "file_indexer_channel";
    private static final int NOTIFICATION_REQUEST_CODE = 100;

    private final Context context;
    private final SQLiteDatabase database;
    private final NotificationManager notificationManager;
    private final ExecutorService executorService;
    private final Handler mainHandler;

    public FileIndexer(Context context) {
        this.context = context;
        this.database = new DatabaseHelper(context).getWritableDatabase();
        this.notificationManager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        this.executorService = Executors.newSingleThreadExecutor();  // Single-threaded executor
        this.mainHandler = new Handler(Looper.getMainLooper());
        setupNotificationChannel();
    }

    // Database Helper Class
    private static class DatabaseHelper extends SQLiteOpenHelper {

        public DatabaseHelper(Context context) {
            super(context, DATABASE_NAME, null, DATABASE_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            String createTable = "CREATE TABLE " + TABLE_NAME + " (" +
                    COLUMN_NAME + " TEXT, " +
                    COLUMN_PATH + " TEXT PRIMARY KEY)";
            db.execSQL(createTable);
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            db.execSQL("DROP TABLE IF EXISTS " + TABLE_NAME);
            onCreate(db);
        }
    }

    // Method to set up notification channel
    private void setupNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    "File Indexer Progress",
                    NotificationManager.IMPORTANCE_LOW
            );
            notificationManager.createNotificationChannel(channel);
        }
    }

    // Method to request notification permission for Android 13+
    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context instanceof Activity
                && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions((Activity) context,
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_REQUEST_CODE);
        }
    }

    public boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    // Async method to start indexing files
    public void startIndexing() {
        startIndexing(null);
    }

    public void startIndexing(@Nullable Runnable onComplete) {
        // Request notification permission before posting any notifications
        requestNotificationPermission();

        executorService.execute(() -> {
            // Index internal storage
            File internalStorage = Environment.getExternalStorageDirectory();
            if (internalStorage.exists() && internalStorage.canRead()) {
                indexDirectory(internalStorage, 0);
            } else {
                Log.e(TAG, "Internal storage is not accessible.");
            }

            // Index external SD card
            File externalSdCard = getExternalSdCardPath();
            if (externalSdCard != null && externalSdCard.exists() && externalSdCard.canRead()) {
                indexDirectory(externalSdCard, 0);
            } else {
                Log.e(TAG, "External SD card is not accessible.");
            }

            mainHandler.post(() -> {
                cancelNotification();
                if (onComplete != null) {
                    onComplete.run();
                }
            });
        });
    }

    // Helper method to find the external SD card path
    private File getExternalSdCardPath() {
        File[] externalDirs = ContextCompat.getExternalFilesDirs(context, null);
        if (externalDirs.length > 1 && externalDirs[1] != null) {
            return new File(externalDirs[1].getAbsolutePath().split("/Android")[0]);
        }
        return null;
    }

    // Recursive method to index each file in the directory
    private int indexDirectory(File directory, int fileCount) {
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    fileCount = indexDirectory(file, fileCount); // Recurse into subdirectories
                } else {
                    addFileToDatabase(file.getName(), file.getAbsolutePath());
                    fileCount++;

                    // Update progress notification every 100 files
                    if (fileCount % 100 == 0) {
                        final int progressCount = fileCount;
                        mainHandler.post(() -> showNotification("Indexed " + progressCount + " files so far..."));
                    }
                }
            }
        }
        return fileCount;
    }

    // Method to insert a file into the database
    private void addFileToDatabase(String name, String path) {
        ContentValues values = new ContentValues();
        values.put(COLUMN_NAME, name);
        values.put(COLUMN_PATH, path);

        try {
            database.insertWithOnConflict(TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_IGNORE);
        } catch (Exception e) {
            Log.e(TAG, "Error inserting file into database: " + e.getMessage());
        }
    }

    // Method to show notification
    private void showNotification(String contentText) {
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("File Indexer")
                .setContentText(contentText)
                .setProgress(0, 0, true)
                .setOngoing(true)
                .build();
        notificationManager.notify(1, notification);
    }

    // Method to cancel the notification
    private void cancelNotification() {
        notificationManager.cancel(1);
    }

    // Method to get the total count of indexed files
    public int getFileCount() {
        int count = 0;
        String countQuery = "SELECT COUNT(*) FROM " + TABLE_NAME;
        try (Cursor cursor = database.rawQuery(countQuery, null)) {
            if (cursor.moveToFirst()) {
                count = cursor.getInt(0); // Get the count from the first column
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getting file count: " + e.getMessage());
        }
        return count;
    }

    // Method to retrieve suggestions based on a query
    public Cursor getSuggestions(String query) {
        String selection = COLUMN_NAME + " LIKE ?";
        String[] selectionArgs = new String[]{query};

        return database.query(TABLE_NAME, new String[]{COLUMN_NAME, COLUMN_PATH}, selection, selectionArgs, null, null, null);
    }




    // Close the database and cancel notifications when done
    public void close() {
        database.close();
        cancelNotification();
        executorService.shutdown();
    }
}
