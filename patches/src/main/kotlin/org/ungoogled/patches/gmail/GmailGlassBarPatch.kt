package org.ungoogled.patches.gmail

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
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

/**
 * BOS day/night launcher icon: the original Google icon, white background
 * by day and black background by night, same foreground (M / pin). Reads
 * the manifest icon names, copies their adaptive-icon foreground and
 * monochrome layers into mipmap-night-anydpi with a black background.
 * Day resources are untouched. No artwork is added; layers are the app's
 * own references. Launcher may cache the icon across a theme switch.
 */
@Suppress("unused")
val gmaildayNightIconPatch = resourcePatch(
    name = "Day/night app icon",
    description = "Original Google launcher icon with a white background in light mode " +
        "and a black background in dark mode. Same icon, colour follows the system theme.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_GMAIL)
    execute {
        val res = this["res"]
        val names = linkedSetOf<String>()
        document("AndroidManifest.xml").use { manifest ->
            val elements = manifest.getElementsByTagName("*")
            for (i in 0 until elements.length) {
                val element = elements.item(i) as org.w3c.dom.Element
                for (attr in listOf("android:icon", "android:roundIcon")) {
                    val value = element.getAttribute(attr)
                    if (value.startsWith("@mipmap/")) names.add(value.removePrefix("@mipmap/"))
                }
            }
        }
        if (names.isEmpty()) throw PatchException("launcher icon attributes not found")
        java.io.File(res, "drawable").mkdirs()
        java.io.File(res, "drawable/bos_icon_background_night.xml").writeText(
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<shape xmlns:android=\"http://schemas.android.com/apk/res/android\" " +
                "android:shape=\"rectangle\">\n" +
                "    <solid android:color=\"#000000\" />\n</shape>\n",
        )
        java.io.File(res, "mipmap-night-anydpi").mkdirs()
        var done = 0
        for (name in names) {
            val source = listOf("mipmap-anydpi", "mipmap-anydpi-v26")
                .map { java.io.File(res, "$it/$name.xml") }
                .firstOrNull { it.exists() } ?: continue
            val text = source.readText()
            fun layer(tag: String): String? =
                Regex("<$tag[^>]*android:drawable=\"([^\"]+)\"").find(text)?.groupValues?.get(1)
            val foreground = layer("foreground") ?: continue
            val monochrome = layer("monochrome")
            val mono = if (monochrome != null)
                "    <monochrome android:drawable=\"$monochrome\" />\n" else ""
            java.io.File(res, "mipmap-night-anydpi/$name.xml").writeText(
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                    "<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
                    "    <background android:drawable=\"@drawable/bos_icon_background_night\" />\n" +
                    "    <foreground android:drawable=\"$foreground\" />\n" + mono +
                    "</adaptive-icon>\n",
            )
            done++
        }
        if (done == 0) throw PatchException("adaptive launcher icon not found for $names")
    }
}
