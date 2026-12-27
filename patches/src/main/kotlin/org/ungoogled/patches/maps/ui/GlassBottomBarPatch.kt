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
 * Full-bleed night foreground: the pin at its original scale on the
 * Brave gradient filling the whole canvas to the mask edges. The
 * 1.0.64 icon showed the gradient only as an inner square with a black
 * frame around it and a blurry pin (device screenshot): the foreground
 * bitmap bounds/inset confined the gradient. Here the largest stock
 * foreground is supersampled 2x, near-white (baked square + pin centre)
 * is soft-blended into the gradient by canvas height (Brave HQ method,
 * smooth edges, no fringe), then placed at the original inset scale on
 * a gradient canvas with no inset of its own, per density.
 */
private fun bosNightPin(src: Png, canvas: Int, insetX: Double, insetY: Double): Png {
    // Transparent pin only (Brave-proven adaptive design): the gradient
    // lives in the BACKGROUND layer, which always fills the mask.
    // 1.0.65 made the foreground itself an opaque gradient canvas;
    // ColorOS shrinks the foreground layer inside the mask, so Бос saw
    // a gradient square inside a black frame. Here near-white (baked
    // square + pin centre) fades to transparent, pin colours stay,
    // supersampled 2x for smooth HQ edges, original inset scale.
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
    val processed = Png(up.width, up.height, px)
    val placedW = maxOf(1, (canvas * (1 - 2 * insetX)).toInt())
    val placedH = maxOf(1, (canvas * (1 - 2 * insetY)).toInt())
    val scaled = bosResize(processed, placedW, placedH)
    val out = IntArray(canvas * canvas) { 0 }
    val ox = (canvas - placedW) / 2
    val oy = (canvas - placedH) / 2
    for (y in 0 until placedH) for (x in 0 until placedW) {
        out[(oy + y) * canvas + ox + x] = scaled.argb[y * placedW + x]
    }
    return Png(canvas, canvas, out)
}

