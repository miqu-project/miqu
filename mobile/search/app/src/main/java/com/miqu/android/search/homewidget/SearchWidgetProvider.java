package com.miqu.android.search.homewidget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import com.miqu.android.search.R;
import com.miqu.android.search.main.MainActivity;


public class SearchWidgetProvider extends AppWidgetProvider {


    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int appWidgetId : appWidgetIds) {
            Intent intentOnTextViewClick = new Intent(context, MainActivity.class);

            intentOnTextViewClick.putExtra("WIDGET_ACTION","WIDGET_ACTION_SEARCH");
            PendingIntent pendingIntentForMainActivity = PendingIntent.getActivity(context, 0, intentOnTextViewClick, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);



            Intent voiceIntent =  new Intent(Intent.ACTION_VOICE_COMMAND);
            PendingIntent pendingVoiceIntent = PendingIntent.getActivity(context, 1,    voiceIntent,PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);



            Intent intentLensAction = new Intent(context, MainActivity.class);
            intentLensAction.putExtra("WIDGET_ACTION","WIDGET_ACTION_LENS");
            PendingIntent pendingIntentForLensAction = PendingIntent.getActivity(context, 2,  intentLensAction, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);


            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_home_search);
            views.setOnClickPendingIntent(R.id.search_widget_text_view, pendingIntentForMainActivity);
            views.setOnClickPendingIntent(R.id.widget_mic_icon, pendingVoiceIntent);
            views.setOnClickPendingIntent(R.id.widget_lens_icon, pendingIntentForLensAction);
            appWidgetManager.updateAppWidget(appWidgetId, views);
        }
    }
}

