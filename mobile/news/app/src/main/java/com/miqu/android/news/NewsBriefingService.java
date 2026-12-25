package com.miqu.android.news;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.util.List;

/**
 * Headless foreground service that fetches the configured news briefing and
 * sends the formatted result back to Thalamus via {@code ACTION_ECOSYSTEM_FEEDBACK}.
 */
public class NewsBriefingService extends Service {

    private static final String TAG = "NewsBriefingService";

    public static final String ACTION_GET_BRIEFING =
            "com.miqu.android.news.ACTION_GET_BRIEFING";

    private static final String THALAMUS_PACKAGE = "com.miqu.android.thalamus";
    private static final String THALAMUS_FEEDBACK_ACTION =
            "com.miqu.android.thalamus.assistant.ACTION_ECOSYSTEM_FEEDBACK";
    private static final String THALAMUS_FEEDBACK_SOURCE = "News";

    private static final String CHANNEL_ID = "news_briefing_channel";
    private static final int NOTIFICATION_ID = 4101;
    private static final int MAX_SUMMARY_CHARS = 140;

    private NewsFetcher newsFetcher;
    private int activeRequests = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        ensureNotificationChannel();
        newsFetcher = new NewsFetcher(this);
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (intent == null || !ACTION_GET_BRIEFING.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        startForegroundCompat();
        activeRequests++;

        newsFetcher.fetchBriefingAsync(new NewsFetcher.BriefingCallback() {
            @Override
            public void onBriefingReady(
                    List<NewsArticle> articles,
                    String sourceLabel,
                    boolean includeSummary) {
                boolean isAll = NewsFetcher.BRIEFING_SOURCE_ALL.equals(
                        NewsFetcher.getBriefingSourceId(NewsBriefingService.this));
                String formatted = formatBriefing(articles, sourceLabel, includeSummary, isAll);
                sendAssistantFeedback("ok", formatted);
                finishRequest(startId);
            }

            @Override
            public void onError(String message) {
                sendAssistantFeedback("error",
                        message != null && !message.trim().isEmpty()
                                ? message.trim()
                                : "Could not load news briefing.");
                finishRequest(startId);
            }
        });

        return START_NOT_STICKY;
    }

    private void finishRequest(int startId) {
        activeRequests = Math.max(0, activeRequests - 1);
        if (activeRequests == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf(startId);
        }
    }

    private void startForegroundCompat() {
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.news)
                .setContentTitle("News briefing")
                .setContentText("Fetching top headlines...")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setSilent(true)
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager == null) return;
            NotificationChannel existing = manager.getNotificationChannel(CHANNEL_ID);
            if (existing == null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        "News briefing",
                        NotificationManager.IMPORTANCE_LOW);
                channel.setDescription("Shown briefly while fetching a news briefing for Thalamus");
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }
        }
    }

    private void sendAssistantFeedback(@NonNull String status, @NonNull String message) {
        try {
            Intent feedback = new Intent(THALAMUS_FEEDBACK_ACTION);
            feedback.setPackage(THALAMUS_PACKAGE);
            feedback.putExtra("source", THALAMUS_FEEDBACK_SOURCE);
            feedback.putExtra("status", status);
            feedback.putExtra("message", message);
            feedback.putExtra("close_assistant", false);
            sendBroadcast(feedback);
        } catch (Exception e) {
            Log.w(TAG, "Failed to send news briefing feedback to Thalamus", e);
        }
    }

    @NonNull
    static String formatBriefing(
            @NonNull List<NewsArticle> articles,
            @NonNull String sourceLabel,
            boolean includeSummary,
            boolean showPerItemSource) {
        StringBuilder sb = new StringBuilder();
        sb.append("News briefing (").append(sourceLabel).append("):\n");
        for (int i = 0; i < articles.size(); i++) {
            NewsArticle article = articles.get(i);
            sb.append(i + 1).append(". ").append(article.getTitle().trim());
            if (showPerItemSource && article.getSource() != null && !article.getSource().trim().isEmpty()) {
                sb.append(" — ").append(article.getSource().trim());
            }
            if (includeSummary && article.getDescription() != null) {
                String summary = truncateCleanly(article.getDescription().trim(), MAX_SUMMARY_CHARS);
                if (!summary.isEmpty()) {
                    sb.append("\n   ").append(summary);
                }
            }
            if (i < articles.size() - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    @NonNull
    private static String truncateCleanly(@NonNull String text, int maxChars) {
        String collapsed = text.replaceAll("\\s+", " ").trim();
        if (collapsed.length() <= maxChars) {
            return collapsed;
        }
        int cut = collapsed.lastIndexOf(' ', maxChars);
        if (cut < maxChars / 2) {
            cut = maxChars;
        }
        return collapsed.substring(0, cut).trim() + "…";
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (newsFetcher != null) {
            newsFetcher.shutdown();
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
