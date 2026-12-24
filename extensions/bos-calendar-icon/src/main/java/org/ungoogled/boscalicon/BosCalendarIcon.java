package org.ungoogled.boscalicon;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;

import java.util.Calendar;

/**
 * Dynamic-date launcher icon for the ColorOS Calendar clone.
 *
 * The stock dynamic icon (today's weekday + date, dark tile at night) is supplied by the
 * ColorOS system icon pack keyed to the stock package; the renamed clone gets the static
 * vector inside the APK instead. The icon patch therefore declares 217 activity-aliases
 * (7 weekdays x 31 days), each with its own adaptive icon, and this class enables exactly
 * the alias matching today. Called from Application.attachBaseContext (first launch after
 * install fixes the placeholder alias) and from the date/boot receiver below.
 *
 * No network, no identifiers, no state beyond the component enabled flags Android itself
 * stores. Every failure is swallowed: a wrong-date icon must never break the calendar.
 */
public final class BosCalendarIcon {

    private static final String[] WEEKDAYS = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};

    private BosCalendarIcon() {
    }

    public static void update(Context context) {
        try {
            if (context == null) {
                return;
            }
            String pkg = context.getPackageName();
            Calendar now = Calendar.getInstance();
            String target = pkg + ".BosIcon" + WEEKDAYS[now.get(Calendar.DAY_OF_WEEK) - 1]
                    + now.get(Calendar.DAY_OF_MONTH);
            PackageManager pm = context.getPackageManager();
            for (String weekday : WEEKDAYS) {
                for (int day = 1; day <= 31; day++) {
                    String name = pkg + ".BosIcon" + weekday + day;
                    int state = name.equals(target)
                            ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
                    try {
                        if (pm.getComponentEnabledSetting(new ComponentName(pkg, name)) != state) {
                            pm.setComponentEnabledSetting(
                                    new ComponentName(pkg, name),
                                    state,
                                    PackageManager.DONT_KILL_APP);
                        }
                    } catch (Throwable ignored) {
                        // One alias failing must not stop the rest.
                    }
                }
            }
        } catch (Throwable ignored) {
            // Icon cosmetics only; never crash the host app.
        }
    }
}
