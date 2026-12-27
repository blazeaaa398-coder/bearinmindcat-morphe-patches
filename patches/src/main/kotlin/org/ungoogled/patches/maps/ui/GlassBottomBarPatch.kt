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

/** Brave/Phone night gradient stops, by canvas height fraction. */
private fun bosGradientColor(frac: Double): Int {
    val f = frac.coerceIn(0.0, 1.0)
    fun lerp(a: Int, b: Int, t: Double) = (a + (b - a) * t).toInt()
    val v = if (f < 0.5) lerp(0x38, 0x26, f * 2) else lerp(0x26, 0x14, (f - 0.5) * 2)
    return (0xff shl 24) or (v shl 16) or (v shl 8) or v
}

/** Premultiplied bilinear sample, so transparent edges make no halo. */
private fun bosSample(src: Png, x: Double, y: Double): DoubleArray {
    val x0 = kotlin.math.floor(x).toInt().coerceIn(0, src.width - 1)
    val y0 = kotlin.math.floor(y).toInt().coerceIn(0, src.height - 1)
    val x1 = minOf(x0 + 1, src.width - 1)
    val y1 = minOf(y0 + 1, src.height - 1)
    val tx = (x - x0).coerceIn(0.0, 1.0)
    val ty = (y - y0).coerceIn(0.0, 1.0)
    val out = DoubleArray(4)
    val pts = arrayOf(
        Triple(x0, y0, (1 - tx) * (1 - ty)), Triple(x1, y0, tx * (1 - ty)),
        Triple(x0, y1, (1 - tx) * ty), Triple(x1, y1, tx * ty),
    )
    for ((px, py, wgt) in pts) {
        val c = src.argb[py * src.width + px]
        val a = (c ushr 24) / 255.0
        out[0] += a * wgt
        out[1] += ((c shr 16) and 0xff) * a * wgt
        out[2] += ((c shr 8) and 0xff) * a * wgt
        out[3] += (c and 0xff) * a * wgt
    }
    return out
}

private fun bosResize(src: Png, w: Int, h: Int): Png {
    val out = IntArray(w * h)
    val kx = maxOf(1, minOf(4, src.width / maxOf(1, w)))
    val ky = maxOf(1, minOf(4, src.height / maxOf(1, h)))
    for (y in 0 until h) for (x in 0 until w) {
        val acc = DoubleArray(4)
        for (sy in 0 until ky) for (sx in 0 until kx) {
            val px = (x + (sx + 0.5) / kx) * src.width / w - 0.5
            val py = (y + (sy + 0.5) / ky) * src.height / h - 0.5
            val s = bosSample(src, px, py)
            for (i in 0..3) acc[i] += s[i] / (kx * ky)
        }
        val a = acc[0].coerceIn(0.0, 1.0)
        fun ch(i: Int) = if (a <= 0.001) 0 else (acc[i] / a).toInt().coerceIn(0, 255)
        out[y * w + x] = ((a * 255).toInt() shl 24) or (ch(1) shl 16) or (ch(2) shl 8) or ch(3)
    }
    return Png(w, h, out)
}

/**
 * Night foreground, Brave-proven method (dark lion icon works on Bos's
 * ColorOS dock): the stock pin foreground at its ORIGINAL canvas scale,
 * near-white (baked white square and/or pin centre) soft-faded to
 * transparent, supersampled 4x for smooth HQ edges. The Brave/Phone
 * gradient lives in the adaptive BACKGROUND layer, which always fills
 * the mask to every edge, so it shows around the pin and through its
 * centre. No inset re-scaling: the stock foreground canvas already
 * places the pin at the original size (1.0.68 placed it inside an
 * extra inset and the pin came out much smaller on device), and no
 * legacy/bitmap PNG (ColorOS pads those into a small square inside a
 * black frame, 1.0.64-1.0.68). Artwork is derived from the Maps being
 * patched at patch time, so no Google artwork ships with the patch;
 * the stock foreground is already the high-quality original pin.
 */
