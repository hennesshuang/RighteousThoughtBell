package com.henry.righteousthoughtbell;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Restores the schedule after reboot, clock/timezone changes, and app
 * updates. This is the piece the original app was missing.
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        Lang.init(context);
        String action = intent == null ? null : intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action);
        if (boot && !Store.bootAutostart(context)) {
            // 开机自启 is off: stay silent after reboot until the
            // user opens the app once.
            return;
        }
        BellScheduler.scheduleNext(context);
    }
}
