package org.ungoogled.patches.colorosgallery.misc

import app.morphe.patcher.patch.bytecodePatch
import org.ungoogled.patches.colorosgallery.ColorOsGalleryCnConstants.COMPATIBILITY_COLOROS_GALLERY_CN
import org.ungoogled.patches.shared.BOS_DIAGNOSTICS_EXTENSION
import org.ungoogled.patches.shared.installBosDiagnosticsHooks

private val log = java.util.logging.Logger.getLogger("ColorOSGallery")

/**
 * Test-only crash dump. Changes no app behaviour: merges the bos-diagnostics extension
 * and hooks Application.attachBaseContext (install + uncaught handler), Application
 * onCreate entry/exit where overridden, and launcher Activity onCreate/onResume
 * checkpoints (see installBosDiagnosticsHooks). The log lands in
 * Android/data/org.ungoogled.colorosgallery/files/bos-diagnostics.log for the user to read and send
 * manually; no network, no identifiers, no photo names, paths or EXIF data. Default off: the default
 * patch selection is unchanged without it. The clone installs beside stock Photos with the same label and icon; this patch changes neither.
 */
@Suppress("unused")
val diagnosticsPatch = bytecodePatch(
    name = "BOS diagnostics (test only)",
    description = "Test build only: writes a local crash/checkpoint log to " +
        "Android/data/org.ungoogled.colorosgallery/files/bos-diagnostics.log so launch failures can be " +
        "diagnosed from evidence. No network, no identifiers, no photo names, paths or EXIF data. " +
        "Enable manually for one test install, send the log, then delete it and " +
        "re-patch without this patch.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_COLOROS_GALLERY_CN)
    extendWith(BOS_DIAGNOSTICS_EXTENSION)

    execute {
        installBosDiagnosticsHooks(
            applicationClass = "Lcom/coloros/gallery3d/app/App;",
            mainActivityClass = "Lcom/coloros/gallery3d/app/MainActivity;",
            hookAppOnCreate = true,
            log = log,
        )
    }
}
