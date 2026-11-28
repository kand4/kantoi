package com.kantoi.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.telecom.TelecomManager;
import android.util.Log;

/**
 * Penerima Rasmi Panggilan Terlepas Android Telecom (ACTION_SHOW_MISSED_CALLS_NOTIFICATION).
 *
 * PENTING: Menurut seni bina Android Telecom (MissedCallNotifierImpl), sistem OS hanya
 * menyerahkan pengurusan notifikasi dan lencana panggilan terlepas kepada Default Phone App
 * sekiranya aplikasi tersebut mengisytiharkan BroadcastReceiver untuk tindakan
 * "android.telecom.action.SHOW_MISSED_CALLS_NOTIFICATION".
 *
 * Tanpa penerima ini di AndroidManifest.xml, Android Telecom akan melakukan fallback
 * kepada aplikasi Phone asal (stock dialer) dan memaparkan nombor lencana pada ikon Phone asal!
 */
public class KantoiMissedCallReceiver extends BroadcastReceiver {
    private static final String TAG = "KantoiMissedCallRcvr";

    public static final String ACTION_MISSED_CALL_DISMISSED = "com.kantoi.app.ACTION_MISSED_CALL_DISMISSED";
    public static final String ACTION_MISSED_CALL_MARK_READ = "com.kantoi.app.ACTION_MISSED_CALL_MARK_READ";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        final String action = intent.getAction();
        final Context appContext = context.getApplicationContext();

        if (TelecomManager.ACTION_SHOW_MISSED_CALLS_NOTIFICATION.equals(action)) {
            final int telecomCount = intent.getIntExtra(TelecomManager.EXTRA_NOTIFICATION_COUNT, -1);
            final String phoneNumber = intent.getStringExtra(TelecomManager.EXTRA_NOTIFICATION_PHONE_NUMBER);
            Log.i(TAG, "Telecom SHOW_MISSED_CALLS_NOTIFICATION diterima: count=" + telecomCount + ", number=" + phoneNumber);

            KantoiBadgeManager.registerCallLogObserver(appContext);

            if (telecomCount >= 0) {
                // Kemaskini lencana dan notifikasi serta-merta secara segerak sebelum proses latar belakang dibekukan OS
                KantoiBadgeManager.updateBadgeWithCount(appContext, telecomCount, phoneNumber);
            }

            // Gunakan goAsync() supaya proses latar belakang kekal aktif sehingga semakan CallLog selesai
            final PendingResult pendingResult = goAsync();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (telecomCount < 0) {
                            Thread.sleep(400);
                            KantoiBadgeManager.updateBadgeSync(appContext, phoneNumber);
                        } else if (telecomCount > 0) {
                            // Pastikan juga CallLog disegerakkan sekiranya bilangan CallLog lebih terkini
                            Thread.sleep(400);
                            int callLogCount = KantoiBadgeManager.getUnreadMissedCallsCount(appContext);
                            if (callLogCount > telecomCount) {
                                KantoiBadgeManager.updateBadgeWithCount(appContext, callLogCount, phoneNumber);
                            }
                        }
                    } catch (Throwable t) {
                        Log.e(TAG, "Ralat goAsync SHOW_MISSED_CALLS_NOTIFICATION: " + t.getMessage());
                    } finally {
                        try {
                            pendingResult.finish();
                        } catch (Throwable ignored) {}
                    }
                }
            }).start();

        } else if (ACTION_MISSED_CALL_DISMISSED.equals(action) || ACTION_MISSED_CALL_MARK_READ.equals(action)) {
            Log.i(TAG, "Notifikasi panggilan terlepas dibersihkan/ditanda dibaca: " + action);
            final PendingResult pendingResult = goAsync();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        KantoiBadgeManager.markMissedCallsAsReadSync(appContext);
                    } catch (Throwable t) {
                        Log.e(TAG, "Ralat markMissedCallsAsReadSync: " + t.getMessage());
                    } finally {
                        try {
                            pendingResult.finish();
                        } catch (Throwable ignored) {}
                    }
                }
            }).start();
        }
    }
}
