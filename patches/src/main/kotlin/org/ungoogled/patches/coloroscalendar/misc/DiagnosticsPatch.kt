package org.ungoogled.patches.coloroscalendar.misc

import app.morphe.patcher.patch.bytecodePatch
import org.ungoogled.patches.coloroscalendar.ColorOsCalendarConstants.COMPATIBILITY_COLOROS_CALENDAR
import org.ungoogled.patches.shared.BOS_DIAGNOSTICS_EXTENSION
import org.ungoogled.patches.shared.installBosDiagnosticsHooks

private val log = java.util.logging.Logger.getLogger("ColorOSCalendar")

/**
 * Test-only crash dump. Changes no app behaviour: merges the bos-diagnostics extension
 * and hooks Application.attachBaseContext (install + uncaught handler), Application
 * onCreate entry/exit where overridden, and launcher Activity onCreate/onResume
 * checkpoints (see installBosDiagnosticsHooks). The log lands in
 * Android/data/org.ungoogled.coloroscalendar/files/bos-diagnostics-1.0.41-candidate1.log for the user to read and send
 * manually; no network, no identifiers, no event titles or search queries. Default off: the default
 * patch selection is unchanged without it. The clone has splash-closed since 1.0.32 with no proven cause; this dump replaces blind restores.
 */
@Suppress("unused")
val diagnosticsPatch = bytecodePatch(
    name = "BOS diagnostics (test only)",
    description = "Test build only: writes a local crash/checkpoint log to " +
        "Android/data/org.ungoogled.coloroscalendar/files/bos-diagnostics-1.0.41-candidate1.log so launch failures can be " +
        "diagnosed from evidence. No network, no identifiers, no event titles or search queries. " +
        "Enable manually for one test install, send the log, then delete it and " +
        "re-patch without this patch.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALENDAR)
    extendWith(BOS_DIAGNOSTICS_EXTENSION)

    execute {
        installBosDiagnosticsHooks(
            applicationClass = "Lcom/coloros/calendar/app/app/OPlusCalendarApplication;",
            mainActivityClass = "Lcom/android/calendar/AllInOneActivity;",
            hookAppOnCreate = true,
            log = log,
        )
    }
}
