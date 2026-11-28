package com.kantoi.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.CallLog;
import android.provider.Settings;
import android.telecom.TelecomManager;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Pengurus Lencana Notifikasi KANTOI (Launcher Icon Badge Manager)
 * Mengendalikan paparan bilangan panggilan terlepas (missed calls count)
 * pada ikon aplikasi di pelancar Android (Pixel, Samsung One UI, Xiaomi HyperOS,
 * Huawei EMUI, Oppo/Realme ColorOS, Vivo FuntouchOS, Sony Xperia, dsb).
 */
public class KantoiBadgeManager {
    private static final String TAG = "KantoiBadgeManager";
    public static final String BADGE_CHANNEL_ID = "kantoi_missed_calls_v4";
    public static final int BADGE_NOTIFICATION_ID = 888101;

    private static ContentObserver sCallLogObserver = null;
    private static volatile boolean sIsTestBadgeMode = false;

    public static boolean isTestBadgeMode() {
        return sIsTestBadgeMode;
    }

    public static void clearTestBadgeMode() {
        sIsTestBadgeMode = false;
    }

    public static synchronized String getOrCreateInternalNonce(Context context) {
        if (context == null) return "";
        SharedPreferences prefs = context.getApplicationContext().getSharedPreferences("kantoi_badge_prefs", Context.MODE_PRIVATE);
        String nonce = prefs.getString("internal_receiver_nonce", null);
        if (nonce == null || nonce.isEmpty()) {
            nonce = UUID.randomUUID().toString();
            prefs.edit().putString("internal_receiver_nonce", nonce).apply();
        }
        return nonce;
    }

    /**
     * Memastikan Saluran Notifikasi Lencana Disediakan dengan Betul.
     * PENTING: Pada ColorOS (Oppo/Realme), saluran dengan setSound(null, null)
     * diklasifikasikan sebagai 'Notifikasi Senyap' dan ColorOS mematikan lencana ikon secara lalai!
     * Oleh itu saluran MESTI mempunyai IMPORTANCE_HIGH dan nada notifikasi rasmi.
     */
    private static void ensureBadgeChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                // Padam saluran lama yang mungkin beku dengan konfigurasi senyap oleh OS
                try { nm.deleteNotificationChannel("kantoi_badge_channel"); } catch (Throwable ignored) {}
                try { nm.deleteNotificationChannel("kantoi_badge_channel_v2"); } catch (Throwable ignored) {}

                NotificationChannel existing = nm.getNotificationChannel(BADGE_CHANNEL_ID);
                if (existing == null || existing.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) {
                    NotificationChannel channel = new NotificationChannel(
                        BADGE_CHANNEL_ID,
                        "Panggilan Terlepas (Lencana Ikon)",
                        NotificationManager.IMPORTANCE_HIGH // WAJIB TINGGI supaya ColorOS & Android tidak anggap notifikasi senyap
                    );
                    channel.setDescription("Memaparkan notifikasi panggilan terlepas dan lencana nombor pada ikon pelancar KANTOI");
                    channel.setShowBadge(true); // Membenarkan nombor pada ikon pelancar
                    channel.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);

                    try {
                        Uri defaultSound = Settings.System.DEFAULT_NOTIFICATION_URI;
                        AudioAttributes audioAttr = new AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .build();
                        channel.setSound(defaultSound, audioAttr);
                    } catch (Throwable ignored) {}

