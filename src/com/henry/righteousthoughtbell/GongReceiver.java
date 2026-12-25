package com.henry.righteousthoughtbell;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Fired by the alarm clock at each scheduled event.
 *
 * Schedules the next event first (so the chain survives even if
 * playback fails), then acts on this event's actions:
 *   - START:   start the playback foreground service for the
 *              sequence file (duration from the item).
 *   - ADVANCE: post a 即将开始 notification and vibrate briefly;
 *              no gong.
 *
 * Starting a foreground service from an alarm-clock trigger is an
 * Android 12+ exemption; the call is still guarded so a refusal can
 * never crash the receiver or break the schedule chain.
 */
public class GongReceiver extends BroadcastReceiver {

    private static final String CHANNEL_ID = "advance_reminder";
    private static final int NOTIFICATION_ID = 2003;

    @Override
    public void onReceive(Context context, Intent intent) {
        Lang.init(context);
        BellScheduler.scheduleNextAfter(
                context, System.currentTimeMillis() + 2000L);

        String[] encoded =
                intent.getStringArrayExtra(BellScheduler.EXTRA_ACTIONS);
        if (encoded == null) {
            return;
        }
        boolean hasStart = false;
        int durationMinutes = 0;
        int startVolume = -1;
        String startLabel = "";
        for (int i = 0; i < encoded.length; i++) {
            String[] parts = encoded[i].split("\\|", 7);
            if (parts.length < 4) {
                continue;
            }
            int type = parseInt(parts[0], Schedule.TYPE_START);
            int duration = parseInt(parts[1], 15);
            long startMillis = parseLong(parts[2], 0L);
            String label = parts[3];
            int itemVolume = parts.length >= 7
                    ? parseInt(parts[6], -1) : -1;
            if (type == Schedule.TYPE_START) {
                hasStart = true;
                if (itemVolume >= 0) {
                    startVolume = itemVolume;
                }
                durationMinutes = Math.max(durationMinutes, duration);
                if (label.length() > 0) {
                    startLabel = label;
                }
            } else {
                int reminderSound = parts.length >= 5
                        ? parseInt(parts[4], 0) : 0;
                if (reminderSound == 1 || reminderSound == 2
                        || reminderSound == 4 || reminderSound == 5) {
                    // Built-in classic / didi reminder tone.
                    Intent tone = new Intent(context, GongService.class);
                    tone.putExtra(GongService.EXTRA_REMINDER_TONE,
                            reminderSound);
                    tone.putExtra(GongService.EXTRA_LABEL, Lang.t("提前提醒", "Advance reminder"));
                    if (itemVolume >= 0) {
                        tone.putExtra(
                                GongService.EXTRA_VOLUME_PERCENT,
                                itemVolume);
                    }
                    try {
                        context.startForegroundService(tone);
                    } catch (Exception ignored) {
                    }
                    notifyAdvance(context, label, startMillis);
                } else if (reminderSound == 3) {
                    notifyAdvance(context, label, startMillis);
                } else {
                    notifyAdvance(context, label, startMillis);
                    vibrate(context);
                }
            }
        }
        if (hasStart) {
            Intent service = new Intent(context, GongService.class);
            service.putExtra(GongService.EXTRA_DURATION_MINUTES,
                    durationMinutes);
            service.putExtra(GongService.EXTRA_LABEL, startLabel);
            if (startVolume >= 0) {
                service.putExtra(GongService.EXTRA_VOLUME_PERCENT,
                        startVolume);
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(service);
                } else {
                    context.startService(service);
                }
            } catch (Exception e) {
                // ForegroundServiceStartNotAllowedException (API 31+).
                // The next event is already scheduled.
            }
        }
    }

    private void notifyAdvance(Context context, String label,
                               long startMillis) {
        NotificationManager nm = (NotificationManager)
                context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26
                && nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, Lang.t("提前提醒", "Advance reminder"),
                    NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription(Lang.t("发正念开始前提醒", "Session advance reminder"));
            nm.createNotificationChannel(channel);
        }
        String when = "";
        if (startMillis > 0) {
            when = new SimpleDateFormat("HH:mm", Locale.CHINA)
                    .format(new Date(startMillis));
        }
        String text = (label == null || label.length() == 0
                ? Lang.t("发正念", "Session") : Lang.displayLabel(label)) + Lang.t("即将开始", " starts soon")
                + (when.length() > 0 ? "（" + when + "）" : "");
        Intent open = new Intent(context, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                context, 2004, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(context, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(context);
        }
        Notification notification = builder
                .setContentTitle(Lang.t("即将开始", " starts soon"))
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(NOTIFICATION_ID, notification);
        } catch (Exception ignored) {
            // POST_NOTIFICATIONS not granted (Android 13+); vibrate
            // still happened, and the gong itself is unaffected.
        }
    }

    private void vibrate(Context context) {
        try {
            Vibrator vibrator = (Vibrator)
                    context.getSystemService(Context.VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) {
                return;
            }
            long[] pattern = {0L, 250L, 150L, 250L};
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
            } else {
                vibrator.vibrate(pattern, -1);
            }
        } catch (Exception ignored) {
        }
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static long parseLong(String s, long fallback) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return fallback;
        }
    }
}
