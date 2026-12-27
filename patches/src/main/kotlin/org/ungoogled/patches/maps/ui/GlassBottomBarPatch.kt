package org.ungoogled.patches.maps.ui

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import org.ungoogled.patches.shared.Constants.COMPATIBILITY_MAPS
import org.ungoogled.patches.shared.Png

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
 * to Downloads/maps-glass-dump.txt via MediaStore (no new permission), with a copy in the app's external files folder. Local file only.
 */
@Suppress("unused")
val mapsGlassBarDiagnosticDumpPatch = bytecodePatch(
    name = "Glass bar diagnostic dump",
    description = "Writes maps-glass-dump.txt to the Downloads folder with " +
        "the bottom bar hierarchy, so a failed glass bar can be fixed from evidence. " +
        "Local file only, nothing is sent anywhere.",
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
 * by day and a Phone-style dark gradient background by night, same foreground (M / pin). Reads
 * the manifest icon names, copies their adaptive-icon foreground and
 * monochrome layers into mipmap-night-anydpi with the Brave/Phone gradient background
 * (#383838 top, #262626 centre, #141414 bottom).
 * Day resources are untouched. No artwork is added; layers are the app's
 * own references. Launcher may cache the icon across a theme switch.
 */
@Suppress("unused")
val mapsdayNightIconPatch = resourcePatch(
    name = "Day/night app icon",
    description = "Original Google launcher icon with a white background in light mode " +
        "and a dark grey gradient background in dark mode, like the Phone icon. " +
        "Same icon, colour follows the system theme.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAPS)
    execute {
        // Patcher 2.0 decodes resources on request: without this the decoded
        // res tree has no mipmap files and the icon lookup finds nothing
        // (BOS 1.0.8 Gmail patching failure). Decode before reading.
        decode("res/mipmap*", "res/drawable-anydpi*", "res/drawable*/maps*")
        val res = this["res"]
        // (resource type, name) pairs from every android:icon / roundIcon.
        val icons = linkedSetOf<Pair<String, String>>()
        document("AndroidManifest.xml").use { manifest ->
            val elements = manifest.getElementsByTagName("*")
            for (i in 0 until elements.length) {
                val element = elements.item(i) as org.w3c.dom.Element
                for (attr in listOf("android:icon", "android:roundIcon")) {
                    val value = element.getAttribute(attr)
                    val match = Regex("@(mipmap|drawable)/(.+)").matchEntire(value)
                    if (match != null) icons.add(match.groupValues[1] to match.groupValues[2])
                }
            }
        }
        // Graceful fallback: a cosmetic icon patch must never fail patching.
        // If anything about the icon layout is unexpected, leave the stock
        // icon in both modes and let the rest of the patches apply.
        if (icons.isNotEmpty()) {
            java.io.File(res, "drawable").mkdirs()
            val background = java.io.File(res, "drawable/bos_icon_background_night.xml")
            // Same Phone-style gradient as the Brave dark icon
            // (BOS 1.0.57/1.0.59): top lighter, centre #262626,
            // bottom into shadow, convex look. Not flat black.
            background.writeText("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<shape xmlns:android=\"http://schemas.android.com/apk/res/android\"\n    android:shape=\"rectangle\">\n    <gradient android:type=\"linear\" android:angle=\"270\"\n        android:startColor=\"#ff383838\" android:centerColor=\"#ff262626\"\n        android:centerY=\"0.5\" android:endColor=\"#ff141414\" />\n</shape>\n")
            var done = 0
            for ((type, name) in icons) {
                // Any qualifier variant of the type (mipmap-anydpi,
                // mipmap-anydpi-v26, mipmap-anydpi-v33, drawable-anydpi...),
                // preferring anydpi folders; the file must be an adaptive icon.
                val dirs = res.listFiles().orEmpty()
                    .filter { it.isDirectory && (it.name == type || it.name.startsWith("$type-")) }
                    .sortedByDescending { it.name.contains("anydpi") }
                val source = dirs.map { java.io.File(it, "$name.xml") }
                    .firstOrNull { it.isFile && it.readText().contains("<adaptive-icon") }
                    ?: continue
                val text = source.readText()
                // Copy the foreground / monochrome elements verbatim, so
                // inset and bitmap layers survive, not just drawable refs.
                fun layer(tag: String): String? =
                    Regex("<$tag\\b[^>]*(?:/>|>.*?</$tag>)", RegexOption.DOT_MATCHES_ALL)
                        .find(text)?.value
                var foreground = layer("foreground") ?: continue
                val monochrome = layer("monochrome")
                // The 2025 Maps foreground carries its own white square
                // baked in (device screenshot 1.0.15: white square pasted
                // inside the black night icon), unlike Gmail's
                // transparent M. Putting black behind it is not enough:
                // make the baked white transparent in a night copy of
                // the foreground, keeping the gradient pin itself, so
                // the pin sits directly on the gradient background at the
                // same scale. Day resources untouched; any unexpected
                // layout falls back to the copied foreground.
                try {
                    val fgRef = Regex(
                        "android:drawable=\"@(mipmap|drawable)/([^\"]+)\"",
                    ).find(foreground)
                    if (fgRef != null) {
                        val fgType = fgRef.groupValues[1]
                        val fgName = fgRef.groupValues[2]
                        val nightName = "bos_" + fgName + "_night"
                        var made = false
                        val fgDirs = res.listFiles().orEmpty()
                            .filter { it.isDirectory && (it.name == fgType || it.name.startsWith("$fgType-")) }
                        for (dir in fgDirs) {
                            val pngFile = java.io.File(dir, "$fgName.png")
                            if (pngFile.isFile) {
                                val png = Png.decode(pngFile.readBytes())
                                val out = png.argb.copyOf()
                                for (i in out.indices) {
                                    val c = out[i]
                                    val a = c ushr 24
                                    if (a == 0) continue
                                    val r = (c shr 16) and 0xff
                                    val g = (c shr 8) and 0xff
                                    val b = c and 0xff
                                    val lo = minOf(r, g, b)
                                    val hi = maxOf(r, g, b)
                                    // Near-white, low saturation = baked
                                    // background (incl. pin centre). Fade
                                    // alpha by whiteness so anti-aliased
                                    // pin edges stay clean on the gradient.
                                    if (lo > 130 && hi - lo < 60) {
                                        val keep = if (lo > 190) 0 else ((190 - lo) * 255 / 60).coerceIn(0, 255)
                                        out[i] = ((a * keep / 255) shl 24) or (c and 0xffffff)
                                    }
                                }
                                java.io.File(dir, "$nightName.png")
                                    .writeBytes(Png(png.width, png.height, out).encodeRgba())
                                made = true
                            }
                            val xmlFile = java.io.File(dir, "$fgName.xml")
                            if (!made && xmlFile.isFile) {
                                val xml = xmlFile.readText()
                                if (xml.contains("<vector")) {
                                    // Drop white-filled paths (the baked
                                    // square), keep the pin paths.
                                    // Drop any near-white filled path in
                                    // every colour format (#RGB, #ARGB,
                                    // #RRGGBB, #AARRGGBB): the baked
                                    // square survived 1.0.18 as a square
                                    // inside the night icon.
                                    val stripped = Regex(
                                        "<path\b[^>]*(?:/>|>.*?</path>)",
                                        RegexOption.DOT_MATCHES_ALL,
                                    ).replace(xml) { m ->
                                        val fill = Regex(
                                            "android:fillColor=\"#([0-9a-fA-F]+)\"",
                                        ).find(m.value)?.groupValues?.get(1)
                                        val rgb = when (fill?.length) {
                                            3 -> fill.map { "$it$it" }.joinToString("")
                                            4 -> fill.drop(1).map { "$it$it" }.joinToString("")
                                            6 -> fill
                                            8 -> fill.drop(2)
                                            else -> null
                                        }
                                        val nearWhite = rgb != null &&
                                            rgb.chunked(2).all { it.toInt(16) > 140 }
                                        if (nearWhite) "" else m.value
                                    }
                                    if (stripped != xml) {
                                        java.io.File(dir, "$nightName.xml").writeText(stripped)
                                        made = true
                                    }
                                }
                            }
                        }
                        if (made) {
                            foreground = foreground.replace(
                                "@$fgType/$fgName", "@$fgType/$nightName",
                            )
                        }
                    }
                } catch (ignored: Exception) {
                    // Cosmetic: keep the copied foreground on any surprise.
                }
                // Keep the original foreground inset: stripping it
                // (1.0.19) enlarged the foreground layer and left a
                // visible square inside the night icon (1.0.20
                // screenshot). Gradient background, day untouched.
                val nightDir = if (type == "mipmap") "mipmap-night-anydpi" else "drawable-night-anydpi"
                java.io.File(res, nightDir).mkdirs()
                java.io.File(res, "$nightDir/$name.xml").writeText(
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                        "<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
                        "    <background android:drawable=\"@drawable/bos_icon_background_night\" />\n" +
                        "    " + foreground + "\n" +
                        (if (monochrome != null) "    " + monochrome + "\n" else "") +
                        "</adaptive-icon>\n",
                )
                // Belt and braces (Maps stayed white at night in 1.0.9
                // while Gmail went black): also write the night icon
                // into every anydpi qualifier combo the app ships
                // (night-anydpi-v26, night-anydpi-v33, ...), and a
                // night override of the stock background resource
                // itself, so whichever resource the launcher resolves
                // at night, its background is the gradient. Day untouched.
                val nightIcon = java.io.File(res, "$nightDir/$name.xml").readText()
                for (dir in dirs) {
                    if (!dir.name.contains("anydpi")) continue
                    val combo = type + "-night-" + dir.name.removePrefix("$type-")
                    if (combo == nightDir) continue
                    java.io.File(res, combo).mkdirs()
                    java.io.File(res, "$combo/$name.xml").writeText(nightIcon)
                }
                val bgRef = Regex(
                    "<background\\b[^>]*android:drawable=\"@(mipmap|drawable)/([^\"]+)\"",
                ).find(text)
                if (bgRef != null) {
                    val bgType = bgRef.groupValues[1]
                    val bgName = bgRef.groupValues[2]
                    for (dirName in listOf("$bgType-night", "$bgType-night-anydpi")) {
                        java.io.File(res, dirName).mkdirs()
                        java.io.File(res, "$dirName/$bgName.xml").writeText("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<shape xmlns:android=\"http://schemas.android.com/apk/res/android\"\n    android:shape=\"rectangle\">\n    <gradient android:type=\"linear\" android:angle=\"270\"\n        android:startColor=\"#ff383838\" android:centerColor=\"#ff262626\"\n        android:centerY=\"0.5\" android:endColor=\"#ff141414\" />\n</shape>\n")
                    }
                }
                done++
            }
            if (done == 0) background.delete()
        }
    }
}
