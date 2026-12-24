package com.miqu.android.thalamus.homewidget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import com.miqu.android.thalamus.R;
import com.miqu.android.thalamus.ThalamusContract;
import com.miqu.android.thalamus.assistant.VoicePlateActivity;

public class ThalamusWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            PendingIntent searchPendingIntent = createMainIntent(
                    context,
                    appWidgetId * 10 + 1,
                    ThalamusContract.ACTION_WIDGET_SEARCH,
                    "WIDGET_ACTION_SEARCH"
            );

            Intent voiceIntent = new Intent(context, VoicePlateActivity.class);
            voiceIntent.setAction(Intent.ACTION_VOICE_COMMAND);
            voiceIntent.putExtra(ThalamusContract.EXTRA_FROM_WIDGET, true);
            voiceIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent voicePendingIntent = PendingIntent.getActivity(
                    context,
                    appWidgetId * 10 + 2,
                    voiceIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
            );

            PendingIntent lensPendingIntent = createMainIntent(
                    context,
                    appWidgetId * 10 + 3,
                    ThalamusContract.ACTION_WIDGET_LENS,
                    "WIDGET_ACTION_LENS"
            );

            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_home_search);
            views.setOnClickPendingIntent(R.id.widget_pill_container, searchPendingIntent);
            views.setOnClickPendingIntent(R.id.search_widget_text_view, searchPendingIntent);
            views.setOnClickPendingIntent(R.id.widget_mic_icon, voicePendingIntent);
            views.setOnClickPendingIntent(R.id.widget_lens_icon, lensPendingIntent);
            appWidgetManager.updateAppWidget(appWidgetId, views);
        }
    }

    private static PendingIntent createMainIntent(
            Context context,
            int requestCode,
            String action,
            String widgetActionExtra) {
        Intent intent = new Intent(context, VoicePlateActivity.class);
        intent.setAction(action);
        intent.putExtra("WIDGET_ACTION", widgetActionExtra);
        intent.putExtra(ThalamusContract.EXTRA_FROM_WIDGET, true);
        if ("WIDGET_ACTION_LENS".equals(widgetActionExtra)) {
            intent.putExtra(VoicePlateActivity.EXTRA_OPEN_IMAGE_PICKER, true);
        } else if ("WIDGET_ACTION_SEARCH".equals(widgetActionExtra)) {
            intent.putExtra(VoicePlateActivity.EXTRA_OPEN_SEARCH, true);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }
}