private fun bosNightForeground(src: Png, canvas: Int): Png {
    val up = bosResize(src, src.width * 4, src.height * 4)
    val px = up.argb.copyOf()
    for (i in px.indices) {
        val c = px[i]
        val a = c ushr 24
        if (a == 0) continue
        val r = (c shr 16) and 0xff
        val g = (c shr 8) and 0xff
        val b = c and 0xff
        val lo = minOf(r, g, b)
        val hi = maxOf(r, g, b)
        val sat = hi - lo
        var wgt = ((lo - 130) / 60.0).coerceIn(0.0, 1.0) *
            (1 - (sat / 60.0).coerceIn(0.0, 1.0))
        wgt = wgt * wgt * (3 - 2 * wgt)
        if (wgt <= 0.0) continue
        val na = (a * (1 - wgt)).toInt().coerceIn(0, 255)
        px[i] = (na shl 24) or (c and 0xffffff)
    }
    return bosResize(Png(up.width, up.height, px), canvas, canvas)
}

/** Baked night legacy icon: Brave gradient filling the whole canvas,
 *  pin composited over it at original scale, white centre gradient.
 *  YouTube-proven on Bos's ColorOS (approved 1.0.67): the launcher
 *  picks the night legacy PNG per density, so without it Maps fell
 *  back to the stock legacy square on a black plate with black gaps
 *  at the sides/top/bottom through 1.0.64-1.0.69, whatever the
 *  adaptive layers said. */
private fun bosNightLegacy(pin: Png, canvas: Int): Png {
    val out = IntArray(canvas * canvas) {
        bosGradientColor((it / canvas).toDouble() / canvas)
    }
    for (y in 0 until minOf(canvas, pin.height)) {
        for (x in 0 until minOf(canvas, pin.width)) {
            val c = pin.argb[y * pin.width + x]
            val a = (c ushr 24) / 255.0
            if (a <= 0.001) continue
            val bg = out[y * canvas + x]
            fun mix(fg: Int, bgc: Int) =
                (fg * a + bgc * (1 - a)).toInt().coerceIn(0, 255)
            out[y * canvas + x] = (0xff shl 24) or
                (mix((c shr 16) and 0xff, (bg shr 16) and 0xff) shl 16) or
                (mix((c shr 8) and 0xff, (bg shr 8) and 0xff) shl 8) or
                mix(c and 0xff, bg and 0xff)
        }
    }
    return Png(canvas, canvas, out)
}

/**
 * BOS launcher icon full replacement: original pin at original size on
 * the Brave/Phone dark gradient filling the whole icon to the mask
 * edges and through the pin centre, no square, no black gaps.
 * Bear patcher 2.0 has no resourceFile (CI failure v2.10.75-77,
 * Brave fork is on patcher 2.3): night resources are decoded-tree
 * writes, foreground bos_maps_pin_night without inset, legacy icon
 * baked with Brave gradient inserts around and inside the pin so
 * the whole canvas is one continuous gradient, no black gaps.
 * night qualifier before density/version (mipmap-night-anydpi-v26),
 * foreground layer copied verbatim (insets included), no monochrome
 * layer at night, no legacy PNG shadowing the adaptive icon.
 */
