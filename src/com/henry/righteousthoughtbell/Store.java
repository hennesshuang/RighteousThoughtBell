package com.henry.righteousthoughtbell;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Persistent data model (SharedPreferences).
 *
 * Global items: 4 Beijing-time sequences, editable start time,
 * per-item enabled + advance reminder. Custom items: user-added
 * local-time alarms stored as a JSON array. Plus the 12/24-hour
 * display preference.
 *
 * v1 migration: v1 had a single master "enabled" flag; if it was off,
 * all global items start disabled in v1.1.
 */
public final class Store {

    private static final String PREFS = "bell";
    private static final String KEY_GLOBAL_JSON = "global_items_v11";
    private static final String KEY_CUSTOM_JSON = "custom_items_v11";
    private static final String KEY_USE_24H = "use_24h";
    private static final String KEY_BOOT_AUTOSTART = "boot_autostart";
    private static final String KEY_VOLUME_PERCENT = "volume_percent";
    private static final String KEY_V1_ENABLED = "enabled";

    private Store() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---- global items -------------------------------------------------

    public static List<Schedule.Item> loadGlobal(Context context) {
        List<Schedule.Item> items = new ArrayList<Schedule.Item>();
        String json = prefs(context).getString(KEY_GLOBAL_JSON, null);
        if (json != null) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length() && i < 4; i++) {
                    items.add(fromJson(arr.getJSONObject(i), true));
                }
            } catch (Exception ignored) {
                items.clear();
            }
        }
        if (items.size() != 4) {
            items = defaultGlobal(context);
        }
        return items;
    }

    public static List<Schedule.Item> defaultGlobal(Context context) {
        boolean v1Enabled = prefs(context).getBoolean(KEY_V1_ENABLED, true);
        List<Schedule.Item> items = new ArrayList<Schedule.Item>();
        for (int i = 0; i < Schedule.DEFAULT_GLOBAL_STARTS.length; i++) {
            Schedule.Item item = new Schedule.Item(
                    "global" + i, true, Schedule.DEFAULT_GLOBAL_STARTS[i]);
            item.enabled = v1Enabled;
            item.advanceEnabled = false;
            item.advanceMinutes = 0;
            item.durationMinutes = 15;
            item.label = Lang.t("全球发正念", "Global session");
            items.add(item);
        }
        return items;
    }

    public static void saveGlobal(Context context,
                                  List<Schedule.Item> items) {
        saveList(context, KEY_GLOBAL_JSON, items);
    }

    // ---- custom items -------------------------------------------------

    public static List<Schedule.Item> loadCustom(Context context) {
        List<Schedule.Item> items = new ArrayList<Schedule.Item>();
        String json = prefs(context).getString(KEY_CUSTOM_JSON, null);
        if (json != null) {
            try {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    items.add(fromJson(arr.getJSONObject(i), false));
                }
            } catch (Exception ignored) {
                items.clear();
            }
        }
        return items;
    }

    public static void saveCustom(Context context,
                                  List<Schedule.Item> items) {
        saveList(context, KEY_CUSTOM_JSON, items);
    }

    /** All items (global + custom) for the scheduling engine. */
    public static List<Schedule.Item> loadAll(Context context) {
        List<Schedule.Item> all = loadGlobal(context);
        all.addAll(loadCustom(context));
        return all;
    }

    // ---- display preference -------------------------------------------

    public static boolean use24Hour(Context context) {
        return prefs(context).getBoolean(KEY_USE_24H, false);
    }

    public static void setUse24Hour(Context context, boolean use24h) {
        prefs(context).edit().putBoolean(KEY_USE_24H, use24h).apply();
    }

    /** 0 follow system, 1 Chinese, 2 English. */
    public static int languageMode(Context context) {
        return prefs(context).getInt("language_mode", 0);
    }

    public static void setLanguageMode(Context context, int mode) {
        prefs(context).edit().putInt("language_mode", mode).apply();
    }

    // ---- boot autostart + volume ----------------------------------------

    /** Restore the schedule automatically after reboot (default on). */
    public static boolean bootAutostart(Context context) {
        return prefs(context).getBoolean(KEY_BOOT_AUTOSTART, true);
    }

    public static void setBootAutostart(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_BOOT_AUTOSTART, enabled).apply();
    }

    /** Unified gong volume, 0-100 percent (default 100). */
    public static int volumePercent(Context context) {
        return clamp(prefs(context).getInt(KEY_VOLUME_PERCENT, 100), 0, 100);
    }

    public static void setVolumePercent(Context context, int percent) {
        prefs(context).edit()
                .putInt(KEY_VOLUME_PERCENT, clamp(percent, 0, 100)).apply();
    }

    // ---- JSON ----------------------------------------------------------

    private static void saveList(Context context, String key,
                                 List<Schedule.Item> items) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < items.size(); i++) {
                arr.put(toJson(items.get(i)));
            }
            prefs(context).edit().putString(key, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private static JSONObject toJson(Schedule.Item item) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("id", item.id);
        obj.put("start", item.startMinute);
        obj.put("enabled", item.enabled);
        obj.put("advanceEnabled", item.advanceEnabled);
        obj.put("advance", item.advanceMinutes);
        obj.put("duration", item.durationMinutes);
        obj.put("label", item.label == null ? "" : item.label);
        obj.put("reminderSound", item.reminderSound);
        obj.put("reminderSoundUri",
                item.reminderSoundUri == null ? "" : item.reminderSoundUri);
        obj.put("volumePercent", item.volumePercent);
        return obj;
    }

    private static Schedule.Item fromJson(JSONObject obj, boolean global)
            throws Exception {
        Schedule.Item item = new Schedule.Item(
                obj.optString("id", global ? "global" : "custom"),
                global,
                clamp(obj.optInt("start", 0), 0, 24 * 60 - 1));
        item.enabled = obj.optBoolean("enabled", true);
        item.advanceEnabled = obj.optBoolean("advanceEnabled", true);
        item.advanceMinutes = clamp(obj.optInt("advance", 1), 0, 60);
        item.durationMinutes = clamp(obj.optInt("duration", 15), 1, 240);
        item.label = obj.optString("label", global ? Lang.t("全球发正念", "Global session") : "");
        item.reminderSound = clamp(obj.optInt("reminderSound", 0), 0, 5);
        item.reminderSoundUri = obj.optString("reminderSoundUri", "");
        item.volumePercent = clamp(obj.optInt("volumePercent", -1), -1, 100);
        return item;
    }

    static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
