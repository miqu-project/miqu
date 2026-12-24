package com.miqu.android.thalamus.assistant.command;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.annotation.NonNull;

import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.service.ProcessInputService;

import java.util.Arrays;

/**
 * Executes scripts inside Termux using the user-configured directory under Termux home.
 * Format: {@code termux-<script>-<arg1>-<arg2>-...}
 */
public final class TermuxCommandRunner {

    private static final String TAG = "TermuxCommandRunner";
    private static final String TERMUX_HOME = "/data/data/com.termux/files/home/";

    public interface Callback {
        void onError(@NonNull String message);
    }

    private TermuxCommandRunner() {
    }

    public static void run(@NonNull Context context, @NonNull String query, @NonNull Callback callback) {
        String[] parts = query.trim().split("-");
        if (parts.length < 2 || parts[1].trim().isEmpty()) {
            callback.onError("Termux format: termux-<script>-<arg1>-...");
            return;
        }
        String executable = parts[1].trim();
        String[] args = Arrays.copyOfRange(parts, 2, parts.length);

        String scriptDir = resolveScriptDir(context);
        String workingDirectory = TERMUX_HOME + scriptDir;
        String scriptPath = workingDirectory + "/" + executable;

        Intent resultIntent = new Intent(context, ProcessInputService.class);
        PendingIntent pendingIntent = PendingIntent.getService(
                context,
                0,
                resultIntent,
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);

        Intent intent = new Intent();
        intent.setClassName("com.termux", "com.termux.app.RunCommandService");
        intent.setAction("com.termux.RUN_COMMAND");
        intent.putExtra("com.termux.RUN_COMMAND_WORKDIR", workingDirectory);
        intent.putExtra("com.termux.RUN_COMMAND_PATH", scriptPath);
        intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args);
        intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        intent.putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0");
        intent.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", pendingIntent);
        try {
            context.startService(intent);
        } catch (Exception e) {
            Log.e(TAG, "Failed to start Termux command", e);
            callback.onError("Unable to run Termux command: " + e.getMessage());
        }
    }

    @NonNull
    public static String resolveScriptDir(@NonNull Context context) {
        SharedPreferences prefs = context.getSharedPreferences(
                ThalamusContract.PREFS_SETTINGS, Context.MODE_PRIVATE);
        String raw = prefs.getString(
                ThalamusContract.KEY_TERMUX_SCRIPT_DIR,
                ThalamusContract.DEFAULT_TERMUX_SCRIPT_DIR);
        if (raw == null) {
            return ThalamusContract.DEFAULT_TERMUX_SCRIPT_DIR;
        }
        String cleaned = raw.trim().replaceAll("^/+|/+$", "");
        return cleaned.isEmpty() ? ThalamusContract.DEFAULT_TERMUX_SCRIPT_DIR : cleaned;
    }
}