@Suppress("unused")
val mapsdayNightIconPatch = resourcePatch(
    name = "Day/night app icon (legacy, superseded)",
    description = "Original Google launcher icon with a white background in light mode " +
        "and a dark grey gradient background in dark mode, like the Phone icon. " +
        "Same icon, colour follows the system theme.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_MAPS)
    execute {
        decode("res/mipmap*", "res/drawable*")
        val res = this["res"]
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
        // Full icon replacement, existing paths only. Bear patcher 2.0
        // does not compile NEW resource files added to the decoded tree
        // (night variants through 1.0.64-1.0.71 never reached the APK,
        // hence the unchanged square-in-black-frame on device), and it
        // has no resourceFile. So demolish the stock icon in place:
        // overwrite the existing adaptive background with the Brave
        // gradient, the existing foreground PNGs with the original pin
        // (white faded out, gradient shows through its centre), and the
        // existing legacy PNGs with baked gradient+pin to every edge.
        // If stock ships night-qualified icon dirs, only those are
        // overwritten and day stays stock; otherwise the one icon
        // becomes the dark Brave-gradient icon day and night, which is
        // the full replacement Bos ordered over the square.
        val gradientXml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
            "<shape xmlns:android=\"http://schemas.android.com/apk/res/android\" " +
            "android:shape=\"rectangle\">\n" +
            "    <gradient android:type=\"linear\" android:angle=\"270\" " +
            "android:startColor=\"#ff383838\" android:centerColor=\"#ff262626\" " +
            "android:centerY=\"0.5\" android:endColor=\"#ff141414\" />\n</shape>\n"
        for ((type, name) in icons) {
            val allDirs = res.listFiles().orEmpty().filter { it.isDirectory }
            val adaptiveDirs = allDirs.filter {
                (it.name == type || it.name.startsWith("$type-")) &&
                    java.io.File(it, "$name.xml").let { f ->
                        f.isFile && f.readText().contains("<adaptive-icon")
                    }
            }
            if (adaptiveDirs.isEmpty()) continue
            val nightDirs = adaptiveDirs.filter { it.name.contains("-night") }
            val targetDirs = if (nightDirs.isNotEmpty()) nightDirs else adaptiveDirs
            val nightOnly = nightDirs.isNotEmpty()
            fun qualifierOk(dirName: String) =
                !nightOnly || dirName.contains("-night")
            val text = java.io.File(targetDirs.first(), "$name.xml").readText()
            val fgRef = Regex(
                "<foreground\\b[^>]*android:drawable=\"@(mipmap|drawable)/([^\"]+)\"",
            ).find(text)
            val bgRef = Regex(
                "<background\\b[^>]*android:drawable=\"@(mipmap|drawable|color)/([^\"]+)\"",
            ).find(text)
            // Best stock pin foreground, original HQ artwork.
            var best: Png? = null
            if (fgRef != null) {
                for (dir in allDirs.filter { qualifierOk(it.name) }) {
                    val f = java.io.File(dir, "${fgRef.groupValues[2]}.png")
                    if (f.isFile) {
                        val png = Png.decode(f.readBytes())
                        if (best == null || png.width > best.width) best = png
                    }
                }
            }
            val pinBest = best ?: continue
            // Background: overwrite existing background resource files.
            if (bgRef != null && bgRef.groupValues[1] != "color") {
                for (dir in allDirs.filter {
                    qualifierOk(it.name) &&
                        (it.name == bgRef.groupValues[1] ||
                            it.name.startsWith("${bgRef.groupValues[1]}-"))
                }) {
                    val xml = java.io.File(dir, "${bgRef.groupValues[2]}.xml")
                    if (xml.isFile) xml.writeText(gradientXml)
                    val pngF = java.io.File(dir, "${bgRef.groupValues[2]}.png")
                    if (pngF.isFile) {
                        val old = Png.decode(pngF.readBytes())
                        val grad = Png(old.width, old.height, IntArray(old.width * old.height) {
                            bosGradientColor((it / old.width).toDouble() / old.height)
                        })
                        pngF.writeBytes(grad.encodeRgba())
                    }
                }
            }
            // Foreground: overwrite existing pin PNGs in place, same
            // canvas size each, white faded to transparent.
            if (fgRef != null) {
                for (dir in allDirs.filter { qualifierOk(it.name) }) {
                    val f = java.io.File(dir, "${fgRef.groupValues[2]}.png")
                    if (f.isFile) {
                        val old = Png.decode(f.readBytes())
                        f.writeBytes(
                            bosNightForeground(pinBest, old.width).encodeRgba(),
                        )
                    }
                    // Monochrome layer if present beside foreground:
                    // leave silhouette, launcher tints it.
                }
            }
            // Legacy icon PNGs: overwrite existing, baked gradient+pin
            // filling the whole canvas, no black gaps, pin scaled from
            // the original foreground canvas proportion.
            for (dir in allDirs.filter {
                qualifierOk(it.name) &&
                    (it.name == type || it.name.startsWith("$type-"))
            }) {
                val f = java.io.File(dir, "$name.png")
                if (f.isFile) {
                    val old = Png.decode(f.readBytes())
                    val pin = bosNightForeground(pinBest, old.width)
                    f.writeBytes(bosNightLegacy(pin, old.width).encodeRgba())
                }
            }
            // Adaptive XML itself: drop monochrome (themed-icon tint
            // would recolour the pin), keep stock bg/fg references
            // whose files were overwritten above. If background was a
            // colour, point it at the foreground drawable's sibling
            // background name only when that file exists; otherwise
            // keep the colour reference (gradient legacy still applies).
            for (dir in targetDirs) {
                val f = java.io.File(dir, "$name.xml")
                var xml = f.readText()
                xml = xml.replace(
                    Regex("<monochrome\\b[^>]*(?:/>|>.*?</monochrome>)",
                        RegexOption.DOT_MATCHES_ALL), "",
                )
                f.writeText(xml)
            }
        }
    }
}
