package com.henry.righteousthoughtbell;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure schedule math (no Android dependencies, unit-testable on desktop).
 *
 * Playback model (v1.1): one audio file contains the whole 15-minute
 * gong sequence (a gong every 5 minutes), so the scheduler only deals
 * with two event kinds per alarm item:
 *   - START:   play the sequence file once (loop/stop by duration).
 *   - ADVANCE: advance reminder, start minus advanceMinutes
 *              (notification + vibrate, no gong).
 *
 * Global items use Beijing time (fixed GMT+8). Custom items use device
 * local time; the caller supplies the local UTC offset via
 * {@link OffsetProvider} so DST rules stay in the Android layer
 * (TimeZone.getOffset) while this class stays pure.
 */
public final class Schedule {

    public static final long BEIJING_OFFSET_MILLIS = 8L * 60L * 60L * 1000L;
    static final long DAY_MILLIS = 24L * 60L * 60L * 1000L;
    static final long MINUTE_MILLIS = 60L * 1000L;

    public static final int TYPE_ADVANCE = 0;
    public static final int TYPE_START = 1;

    /** Default global sequence starts, minutes after Beijing midnight. */
    public static final int[] DEFAULT_GLOBAL_STARTS = {
            5 * 60 + 55, 11 * 60 + 55, 17 * 60 + 55, 23 * 60 + 55};

    private Schedule() {
    }

    /** Supplies the device-local UTC offset at an instant (DST-aware). */
    public interface OffsetProvider {
        long localOffsetMillisAt(long epochMillis);
    }

    /** One alarm item: a global (Beijing) or custom (local) sequence. */
    public static final class Item {
        public String id;
        public boolean global;
        /** Start time, minute of day in the item's own timezone. */
        public int startMinute;
        public boolean enabled = true;
        public boolean advanceEnabled = true;
        public int advanceMinutes = 1;
        public int durationMinutes = 15;
        /** Display label, e.g. 全球发正念 or the custom note. */
        public String label = "";
        /** Advance reminder sound: 0 vibrate, 1 classic x1, 2 didi x1, 3 silent, 4 classic x3, 5 didi x3. */
        public int reminderSound = 0;
        /** Chosen system notification tone URI (reminderSound == 1). */
        public String reminderSoundUri = "";
        /** Per-period volume percent; -1 = follow unified volume. */
        public int volumePercent = -1;

        public Item(String id, boolean global, int startMinute) {
            this.id = id;
            this.global = global;
            this.startMinute = startMinute;
        }
    }

    /** One action within an event (several can share an instant). */
    public static final class Action {
        public final int type;
        public final Item item;
        /** Epoch millis of the sequence start this action belongs to. */
        public final long startMillis;

        Action(int type, Item item, long startMillis) {
            this.type = type;
            this.item = item;
            this.startMillis = startMillis;
        }

        public long timeMillis() {
            return type == TYPE_START
                    ? startMillis
                    : startMillis - item.advanceMinutes * MINUTE_MILLIS;
        }
    }

    /** The next instant at which something must happen, with its actions. */
    public static final class Event {
        public final long timeMillis;
        public final List<Action> actions = new ArrayList<Action>();

        Event(long timeMillis) {
            this.timeMillis = timeMillis;
        }

        public boolean hasStart() {
            for (int i = 0; i < actions.size(); i++) {
                if (actions.get(i).type == TYPE_START) {
                    return true;
                }
            }
            return false;
        }

        /** Longest duration among START actions (0 if none). */
        public int maxStartDurationMinutes() {
            int max = 0;
            for (int i = 0; i < actions.size(); i++) {
                Action a = actions.get(i);
                if (a.type == TYPE_START) {
                    max = Math.max(max, a.item.durationMinutes);
                }
            }
            return max;
        }
    }

    /**
     * Epoch millis of an item's sequence start on the item-local day
     * that is {@code dayShift} days from the item-local day containing
     * {@code nowMillis}.
     */
    static long startInstant(Item item, long nowMillis, int dayShift,
                             OffsetProvider provider) {
        long offset = item.global
                ? BEIJING_OFFSET_MILLIS
                : provider.localOffsetMillisAt(nowMillis);
        long localNow = nowMillis + offset;
        long dayStartLocal = Math.floorDiv(localNow, DAY_MILLIS) * DAY_MILLIS;
        long startLocal = dayStartLocal + dayShift * DAY_MILLIS
                + item.startMinute * MINUTE_MILLIS;
        long instant = startLocal - offset;
        if (!item.global) {
            // Refine with the offset actually in force at the candidate
            // instant (handles DST transition days).
            long refinedOffset = provider.localOffsetMillisAt(instant);
            if (refinedOffset != offset) {
                instant = startLocal - refinedOffset;
            }
        }
        return instant;
    }

    /** Next sequence-start instant for one item, strictly after now. */
    public static long nextStartAfter(Item item, long nowMillis,
                                      OffsetProvider provider) {
        for (int shift = -1; shift <= 2; shift++) {
            long start = startInstant(item, nowMillis, shift, provider);
            if (start > nowMillis) {
                return start;
            }
        }
        return startInstant(item, nowMillis, 3, provider);
    }

    /**
     * The single next event strictly after {@code nowMillis} across all
     * enabled items, or null if nothing is enabled. Actions sharing the
     * earliest instant are grouped into one event so nothing is lost.
     *
     * @param includeAdvance if false, only START events are considered
     *                       (used for "next gong" display).
     */
    public static Event nextEventAfter(long nowMillis, List<Item> items,
                                       OffsetProvider provider,
                                       boolean includeAdvance) {
        List<Action> candidates = new ArrayList<Action>();
        for (int i = 0; i < items.size(); i++) {
            Item item = items.get(i);
            if (!item.enabled) {
                continue;
            }
            for (int shift = -1; shift <= 2; shift++) {
                long start = startInstant(item, nowMillis, shift, provider);
                if (start > nowMillis) {
                    candidates.add(new Action(TYPE_START, item, start));
                }
                if (includeAdvance && item.advanceEnabled
                        && item.advanceMinutes > 0) {
                    long advanceAt = start
                            - item.advanceMinutes * MINUTE_MILLIS;
                    if (advanceAt > nowMillis) {
                        candidates.add(new Action(TYPE_ADVANCE, item, start));
                    }
                }
            }
        }
        long best = Long.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            best = Math.min(best, candidates.get(i).timeMillis());
        }
        if (best == Long.MAX_VALUE) {
            return null;
        }
        Event event = new Event(best);
        for (int i = 0; i < candidates.size(); i++) {
            Action a = candidates.get(i);
            if (a.timeMillis() == best) {
                event.actions.add(a);
            }
        }
        return event;
    }
}
