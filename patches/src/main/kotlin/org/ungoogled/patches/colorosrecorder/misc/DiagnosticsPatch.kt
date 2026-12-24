package org.ungoogled.patches.colorosrecorder.misc

import app.morphe.patcher.patch.bytecodePatch
import org.ungoogled.patches.colorosrecorder.ColorOsRecorderCnConstants.COMPATIBILITY_COLOROS_RECORDER_CN
import org.ungoogled.patches.shared.BOS_DIAGNOSTICS_EXTENSION
import org.ungoogled.patches.shared.installBosDiagnosticsHooks

private val log = java.util.logging.Logger.getLogger("ColorOSRecorder")

/**
 * Test-only crash dump. Changes no app behaviour: merges the bos-diagnostics extension
 * and hooks Application.attachBaseContext (install + uncaught handler), Application
 * onCreate entry/exit where overridden, and launcher Activity onCreate/onResume
 * checkpoints (see installBosDiagnosticsHooks). The log lands in
 * Android/data/org.ungoogled.colorosrecorder/files/bos-diagnostics-1.0.41-candidate1.log for the user to read and send
 * manually; no network, no identifiers, no audio, recording file names or titles. Default off: the default
 * patch selection is unchanged without it. RecorderApplication does not override onCreate (it lives in the CommonApplication superclass), so app onCreate checkpoints are skipped; attach and activity checkpoints still record.
 */
@Suppress("unused")
val diagnosticsPatch = bytecodePatch(
    name = "BOS diagnostics (test only)",
    description = "Test build only: writes a local crash/checkpoint log to " +
        "Android/data/org.ungoogled.colorosrecorder/files/bos-diagnostics-1.0.41-candidate1.log so launch failures can be " +
        "diagnosed from evidence. No network, no identifiers, no audio, recording file names or titles. " +
        "Enable manually for one test install, send the log, then delete it and " +
        "re-patch without this patch.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_COLOROS_RECORDER_CN)
    extendWith(BOS_DIAGNOSTICS_EXTENSION)

    execute {
        installBosDiagnosticsHooks(
            applicationClass = "Loplus/multimedia/soundrecorder/RecorderApplication;",
            mainActivityClass = "Lcom/soundrecorder/browsefile/BrowseFile;",
            hookAppOnCreate = false,
            log = log,
        )
    }
}
