package org.ungoogled.patches.shared

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import com.android.tools.smali.dexlib2.Opcode

/** Extension merged by every "BOS diagnostics (test only)" patch. */
const val BOS_DIAGNOSTICS_EXTENSION = "extensions/bos-diagnostics.mpe"

private const val BOS_DIAG = "Lorg/ungoogled/bosdiag/BosDiag;"

/**
 * Hooks exactly one measured method at entry; fails loudly if the pinned build changed.
 * [smali] must need no scratch registers: install takes the attachBaseContext parameter
 * register, checkpoints are no-argument wrappers in the extension.
 */
private fun BytecodePatchContext.hookDiagnosticsEntry(
    className: String,
    methodName: String,
    parameterTypes: String,
    smali: String,
    log: java.util.logging.Logger,
) {
    val matches = mutableClassDefByOrNull(className)?.methods?.filter {
        it.name == methodName && it.returnType == "V" &&
            it.parameterTypes.joinToString("") == parameterTypes
    } ?: throw PatchException("$className not found for diagnostics hook")
    if (matches.size != 1) {
        throw PatchException(
            "diagnostics hook $className.$methodName($parameterTypes): expected 1 method, found ${matches.size}",
        )
    }
    val method = matches.single()
    if (method.implementation == null) {
        throw PatchException("diagnostics hook $className.$methodName has no implementation")
    }
    method.addInstructions(0, smali)
    log.info("Diagnostics: hooked $className.$methodName entry")
}

/** Hooks the final return-void of Application.onCreate, marking init completion. */
private fun BytecodePatchContext.hookDiagnosticsAppOnCreateExit(
    applicationClass: String,
    log: java.util.logging.Logger,
) {
    val matches = mutableClassDefByOrNull(applicationClass)?.methods?.filter {
        it.name == "onCreate" && it.returnType == "V" && it.parameterTypes.isEmpty()
    } ?: throw PatchException("$applicationClass not found for diagnostics hook")
    if (matches.size != 1) {
        throw PatchException(
            "diagnostics hook $applicationClass.onCreate: expected 1 method, found ${matches.size}",
        )
    }
    val method = matches.single()
    val instructions = method.implementation?.instructions?.toList()
        ?: throw PatchException("diagnostics hook $applicationClass.onCreate has no implementation")
    val finalReturn = instructions.indexOfLast { it.opcode == Opcode.RETURN_VOID }
    if (finalReturn < 0) {
        throw PatchException("diagnostics hook $applicationClass.onCreate has no return-void")
    }
    method.addInstructions(finalReturn, "invoke-static {}, $BOS_DIAG->checkpointAppOnCreateOut()V")
    log.info("Diagnostics: hooked $applicationClass.onCreate exit")
}

/**
 * Installs the BOS diagnostics hooks into one ColorOS clone: Application.attachBaseContext
 * (log install + uncaught-exception handler, before ContentProvider init), Application
 * onCreate entry/exit checkpoints where onCreate is defined in the app class or its
 * measured app-specific superclass ([appOnCreateClass]; [hookAppOnCreate] false when no
 * safe onCreate definition exists), and
 * launcher Activity onCreate/onResume checkpoints. Class names are measured on the exact
 * pinned APK per app; every hook asserts exactly one method or the patch fails loudly
 * instead of silently shipping a dump that never records. Behaviour is otherwise
 * unchanged: the extension only appends to
 * Android/data/<clone-package>/files/bos-diagnostics-1.0.41-candidate1.log, with no network, no
 * identifiers and no user content.
 */
fun BytecodePatchContext.installBosDiagnosticsHooks(
    applicationClass: String,
    mainActivityClass: String,
    hookAppOnCreate: Boolean,
    log: java.util.logging.Logger,
    appOnCreateClass: String = applicationClass,
) {
    hookDiagnosticsEntry(
        applicationClass,
        "attachBaseContext",
        "Landroid/content/Context;",
        "invoke-static {p1}, $BOS_DIAG->install(Landroid/content/Context;)V",
        log,
    )
    var hooks = 1
    if (hookAppOnCreate) {
        hookDiagnosticsEntry(
            appOnCreateClass,
            "onCreate",
            "",
            "invoke-static {}, $BOS_DIAG->checkpointAppOnCreateIn()V",
            log,
        )
        hookDiagnosticsAppOnCreateExit(appOnCreateClass, log)
        hooks += 2
    }
    hookDiagnosticsEntry(
        mainActivityClass,
        "onCreate",
        "Landroid/os/Bundle;",
        "invoke-static {}, $BOS_DIAG->checkpointActivityOnCreate()V",
        log,
    )
    hookDiagnosticsEntry(
        mainActivityClass,
        "onResume",
        "",
        "invoke-static {}, $BOS_DIAG->checkpointActivityOnResume()V",
        log,
    )
    hooks += 2
    log.info("Diagnostics: $hooks hooks installed")
}
