package org.ungoogled.patches.gmail

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import org.ungoogled.patches.gmail.GmailConstants.COMPATIBILITY_GMAIL
import org.ungoogled.patches.gmail.GmailConstants.GMAIL_EXTENSION

/** org.ungoogled.gmail.GlassBar, the runtime half (extensions/gmail). */
private const val GLASS_BAR = "Lorg/ungoogled/gmail/GlassBar;"

/** The manifest's app component factory: it makes Gmail's Application and every screen. */
private const val COMPONENT_FACTORY = "Landroidx/core/app/CoreComponentFactory;"

/**
 * BOS floating Liquid Glass bottom bar for Gmail, Telegram-style like the
 * approved YouTube bar. The extension restyles Gmail's own Mail / Chat / Meet
 * bar into a floating translucent capsule (margins, rounded shape, edge
 * highlight); icons, labels, badges and clicks stay Gmail's. No bar exists
 * unless the Chat or Meet tab is enabled in Gmail settings; then this is a
 * graceful no-op. Translucent tint, not true backdrop blur: no platform API
 * blurs another app's view tree from inside it.
 *
 * Hook: CoreComponentFactory.instantiateApplication, the same place the
 * microG patch starts its helpers, so no manifest provider is added and the
 * microG patch's provider-authority check is unaffected either way round.
 * View properties only at runtime: no network, no analytics, no identifiers,
 * no permissions.
 */
@Suppress("unused")
val gmailGlassBarPatch = bytecodePatch(
    name = "Floating glass bottom bar",
    description = "Shows the Mail / Chat / Meet bottom bar as a floating translucent " +
        "glass capsule, Telegram-style. The bar only exists when the Chat or Meet tab " +
        "is enabled in Gmail settings. Restart Gmail after patching.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GMAIL)
    extendWith(GMAIL_EXTENSION)

    execute {
        val factory = mutableClassDefBy(COMPONENT_FACTORY)
        factory.methods.singleOrNull {
            it.name == "instantiateApplication" && it.returnType == "Landroid/app/Application;"
        }?.apply {
            val returns = implementation!!.instructions.withIndex()
                .filter { it.value.opcode == Opcode.RETURN_OBJECT }
            val ret = returns.singleOrNull()
                ?: throw PatchException("app component factory: expected one return, found ${returns.size}")
            val register = (ret.value as OneRegisterInstruction).registerA
            if (register > 15) throw PatchException("app component factory returns in high register v$register")
            addInstructions(
                ret.index,
                "invoke-static { v$register }, $GLASS_BAR->install(Landroid/app/Application;)V",
            )
        } ?: throw PatchException("app component factory ($COMPONENT_FACTORY) no longer makes the Application")
    }
}

/**
 * Diagnostic dump for the glass bar, off by default: rewrites the extension's
 * dumpPatched() marker to true, so the bottom-area view hierarchy is written
 * to gmail-glass-dump.txt in the app's external files folder. Local file only.
 */
@Suppress("unused")
val gmailGlassBarDiagnosticDumpPatch = bytecodePatch(
    name = "Glass bar diagnostic dump",
    description = "Writes gmail-glass-dump.txt to the app's external files folder with " +
        "the bottom bar hierarchy, so a failed glass bar can be fixed from evidence.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_GMAIL)
    dependsOn(gmailGlassBarPatch)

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
