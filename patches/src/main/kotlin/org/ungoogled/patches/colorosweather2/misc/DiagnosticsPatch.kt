package org.ungoogled.patches.colorosweather2.misc

import app.morphe.patcher.patch.bytecodePatch
import org.ungoogled.patches.colorosweather2.ColorOsWeatherCnConstants.COMPATIBILITY_COLOROS_WEATHER_CN
import org.ungoogled.patches.shared.BOS_DIAGNOSTICS_EXTENSION
import org.ungoogled.patches.shared.installBosDiagnosticsHooks

private val log = java.util.logging.Logger.getLogger("ColorOSWeather")

/**
 * Test-only crash dump. Changes no app behaviour: merges the bos-diagnostics extension
 * and hooks Application.attachBaseContext (install + uncaught handler), Application
 * onCreate entry/exit where overridden, and launcher Activity onCreate/onResume
 * checkpoints (see installBosDiagnosticsHooks). The log lands in
 * Android/data/org.ungoogled.colorosweather/files/bos-diagnostics-1.0.41-candidate1.log for the user to read and send
 * manually; no network, no identifiers, no search queries, city names, location keys or coordinates. Default off: the default
 * patch selection is unchanged without it. Launch/crash/checkpoints only: no network outcome hooks and no locationKey capture in this patch.
 */
@Suppress("unused")
val diagnosticsPatch = bytecodePatch(
    name = "BOS diagnostics (test only)",
    description = "Test build only: writes a local crash/checkpoint log to " +
        "Android/data/org.ungoogled.colorosweather/files/bos-diagnostics-1.0.41-candidate1.log so launch failures can be " +
        "diagnosed from evidence. No network, no identifiers, no search queries, city names, location keys or coordinates. " +
        "Enable manually for one test install, send the log, then delete it and " +
        "re-patch without this patch.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_COLOROS_WEATHER_CN)
    extendWith(BOS_DIAGNOSTICS_EXTENSION)

    execute {
        installBosDiagnosticsHooks(
            applicationClass = "Lcom/oplus/weather/WeatherApplication;",
            mainActivityClass = "Lcom/oplus/weather/main/view/WeatherMainActivity;",
            hookAppOnCreate = true,
            log = log,
        )
    }
}
