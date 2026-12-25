package com.henry.righteousthoughtbell;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import java.util.List;
import java.util.TimeZone;

/**
 * Owns the single next-event alarm.
 *
 * Uses AlarmManager.setAlarmClock: exact, fires through Doze, and is
 * exempt from the exact-alarm permission. Only one alarm is ever set
 * (the next event across all enabled global + custom items, advance
 * reminders included); each firing schedules the following one.
 * If everything is disabled, no alarm is set.
 */
public final class BellScheduler {

    private static final int REQ_ALARM = 1001;
    private static final int REQ_SHOW = 1002;

    /** Intent extra keys read by GongReceiver. */
    public static final String EXTRA_EVENT_TIME = "event_time";
    public static final String EXTRA_ACTIONS = "actions";

    private BellScheduler() {
    }

    /** Device-local offset provider (DST-aware) for Schedule math. */
    public static Schedule.OffsetProvider localOffsetProvider() {
        return new Schedule.OffsetProvider() {
            @Override
            public long localOffsetMillisAt(long epochMillis) {
                return TimeZone.getDefault().getOffset(epochMillis);
            }
        };
    }

    /** Next event (advance included) strictly after the given instant. */
    public static Schedule.Event nextEvent(Context context, long afterMillis,
                                           boolean includeAdvance) {
        List<Schedule.Item> items = Store.loadAll(context);
        return Schedule.nextEventAfter(afterMillis, items,
                localOffsetProvider(), includeAdvance);
    }

    /** (Re)asserts the alarm for the next event. */
    public static void scheduleNext(Context context) {
        scheduleNextAfter(context, System.currentTimeMillis());
    }

    /**
     * Schedules the first event strictly after {@code afterMillis}.
     * The receiver passes now+2s so a firing can never re-schedule
     * the instant that just fired.
     */
    public static void scheduleNextAfter(Context context, long afterMillis) {
        Schedule.Event event = nextEvent(context, afterMillis, true);
        AlarmManager am =
                (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        if (event == null) {
            am.cancel(alarmPendingIntent(context, null));
            return;
        }
        Intent showIntent = new Intent(context, MainActivity.class);
        PendingIntent showPi = PendingIntent.getActivity(
                context, REQ_SHOW, showIntent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
        android.app.PendingIntent operation =
                alarmPendingIntent(context, event);
        try {
            am.setAlarmClock(
                    new AlarmManager.AlarmClockInfo(event.timeMillis, showPi),
                    operation);
        } catch (SecurityException e) {
            // Exact-alarm permission missing/denied on this device:
            // fall back instead of crashing. USE_EXACT_ALARM in the
            // manifest should normally prevent this.
            try {
                am.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, event.timeMillis, operation);
            } catch (SecurityException e2) {
                am.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, event.timeMillis, operation);
            }
        }
    }

    public static void cancel(Context context) {
        AlarmManager am =
                (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(alarmPendingIntent(context, null));
        }
    }

    /**
     * Alarm PendingIntent carrying the event's actions as encoded
     * strings "type|durationMinutes|startMillis|label" so the receiver
     * does not need to recompute (and cannot disagree with) the event.
     */
    private static PendingIntent alarmPendingIntent(Context context,
                                                    Schedule.Event event) {
        Intent intent = new Intent(context, GongReceiver.class);
        if (event != null) {
            intent.putExtra(EXTRA_EVENT_TIME, event.timeMillis);
            String[] encoded = new String[event.actions.size()];
            for (int i = 0; i < event.actions.size(); i++) {
                Schedule.Action a = event.actions.get(i);
                String label = a.item.label == null ? "" : a.item.label;
                label = label.replace('|', ' ').replace('\n', ' ');
                encoded[i] = a.type + "|" + a.item.durationMinutes + "|"
                        + a.startMillis + "|" + label + "|"
                        + a.item.reminderSound + "|"
                        + android.net.Uri.encode(
                                a.item.reminderSoundUri == null
                                        ? "" : a.item.reminderSoundUri)
                        + "|" + a.item.volumePercent;
            }
            intent.putExtra(EXTRA_ACTIONS, encoded);
        }
        return PendingIntent.getBroadcast(
                context, REQ_ALARM, intent,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }
}