/** Legacy (non-adaptive) night icon: gradient filled to every edge
 *  with the transparent pin composited on top, so a launcher using
 *  the legacy PNG also shows no frame. */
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
 * BOS day/night launcher icon: original pin, white by day, Brave/Phone
 * dark gradient by night filling the whole icon to the mask edges
 * (full-bleed per-density PNG background + foreground, pin supersampled
 * HQ at original scale, white centre shows the gradient by height).
 * Day resources untouched.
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
        if (icons.isNotEmpty()) {
            val densities = listOf(
                "mdpi" to 108, "hdpi" to 162, "xhdpi" to 216,
                "xxhdpi" to 324, "xxxhdpi" to 432,
            )
            val gradientXml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                "<shape xmlns:android=\"http://schemas.android.com/apk/res/android\" " +
                "android:shape=\"rectangle\">\n" +
                "    <gradient android:type=\"linear\" android:angle=\"270\" " +
                "android:startColor=\"#ff383838\" android:centerColor=\"#ff262626\" " +
                "android:centerY=\"0.5\" android:endColor=\"#ff141414\" />\n</shape>\n"
            // Full-bleed gradient background: shape XML (Brave-proven
            // location) plus per-density PNGs, so no launcher can inset
            // it into an inner square with a black frame (1.0.64).
            // resourceFile registers new resources with the patcher
            // (Brave-proven); plain File writes under res/ are not
            // guaranteed to be compiled in. Background is the gradient
            // shape XML only: a same-name PNG in density folders can
            // shadow/conflict with it during resource resolution.
            java.io.File(res, "drawable-night/bos_icon_background_night.xml").apply {
                parentFile.mkdirs()
                writeText(gradientXml)
            }
            var done = 0
            for ((type, name) in icons) {
                val dirs = res.listFiles().orEmpty()
                    .filter { it.isDirectory && (it.name == type || it.name.startsWith("$type-")) }
                    .filter { !it.name.contains("-night") }
                    .sortedByDescending { it.name.contains("anydpi") }
                val source = dirs.map { java.io.File(it, "$name.xml") }
                    .firstOrNull { it.isFile && it.readText().contains("<adaptive-icon") }
                    ?: continue
                val text = source.readText()
                fun layer(tag: String): String? =
                    Regex("<$tag\\b[^>]*(?:/>|>.*?</$tag>)", RegexOption.DOT_MATCHES_ALL)
                        .find(text)?.value
                var foreground = layer("foreground") ?: continue
                fun inset(attr: String): Double {
                    val v = Regex("android:$attr=\"([0-9.]+)(%|dp)\"")
                        .find(foreground) ?: return 0.0
                    val n = v.groupValues[1].toDoubleOrNull() ?: return 0.0
                    return (if (v.groupValues[2] == "%") n / 100 else n / 108)
                        .coerceIn(0.0, 0.4)
                }
                val insetX = maxOf(inset("insetLeft"), inset("inset"))
                val insetY = maxOf(inset("insetTop"), inset("inset"))
                var hq = false
                try {
                    val fgRef = Regex(
                        "android:drawable=\"@(mipmap|drawable)/([^\"]+)\"",
                    ).find(foreground)
                    if (fgRef != null) {
                        val fgType = fgRef.groupValues[1]
                        val fgName = fgRef.groupValues[2]
                        val fgDirs = res.listFiles().orEmpty()
                            .filter {
                                it.isDirectory && !it.name.contains("-night") &&
                                    (it.name == fgType || it.name.startsWith("$fgType-") ||
                                        it.name.startsWith("drawable-") ||
                                        it.name.startsWith("mipmap-"))
                            }
                        var best: Png? = null
                        for (dir in fgDirs) {
                            val pngFile = java.io.File(dir, "$fgName.png")
                            if (pngFile.isFile) {
                                val png = Png.decode(pngFile.readBytes())
                                if (best == null || png.width > best.width) best = png
                            }
                        }
                        if (best != null) {
                            for ((density, size) in densities) {
                                val pin = bosNightPin(best, size, insetX, insetY)
                                java.io.File(res, "drawable-night-$density/bos_maps_pin_night.png").apply {
                                    parentFile.mkdirs()
                                    writeBytes(pin.encodeRgba())
                                }
                                // Single-layer full icon PNG, gradient+pin
                                // to every edge (legacy + bitmap source).
                                val full = bosNightLegacy(pin, size)
                                java.io.File(res, "$type-night-$density/$name.png").apply {
                                    parentFile.mkdirs()
                                    writeBytes(full.encodeRgba())
                                }
                                java.io.File(res, "drawable-night-$density/bos_maps_icon_night.png").apply {
                                    parentFile.mkdirs()
                                    writeBytes(full.encodeRgba())
                                }
                            }
                            foreground =
                                "<foreground android:drawable=\"@drawable/bos_maps_pin_night\" />"
                            hq = true
                        }
                    }
                } catch (ignored: Exception) {
                    // Cosmetic: fall back to the copied foreground.
                }
                if (!hq) {
                    // Vector/other foreground: keep it verbatim; the
                    // full-bleed PNG background still fills the mask.
                }
                val nightDir = if (type == "mipmap") "mipmap-night-anydpi" else "drawable-night-anydpi"
                // Single-layer night icon, NOT adaptive-icon: device
                // verdicts 1.0.64-1.0.67 show ColorOS keeps an inner
                // gradient square with a black frame whatever the
                // adaptive layers are (opaque foreground canvas, then
                // transparent pin over gradient background - square
                // unchanged). Adaptive path is dead on this launcher,
                // so the night icon is one whole HQ PNG, gradient+pin
                // baked to every edge, referenced as a bitmap. No
                // layers for the launcher to shrink, no monochrome.
                val nightIcon = if (hq) {
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                        "<bitmap xmlns:android=\"http://schemas.android.com/apk/res/android\" " +
                        "android:src=\"@drawable/bos_maps_icon_night\" " +
                        "android:gravity=\"fill\" />\n"
                } else {
                    "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n" +
                        "<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\">\n" +
                        "    <background android:drawable=\"@drawable/bos_icon_background_night\" />\n" +
                        "    " + foreground + "\n" +
                        "</adaptive-icon>\n"
                }
                java.io.File(res, "$nightDir/$name.xml").apply {
                    parentFile.mkdirs()
                    writeText(nightIcon)
                }
                for (dir in dirs) {
                    if (!dir.name.contains("anydpi")) continue
                    val combo = type + "-night-" + dir.name.removePrefix("$type-")
                    if (combo == nightDir) continue
                    java.io.File(res, "$combo/$name.xml").apply {
                        parentFile.mkdirs()
                        writeText(nightIcon)
                    }
                }
                val bgRef = Regex(
                    "<background\\b[^>]*android:drawable=\"@(mipmap|drawable)/([^\"]+)\"",
                ).find(text)
                if (bgRef != null) {
                    val bgType = bgRef.groupValues[1]
                    val bgName = bgRef.groupValues[2]
                    java.io.File(res, "$bgType-night/$bgName.xml").apply {
                        parentFile.mkdirs()
                        writeText(gradientXml)
                    }
                }
                done++
            }
            if (done == 0) {
                java.io.File(res, "drawable-night/bos_icon_background_night.xml").delete()
            }
        }
    }
}
