package com.kantoi.app;

import android.Manifest;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;

/**
 * Widget Ikon Pintas 1x1 KANTOI dengan Lencana Nombor Panggilan Terlepas Masa-Nyata.
 * Direka khas untuk memaparkan bulatan merah bernombor (1, 3, 5, 99+) secara terus pada
 * skrin utama peranti Android termasuk pelancar OEM yang menyekat nombor pada ikon sideload
 * (seperti Oppo / Realme ColorOS).
 */
public class KantoiBadgeWidgetProvider extends AppWidgetProvider {
    private static final String PREFS_NAME = "kantoi_badge_prefs";
    private static final String KEY_WIDGET_COUNT = "last_widget_badge_count";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        if (context == null || appWidgetManager == null || appWidgetIds == null) return;
        int count = getSavedOrLiveCount(context);
        for (int widgetId : appWidgetIds) {
            RemoteViews views = buildRemoteViews(context, count);
            appWidgetManager.updateAppWidget(widgetId, views);
        }
    }

    @Override
    public void onEnabled(Context context) {
        super.onEnabled(context);
        KantoiBadgeManager.updateBadge(context);
    }

    public static void updateWidgetsWithCount(Context context, int count) {
        if (context == null) return;
        try {
            int safeCount = Math.max(0, count);
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putInt(KEY_WIDGET_COUNT, safeCount).apply();

            AppWidgetManager awm = AppWidgetManager.getInstance(context);
            if (awm == null) return;
            ComponentName cn = new ComponentName(context, KantoiBadgeWidgetProvider.class);
            int[] ids = awm.getAppWidgetIds(cn);
            if (ids != null && ids.length > 0) {
                RemoteViews views = buildRemoteViews(context, safeCount);
                awm.updateAppWidget(ids, views);
            }
        } catch (Throwable ignored) {}
    }

    public static boolean hasActiveWidgets(Context context) {
        if (context == null) return false;
        try {
            AppWidgetManager awm = AppWidgetManager.getInstance(context);
            if (awm == null) return false;
            int[] ids = awm.getAppWidgetIds(new ComponentName(context, KantoiBadgeWidgetProvider.class));
            return ids != null && ids.length > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int getSavedOrLiveCount(Context context) {
        if (KantoiBadgeManager.isTestBadgeMode()) {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            return prefs.getInt(KEY_WIDGET_COUNT, 0);
        }
        if (context.checkCallingOrSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
            return KantoiBadgeManager.getUnreadMissedCallsCount(context);
        }
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getInt(KEY_WIDGET_COUNT, 0);
    }

    private static RemoteViews buildRemoteViews(Context context, int count) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_kantoi_badge);

        if (count > 0) {
            String badgeText = count > 99 ? "99+" : String.valueOf(count);
            views.setTextViewText(R.id.tv_widget_badge, badgeText);
            views.setViewVisibility(R.id.tv_widget_badge, View.VISIBLE);
        } else {
            views.setViewVisibility(R.id.tv_widget_badge, View.GONE);
        }

        Intent launchIntent = new Intent(context, MainActivity.class);
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        launchIntent.putExtra("target_tab", 0);
        launchIntent.putExtra("from_widget", true);

        int pFlags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pFlags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(context, 8890, launchIntent, pFlags);
        views.setOnClickPendingIntent(R.id.widget_root, pi);

        return views;
    }
}
