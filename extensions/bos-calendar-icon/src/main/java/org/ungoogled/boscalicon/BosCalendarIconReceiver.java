package org.ungoogled.boscalicon;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Re-points the dynamic-date launcher icon at midnight, on time/timezone changes and
 * after reboot. Declared by the icon patch in the clone manifest for the protected
 * system broadcasts BOOT_COMPLETED / DATE_CHANGED / TIME_CHANGED / TIMEZONE_CHANGED.
 */
public final class BosCalendarIconReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        BosCalendarIcon.update(context);
    }
}
