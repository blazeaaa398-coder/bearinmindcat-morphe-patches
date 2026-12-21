package org.ungoogled.patches.maps.ui

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import org.ungoogled.patches.shared.Constants.COMPATIBILITY_MAPS

/** org.ungoogled.ui.GlassBar, the runtime half (extensions/extension). */
private const val GLASS_BAR = "Lorg/ungoogled/ui/GlassBar;"

/**
 * BOS floating Liquid Glass bottom bar for Google Maps, Telegram-style like
 * the approved YouTube bar. The extension restyles Maps' own Explore / Saved /
 * Add bar into a floating translucent capsule (margins, rounded shape, edge
 * highlight); icons, labels, badges and clicks stay Maps'. Screens without a
 * bottom bar are a graceful no-op. Translucent tint, not true backdrop blur:
 * no platform API blurs another app's view tree from inside it.
 *
 * Hook: the Maps Application's attachBaseContext, the same fingerprint the
 * application-start hook uses, so no manifest provider is added. View
 * properties only at runtime: no network, no analytics, no identifiers, no
 * permissions.
 */
@Suppress("unused")
val mapsGlassBarPatch = bytecodePatch(
    name = "Floating glass bottom bar",
    description = "Shows the Explore / Saved / Add bottom bar as a floating translucent " +
        "glass capsule, Telegram-style. Restart Maps after patching.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAPS)
    dependsOn(sharedExtensionPatch)

    execute {
        ApplicationAttachBaseContextFingerprint.method.apply {
            val first = implementation!!.instructions.first()
            if (first.location.labels.isNotEmpty()) {
                throw PatchException("Application.attachBaseContext starts at a branch target")
            }
            // p0 is the Application itself; install() only registers activity
            // lifecycle callbacks, which is safe before attachBaseContext runs.
            addInstructions(
                0,
                "invoke-static { p0 }, $GLASS_BAR->install(Landroid/app/Application;)V",
            )
        }
    }
}

/**
 * Diagnostic dump for the glass bar, off by default: rewrites the extension's
 * dumpPatched() marker to true, so the bottom-area view hierarchy is written
 * to maps-glass-dump.txt in the app's external files folder. Local file only.
 */
@Suppress("unused")
val mapsGlassBarDiagnosticDumpPatch = bytecodePatch(
    name = "Glass bar diagnostic dump",
    description = "Writes maps-glass-dump.txt to the app's external files folder with " +
        "the bottom bar hierarchy, so a failed glass bar can be fixed from evidence.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_MAPS)
    dependsOn(mapsGlassBarPatch)

    execute {
        val method = mutableClassDefBy(GLASS_BAR).methods.singleOrNull {
            it.name == "dumpPatched" && it.parameterTypes.isEmpty() && it.returnType == "Z"
        } ?: throw PatchException("extension marker $GLASS_BAR->dumpPatched() not found")
        val first = method.implementation!!.instructions.first()
        if (first.opcode != Opcode.CONST_4 || (first as NarrowLiteralInstruction).narrowLiteral != 0) {
            throw PatchException("dumpPatched() no longer starts with const/4 v0, 0x0")
        }
        method.replaceInstruction(0, "const/4 v0, 0x1")
    }
}
