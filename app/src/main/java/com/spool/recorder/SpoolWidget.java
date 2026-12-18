package com.spool.recorder;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Widget d'écran d'accueil : ● ouvre Spool et lance une prise, ▶ lit ou met en pause la bande. */
public class SpoolWidget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        int fl = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(c, 10,
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), fl);
        PendingIntent rec = PendingIntent.getActivity(c, 11,
                new Intent(c, MainActivity.class).setAction(MainActivity.ACTION_REC)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), fl);
        PendingIntent play = PendingIntent.getForegroundService(c, 12,
                new Intent(c, PlaybackService.class).setAction(PlaybackService.ACTION_TOGGLE), fl);
        for (int id : ids) {
            RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
            v.setOnClickPendingIntent(R.id.w_root, open);
            v.setOnClickPendingIntent(R.id.w_reel, open);
            v.setOnClickPendingIntent(R.id.w_rec, rec);
            v.setOnClickPendingIntent(R.id.w_play, play);
            m.updateAppWidget(id, v);
        }
    }
}
