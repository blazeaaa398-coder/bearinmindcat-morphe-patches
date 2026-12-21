package org.ungoogled.patches.maps.ui

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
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

/**
 * BOS day/night launcher icon: the original Google icon, white background
 * by day and black background by night, same foreground (M / pin). Reads
 * the manifest icon names, copies their adaptive-icon foreground and
 * monochrome layers into mipmap-night-anydpi with a black background.
 * Day resources are untouched. No artwork is added; layers are the app's
 * own references. Launcher may cache the icon across a theme switch.
 */
@Suppress("unused")
val mapsdayNightIconPatch = resourcePatch(
    name = "Day/night app icon",
    description = "Original Google launcher icon with a white background in light mode " +
        "and a black background in dark mode. Same icon, colour follows the system theme.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAPS)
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