                    channel.enableVibration(true);
                    channel.enableLights(true);
                    nm.createNotificationChannel(channel);
                }
            }
        }
    }

    /**
     * Daftarkan ContentObserver pada CallLog.Calls.CONTENT_URI untuk mengesan sebarang
     * kemasukan panggilan terlepas atau perubahan status panggilan secara masa-nyata (real-time).
     */
    public static synchronized void registerCallLogObserver(final Context context) {
        if (context == null) return;
        if (sCallLogObserver != null) return; // Sudah didaftarkan
        if (context.checkCallingOrSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            final Context appContext = context.getApplicationContext();
            final Handler handler = new Handler(Looper.getMainLooper());
            sCallLogObserver = new ContentObserver(handler) {
                @Override
                public void onChange(boolean selfChange) {
                    onChange(selfChange, null);
                }

                @Override
                public void onChange(boolean selfChange, Uri uri) {
                    super.onChange(selfChange, uri);
                    Log.d(TAG, "CallLog berubah (real-time), mengemaskini lencana...");
                    // Debounce 350ms agar sistem selesai menulis entri CallLog sepenuhnya
                    handler.removeCallbacksAndMessages(null);
                    handler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            updateBadge(appContext);
                        }
                    }, 350);
                }
            };
            appContext.getContentResolver().registerContentObserver(
                CallLog.Calls.CONTENT_URI,
                true,
                sCallLogObserver
            );
            Log.i(TAG, "ContentObserver CallLog berjaya didaftarkan untuk pemantauan lencana.");
        } catch (Throwable t) {
            Log.e(TAG, "Gagal mendaftar CallLog ContentObserver: " + t.getMessage());
        }
    }

    /**
     * Nyahdaftar ContentObserver CallLog apabila perkhidmatan ditamatkan
     */
    public static synchronized void unregisterCallLogObserver(Context context) {
        if (sCallLogObserver != null && context != null) {
            try {
                context.getApplicationContext().getContentResolver().unregisterContentObserver(sCallLogObserver);
                sCallLogObserver = null;
                Log.i(TAG, "ContentObserver CallLog berjaya dinyahdaftar.");
            } catch (Throwable ignored) {}
        }
    }

    /**
     * Dapatkan jumlah panggilan terlepas yang belum dilihat dari CallLog Android
     */
    public static int getUnreadMissedCallsCount(Context context) {
        if (context == null) return 0;
        if (context.checkCallingOrSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return 0;
        }

        int count = 0;
        Cursor cursor = null;
        try {
            String selection = CallLog.Calls.TYPE + " = " + CallLog.Calls.MISSED_TYPE + " AND (" + CallLog.Calls.IS_READ + " = 0 OR " + CallLog.Calls.NEW + " = 1)";
            cursor = context.getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                new String[] { CallLog.Calls._ID },
                selection,
                null,
                null
            );
            if (cursor != null) {
                count = cursor.getCount();
            }
        } catch (Throwable t) {
            // Fallback sekiranya IS_READ tidak disokong pada sesetengah binaan OEM tersuai
            try {
                if (cursor != null) {
                    cursor.close();
                    cursor = null;
                }
                cursor = context.getContentResolver().query(
                    CallLog.Calls.CONTENT_URI,
                    new String[] { CallLog.Calls._ID },
                    CallLog.Calls.TYPE + " = " + CallLog.Calls.MISSED_TYPE + " AND " + CallLog.Calls.NEW + " = 1",
                    null,
                    null
                );
                if (cursor != null) {
                    count = cursor.getCount();
                }
            } catch (Throwable t2) {
                Log.e(TAG, "Ralat mengira panggilan terlepas: " + t2.getMessage());
            }
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return count;
    }

    /**
     * Semak sama ada kebenaran notifikasi sistem (termasuk lencana pelancar) dibenarkan oleh pengguna/OS
     */
    public static boolean areNotificationsAllowed(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= 33) {
            if (context.checkCallingOrSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        try {
            NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                return nm.areNotificationsEnabled();
            }
        } catch (Throwable ignored) {}
        return true;
    }

    /**
     * Dapatkan maklumat ringkas pemanggil terakhir daripada rekod panggilan terlepas yang belum dibaca
     */
    private static String[] getLatestUnreadMissedCallInfo(Context context) {
        if (context == null) return null;
        if (context.checkCallingOrSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        Cursor cursor = null;
        try {
            String selection = CallLog.Calls.TYPE + " = " + CallLog.Calls.MISSED_TYPE + " AND (" + CallLog.Calls.IS_READ + " = 0 OR " + CallLog.Calls.NEW + " = 1)";
            cursor = context.getContentResolver().query(
                CallLog.Calls.CONTENT_URI,
                new String[] { CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME },
                selection,
                null,
                CallLog.Calls.DATE + " DESC LIMIT 1"
            );
            if (cursor != null && cursor.moveToFirst()) {
                String num = cursor.getString(0);
                String name = cursor.getString(1);
                return new String[] { num, name };
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return null;
    }

    /**
     * Tandakan semua panggilan terlepas sebagai sudah dilihat / dibaca dan bersihkan lencana (Synchronous)
     */
    public static void markMissedCallsAsReadSync(Context context) {
        if (context == null) return;
        sIsTestBadgeMode = false;
        try {
            ContentValues cv = new ContentValues();
            cv.put(CallLog.Calls.IS_READ, 1);
            cv.put(CallLog.Calls.NEW, 0);

            context.getContentResolver().update(
                CallLog.Calls.CONTENT_URI,
                cv,
                CallLog.Calls.TYPE + " = ? AND (" + CallLog.Calls.IS_READ + " = 0 OR " + CallLog.Calls.NEW + " = 1)",
                new String[] { String.valueOf(CallLog.Calls.MISSED_TYPE) }
            );
        } catch (Throwable ignored) {}

        // Kosongkan juga notifikasi panggilan terlepas pada Android Telecom jika KANTOI ialah Default Phone App
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                TelecomManager tm = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
                if (tm != null && context.getPackageName().equals(tm.getDefaultDialerPackage())) {
                    tm.cancelMissedCallsNotification();
                }
            }
        } catch (Throwable ignored) {}

        updateBadgeWithCount(context, 0, null);
    }

    /**
     * Tandakan semua panggilan terlepas sebagai sudah dilihat / dibaca dan bersihkan lencana
     */
    public static void markMissedCallsAsRead(final Context context) {
        if (context == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                markMissedCallsAsReadSync(context);
            }
        }).start();
    }

    /**
     * Kemaskini lencana secara segerak berasaskan bilangan panggilan terlepas semasa di CallLog
     */
    public static void updateBadgeSync(Context context, String latestNumber) {
        if (context == null) return;
        try {
            int count = getUnreadMissedCallsCount(context);
            if (count > 0) {
                sIsTestBadgeMode = false;
            } else if (sIsTestBadgeMode) {
                return;
            }
            updateBadgeWithCount(context, count, latestNumber);
        } catch (Throwable t) {
            Log.e(TAG, "Ralat updateBadgeSync: " + t.getMessage(), t);
        }
    }

    /**
     * Kemaskini lencana pada ikon launcher berasaskan bilangan panggilan terlepas semasa (Asynchronous)
     */
    public static void updateBadge(final Context context) {
        if (context == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                updateBadgeSync(context, null);
            }
        }).start();
    }

    /**
     * Kemaskini nombor lencana secara langsung pada semua pelancar OEM & Standard Android
     */
    public static void updateBadgeWithCount(Context context, int count) {
        updateBadgeWithCount(context, count, null);
    }

    /**
     * Kemaskini nombor lencana dan notifikasi panggilan terlepas rasmi berserta maklumat pemanggil
     */
    public static void updateBadgeWithCount(Context context, int count, String latestNumber) {
        if (context == null) return;
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        ensureBadgeChannel(context);

        if (count <= 0) {
            // Padam notifikasi lencana & widget skrin utama jika tiada panggilan terlepas
            try {
                nm.cancel(BADGE_NOTIFICATION_ID);
            } catch (Throwable ignored) {}
            KantoiBadgeWidgetProvider.updateWidgetsWithCount(context, 0);
            sendAllOemBadges(context, 0, null);
            return;
        }

        // Kemaskini lencana nombor pada Widget Skrin Utama 1x1 serta-merta
        KantoiBadgeWidgetProvider.updateWidgetsWithCount(context, count);

        // Dapatkan butiran pemanggil terlepas terkini untuk notifikasi yang lebih bermakna
        String callerNumber = latestNumber;
        String callerName = null;
        if (callerNumber == null || callerNumber.trim().isEmpty()) {
            String[] info = getLatestUnreadMissedCallInfo(context);
            if (info != null) {
                callerNumber = info[0];
                callerName = info[1];
            }
        }
        String displayBody = "Ketik untuk menyemak log panggilan di KANTOI.";
        if (callerNumber != null && !callerNumber.trim().isEmpty()) {
            String label = (callerName != null && !callerName.trim().isEmpty())
                ? (callerName.trim() + " (" + callerNumber.trim() + ")")
                : callerNumber.trim();
            displayBody = "Daripada: " + label;
        }

        // Bina notifikasi standard Android 8.0+ dengan setShowBadge dan setNumber
        try {
            Intent mainIntent = new Intent(context, MainActivity.class);
            mainIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            mainIntent.putExtra("target_tab", 0); // Buka tab Panggilan
            mainIntent.putExtra("from_missed_notification", true);

            int pFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                pFlags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getActivity(context, 8881, mainIntent, pFlags);

            String internalNonce = getOrCreateInternalNonce(context);

            // DeleteIntent supaya sapuan (swipe) notifikasi turut membersihkan status belum dibaca di Telecom/CallLog
            Intent dismissIntent = new Intent(context, KantoiMissedCallReceiver.class);
            dismissIntent.setAction(KantoiMissedCallReceiver.ACTION_MISSED_CALL_DISMISSED);
            dismissIntent.putExtra(KantoiMissedCallReceiver.EXTRA_INTERNAL_NONCE, internalNonce);
            PendingIntent deletePi = PendingIntent.getBroadcast(context, 8882, dismissIntent, pFlags);

            Notification.Builder builder;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder = new Notification.Builder(context, BADGE_CHANNEL_ID);
            } else {
                builder = new Notification.Builder(context);
            }

            builder.setSmallIcon(R.drawable.ic_stat_call) // Monochrome silhouette icon rasmi
                .setContentTitle(count + " Panggilan Terlepas")
                .setContentText(displayBody)
                .setNumber(count) // Inilah fungsi rasmi Android untuk menetapkan nombor lencana pada ikon launcher
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setDeleteIntent(deletePi)
                .setContentIntent(pi);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                builder.setCategory(Notification.CATEGORY_MISSED_CALL);
                builder.setPriority(Notification.PRIORITY_HIGH);
                builder.setVisibility(Notification.VISIBILITY_PUBLIC);
                builder.setColor(0xFFEF4444);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                builder.setBadgeIconType(Notification.BADGE_ICON_SMALL);
            }

            // Tindakan Pantas Notifikasi: Tanda Dibaca & Panggil Balik
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Intent markReadIntent = new Intent(context, KantoiMissedCallReceiver.class);
                markReadIntent.setAction(KantoiMissedCallReceiver.ACTION_MISSED_CALL_MARK_READ);
                markReadIntent.putExtra(KantoiMissedCallReceiver.EXTRA_INTERNAL_NONCE, internalNonce);
                PendingIntent markReadPi = PendingIntent.getBroadcast(context, 8883, markReadIntent, pFlags);
                builder.addAction(new Notification.Action.Builder(null, "✓ Tanda Dibaca", markReadPi).build());

                if (callerNumber != null && !callerNumber.trim().isEmpty()) {
                    Intent callBackIntent = new Intent(context, DialerActivity.class);
                    callBackIntent.setAction(Intent.ACTION_DIAL);
                    callBackIntent.setData(Uri.parse("tel:" + Uri.encode(callerNumber.trim())));
                    callBackIntent.putExtra("from_missed_callback", true);
                    callBackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    PendingIntent callBackPi = PendingIntent.getActivity(context, 8884, callBackIntent, pFlags);
                    builder.addAction(new Notification.Action.Builder(null, "📞 Panggil Balik", callBackPi).build());
                }
            }

            Notification notif = builder.build();
            nm.notify(BADGE_NOTIFICATION_ID, notif);

            sendAllOemBadges(context, count, notif);
        } catch (Throwable t) {
            Log.e(TAG, "Ralat notify badge: " + t.getMessage(), t);
        }
    }

    /**
     * Menghantar isyarat lencana ke semua antaramuka pelancar OEM (Samsung, Xiaomi, Huawei, Oppo, Vivo, Sony, dsb)
     */
    private static void sendAllOemBadges(Context context, int count, Notification notification) {
        final String pkg = context.getPackageName();
        final String cls = "com.kantoi.app.MainActivity";

        // 1. Samsung One UI / TouchWiz
        try {
            ContentValues cv = new ContentValues();
            cv.put("package", pkg);
            cv.put("class", cls);
            cv.put("badgenumber", count);
            context.getContentResolver().insert(Uri.parse("content://com.sec.badge/apps"), cv);
        } catch (Throwable ignored) {}

        // 2. Xiaomi HyperOS / MIUI
        if (notification != null) {
            try {
                Field field = notification.getClass().getDeclaredField("extraNotification");
                Object extraNotification = field.get(notification);
                Method method = extraNotification.getClass().getDeclaredMethod("setMessageCount", int.class);
                method.invoke(extraNotification, count);
            } catch (Throwable ignored) {}
        }
        try {
            Intent miIntent = new Intent("android.intent.action.APPLICATION_MESSAGE_UPDATE");
            miIntent.putExtra("android.intent.extra.update_application_component_name", pkg + "/" + cls);
            miIntent.putExtra("android.intent.extra.update_application_message_text", String.valueOf(count == 0 ? "" : count));
            context.sendBroadcast(miIntent);
        } catch (Throwable ignored) {}

        // 3. Huawei / Honor (EMUI / MagicOS)
        try {
            Bundle bundle = new Bundle();
            bundle.putString("package", pkg);
            bundle.putString("class", cls);
            bundle.putInt("badgenumber", count);
            context.getContentResolver().call(Uri.parse("content://com.huawei.android.launcher.settings/badge/"), "change_badge", null, bundle);
        } catch (Throwable ignored) {}

        // 4. Oppo / Realme / OnePlus (ColorOS / OxygenOS)
        // PENTING: ColorOS memerlukan nilai -1 untuk memadamkan lencana (clear badge) apabila count <= 0.
        // Jika dihantar 0, framework ColorOS akan mengabaikannya atau mengekalkan lencana lama.
        final int colorOsCount = count > 0 ? count : -1;
        try {
            Bundle extras = new Bundle();
            extras.putInt("app_badge_count", colorOsCount);
            extras.putString("app_badge_packageName", pkg);
            extras.putString("app_badge_className", cls);
            context.getContentResolver().call(Uri.parse("content://com.android.badge/badge"), "setAppBadgeCount", null, extras);
        } catch (Throwable ignored) {}

        try {
            Intent oppoIntent = new Intent("com.oppo.unsettledevent");
            oppoIntent.putExtra("pakeageName", pkg); // Typo rasmi dalam ColorOS framework
            oppoIntent.putExtra("packageName", pkg);
            oppoIntent.putExtra("number", colorOsCount);
            oppoIntent.putExtra("upgradeNumber", colorOsCount);
            oppoIntent.putExtra("componentName", new ComponentName(pkg, cls).flattenToString());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
                oppoIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            }
            context.sendBroadcast(oppoIntent);
        } catch (Throwable ignored) {}

        try {
            Intent oppoCountIntent = new Intent("android.intent.action.OPPO_BADGE_COUNT_UPDATE");
            oppoCountIntent.putExtra("badge_count", colorOsCount);
            oppoCountIntent.putExtra("badge_count_package_name", pkg);
            context.sendBroadcast(oppoCountIntent);
        } catch (Throwable ignored) {}

        // 5. Vivo / iQOO (FuntouchOS / OriginOS)
        try {
            Intent vivoIntent = new Intent("launcher.action.CHANGE_APPLICATION_NOTIFICATION_NUM");
            vivoIntent.putExtra("packageName", pkg);
            vivoIntent.putExtra("className", cls);
            vivoIntent.putExtra("notificationNum", count);
            context.sendBroadcast(vivoIntent);
        } catch (Throwable ignored) {}

        // 6. Sony Xperia Home
        try {
            Intent sonyIntent = new Intent("com.sonyericsson.home.action.UPDATE_BADGE");
            sonyIntent.putExtra("com.sonyericsson.home.intent.extra.badge.PACKAGE_NAME", pkg);
            sonyIntent.putExtra("com.sonyericsson.home.intent.extra.badge.ACTIVITY_NAME", cls);
            sonyIntent.putExtra("com.sonyericsson.home.intent.extra.badge.SHOW_MESSAGE", count > 0);
            sonyIntent.putExtra("com.sonyericsson.home.intent.extra.badge.MESSAGE", String.valueOf(count));
            context.sendBroadcast(sonyIntent);
        } catch (Throwable ignored) {}

        // 7. HTC
        try {
            Intent htcIntent = new Intent("com.htc.launcher.action.UPDATE_SHORTCUT");
            htcIntent.putExtra("packagename", pkg);
            htcIntent.putExtra("count", count);
            context.sendBroadcast(htcIntent);
        } catch (Throwable ignored) {}

        // 8. Pelancar Pihak Ketiga (Nova, Apex, EverythingMe, SmartLauncher)
        try {
            Intent intent = new Intent("android.intent.action.BADGE_COUNT_UPDATE");
            intent.putExtra("badge_count", count);
            intent.putExtra("badge_count_package_name", pkg);
            intent.putExtra("badge_count_class_name", cls);
            context.sendBroadcast(intent);
        } catch (Throwable ignored) {}

        try {
            Intent apexIntent = new Intent("com.anddoes.launcher.COUNTER_CHANGED");
            apexIntent.putExtra("package", pkg);
            apexIntent.putExtra("count", count);
            apexIntent.putExtra("class", cls);
            context.sendBroadcast(apexIntent);
        } catch (Throwable ignored) {}
    }

    /**
     * Uji lencana dengan menghantar bilangan ujian (cth: 1 atau 5).
     * Membolehkan pengguna mengesahkan bahawa ikon launcher memaparkan nombor serta-merta tanpa perlu tunggu panggilan sebenar.
     */
    public static void testBadge(Context context, int testCount) {
        if (context == null) return;
        sIsTestBadgeMode = true;
        updateBadgeWithCount(context, testCount > 0 ? testCount : 1, null);
    }
}
