package org.ungoogled.patches.shared

import app.morphe.patcher.patch.PatchException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Original ColorOS launcher icons, day/night, without redrawn glyphs.
 *
 * The user rejected redrawn icons (1.0.39 invented, 1.0.40 matched-but-redrawn):
 * "use original ones for both night/day mode". Stock Calendar/File Manager/Documents
 * ship one light icon and no night variant, so the renamed clones stay on a white
 * tile in dark mode (the stock dark tile comes from the ColorOS system icon pack
 * keyed to the stock package).
 *
 * Method: the day icon is the untouched original resource from the user's own APK.
 * For night we add a drawable-night variant of the SAME resource, generated at
 * patch time from that original resource: bitmap icons get only their connected
 * near-white tile background recolored dark (flood fill from the border; the glyph
 * interior, pale sheet and highlights are enclosed by saturated glyph pixels and
 * stay pixel-identical), the Calendar vector keeps every original path and only
 * its background/date fill colors change. No OPPO artwork is copied into this
 * repository or the patch bundle; the transform runs locally in Morphe on the
 * user's input APK.
 *
 * Decoding uses the platform decoder through reflection, because patch code runs
 * both in Morphe Manager on Android (android.graphics.BitmapFactory, decodes PNG
 * and WebP) and in Morphe Desktop on the JVM (javax.imageio; stock JDK has no
 * WebP reader, so the bundled TwelveMonkeys ImageIO WebP plugin — pure Java,
 * BSD-3-Clause, pinned in patches/build.gradle.kts — is used there for the
 * Documents WebP icon). Encoding is a small pure-Kotlin PNG writer so the night
 * variant is identical on both platforms.
 */

class DecodedIcon(val width: Int, val height: Int, val pixels: IntArray)

private val log = java.util.logging.Logger.getLogger("OriginalIcons")

/** Anchor so the bundled WebP reader class is referenced from patch code. */
private fun webPReaderSpiClass(): Class<*> =
    com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi::class.java

private fun decodeWithAndroidBitmapFactory(bytes: ByteArray): DecodedIcon? {
    val factory = try {
        Class.forName("android.graphics.BitmapFactory")
    } catch (_: ClassNotFoundException) {
        return null
    }
    val bitmap = factory.getMethod(
        "decodeByteArray",
        ByteArray::class.java,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
    ).invoke(null, bytes, 0, bytes.size)
        ?: throw PatchException("BitmapFactory could not decode the original icon")
    val width = bitmap.javaClass.getMethod("getWidth").invoke(bitmap) as Int
    val height = bitmap.javaClass.getMethod("getHeight").invoke(bitmap) as Int
    val pixels = IntArray(width * height)
    bitmap.javaClass.getMethod(
        "getPixels",
        IntArray::class.java,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
    ).invoke(bitmap, pixels, 0, width, 0, 0, width, height)
    runCatching { bitmap.javaClass.getMethod("recycle").invoke(bitmap) }
    return DecodedIcon(width, height, pixels)
}

private fun bufferedImagePixels(image: Any): DecodedIcon {
    val width = image.javaClass.getMethod("getWidth").invoke(image) as Int
    val height = image.javaClass.getMethod("getHeight").invoke(image) as Int
    val pixels = IntArray(width * height)
    image.javaClass.getMethod(
        "getRGB",
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        IntArray::class.java,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
    ).invoke(image, 0, 0, width, height, pixels, 0, width)
    return DecodedIcon(width, height, pixels)
}

private fun decodeWithImageIo(bytes: ByteArray, label: String): DecodedIcon {
    val imageIo = Class.forName("javax.imageio.ImageIO")
    val image = imageIo.getMethod("read", java.io.InputStream::class.java)
        .invoke(null, ByteArrayInputStream(bytes))
    if (image != null) return bufferedImagePixels(image)

    // Stock JDK ImageIO has no WebP reader (Documents icon). Use the bundled
    // TwelveMonkeys WebP reader directly; it is pure Java and only ever runs
    // on the Desktop JVM path — Android decodes via BitmapFactory above.
    val spiClass = webPReaderSpiClass()
    val spi = spiClass.getDeclaredConstructor().newInstance()
    val reader = spiClass.getMethod("createReaderInstance").invoke(spi)
        ?: throw PatchException("could not create WebP reader for $label")
    // Invoke through the public javax.imageio.ImageReader API: the
    // TwelveMonkeys WebPImageReader class itself is not public, so reflective
    // invoke on methods obtained from reader.javaClass throws
    // IllegalAccessException (repro-proven on Morphe Desktop 2026-12-24).
    val imageReader = Class.forName("javax.imageio.ImageReader")
    try {
        val stream = imageIo.getMethod("createImageInputStream", Any::class.java)
            .invoke(null, ByteArrayInputStream(bytes))
            ?: throw PatchException("could not open image stream for $label")
        imageReader.getMethod(
            "setInput",
            Any::class.java,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        ).invoke(reader, stream, true, true)
        val webpImage = imageReader.getMethod("read", Int::class.javaPrimitiveType)
            .invoke(reader, 0)
            ?: throw PatchException("WebP reader returned no image for $label")
        return bufferedImagePixels(webpImage)
    } finally {
        runCatching { imageReader.getMethod("dispose").invoke(reader) }
    }
}

fun decodeOriginalIcon(bytes: ByteArray, label: String): DecodedIcon {
    decodeWithAndroidBitmapFactory(bytes)?.let { return it }
    return try {
        decodeWithImageIo(bytes, label)
    } catch (e: PatchException) {
        throw e
    } catch (e: Exception) {
        throw PatchException("could not decode original icon $label: ${e.message}")
    }
}

/**
 * Recolors only the connected near-white tile background to [darkRgb].
 *
 * Flood fill from the image border through transparent or near-white
 * low-saturation pixels. The glyph (saturated blue folder/pages, enclosed pale
 * sheet, interior highlights) is never reached and stays pixel-identical.
 * One-pixel antialiased edge pixels next to the background are blended toward
 * the dark tile by their estimated glyph coverage (saturation), so no white
 * halo remains. Alpha (tile silhouette) is preserved everywhere.
 */
fun nightVariantPixels(icon: DecodedIcon, darkRgb: Int, label: String): IntArray {
    val width = icon.width
    val height = icon.height
    val src = icon.pixels

    fun isBackgroundLike(pixel: Int): Boolean {
        val alpha = pixel ushr 24
        if (alpha < 16) return true
        val r = pixel shr 16 and 0xFF
        val g = pixel shr 8 and 0xFF
        val b = pixel and 0xFF
        val min = minOf(r, g, b)
        val max = maxOf(r, g, b)
        return min >= 238 && max - min <= 18
    }

    val visited = BooleanArray(width * height)
    val queue = ArrayDeque<Int>()
    fun seed(x: Int, y: Int) {
        val index = y * width + x
        if (!visited[index] && isBackgroundLike(src[index])) {
            visited[index] = true
            queue.addLast(index)
        }
    }
    for (x in 0 until width) {
        seed(x, 0)
        seed(x, height - 1)
    }
    for (y in 0 until height) {
        seed(0, y)
        seed(width - 1, y)
    }
    while (queue.isNotEmpty()) {
        val index = queue.removeFirst()
        val x = index % width
        val y = index / width
        if (x > 0) seed(x - 1, y)
        if (x < width - 1) seed(x + 1, y)
        if (y > 0) seed(x, y - 1)
        if (y < height - 1) seed(x, y + 1)
    }

    val darkR = darkRgb shr 16 and 0xFF
    val darkG = darkRgb shr 8 and 0xFF
    val darkB = darkRgb and 0xFF
    val out = src.copyOf()
    var recolored = 0
    var blended = 0
    for (y in 0 until height) {
        for (x in 0 until width) {
            val index = y * width + x
            val pixel = src[index]
            val alpha = pixel ushr 24
            if (visited[index]) {
                if (alpha >= 16) {
                    out[index] = (alpha shl 24) or (darkRgb and 0xFFFFFF)
                    recolored++
                }
                continue
            }
            if (alpha <= 200) continue
            val adjacentToBackground =
                (x > 0 && visited[index - 1]) ||
                    (x < width - 1 && visited[index + 1]) ||
                    (y > 0 && visited[index - width]) ||
                    (y < height - 1 && visited[index + width])
            if (!adjacentToBackground) continue
            val r = pixel shr 16 and 0xFF
            val g = pixel shr 8 and 0xFF
            val b = pixel and 0xFF
            val min = minOf(r, g, b)
            val saturation = maxOf(r, g, b) - min
            if (min >= 190 && saturation <= 90) {
                val coverage = (saturation / 170.0).coerceIn(0.0, 1.0)
                fun blend(channel: Int, dark: Int): Int =
                    Math.round(dark * (1.0 - coverage) + channel * coverage).toInt()
                out[index] = (alpha shl 24) or
                    (blend(r, darkR) shl 16) or
                    (blend(g, darkG) shl 8) or
                    blend(b, darkB)
                blended++
            }
        }
    }

    val total = width * height
    if (recolored < total / 10 || recolored > total * 3 / 4) {
        throw PatchException(
            "original icon $label: background recolor touched $recolored of $total pixels, " +
                "outside the expected tile-background range; refusing to ship a damaged icon",
        )
    }
    log.info(
        "Original icon $label: night background recolored $recolored px, " +
            "edge-blended $blended px, glyph pixels untouched",
    )
    return out
}

/**
 * Notes night variant: the original tile is saturated yellow paper with a
 * near-white pencil touching the top-right edge, so the near-white flood fill
 * above would recolor the pencil itself. Instead flood-fill only the connected
 * yellow paper (including its ruled lines and pencil shadow shading) from the
 * border and scale it down to near-black, matching the original international
 * dark tile from the user's screenshot (yellow/cream pencil and faint lines on
 * black), preserving the original gradient ratios so the lines stay faintly
 * visible. The pencil, its tip and cream antialiased edges are not
 * yellow-paper-like and stay pixel-identical. Alpha (tile silhouette) is
 * preserved; yellow antialiased silhouette pixels are recolored at any alpha
 * so no yellow dashed outline remains.
 */
fun notesNightVariantPixels(icon: DecodedIcon, label: String): IntArray {
    val width = icon.width
    val height = icon.height
    val src = icon.pixels

    fun isYellowPaper(pixel: Int): Boolean {
        val alpha = pixel ushr 24
        if (alpha < 16) return true
        val r = pixel shr 16 and 0xFF
        val g = pixel shr 8 and 0xFF
        val b = pixel and 0xFF
        // Strict saturation bounds: paper/lines/shadow have b <= ~90, while
        // the cream pencil and its wood shading have b >= ~130. A looser
        // predicate erodes the pencil edge and detaches the tip (preview
        // checked 2026-12-24); this one keeps the pencil pixel-identical.
        return r > 180 && g in 110..225 && b < 115 && r - b > 90 && g - b > 60
    }

    val visited = BooleanArray(width * height)
    val queue = ArrayDeque<Int>()
    fun seed(x: Int, y: Int) {
        val index = y * width + x
        if (!visited[index] && isYellowPaper(src[index])) {
            visited[index] = true
            queue.addLast(index)
        }
    }
    for (x in 0 until width) {
        seed(x, 0)
        seed(x, height - 1)
    }
    for (y in 0 until height) {
        seed(0, y)
        seed(width - 1, y)
    }
    while (queue.isNotEmpty()) {
        val index = queue.removeFirst()
        val x = index % width
        val y = index / width
        if (x > 0) seed(x - 1, y)
        if (x < width - 1) seed(x + 1, y)
        if (y > 0) seed(x, y - 1)
        if (y < height - 1) seed(x, y + 1)
    }

    // Ruled-line rows: horizontal rows whose mean green (left paper region)
    // dips against the rows above/below. Measured on 17.1.0 (180px icon):
    // dips of 9-19 at the ruled lines. Plain darkening would bury the lines
    // (they are darker than the paper); the international dark original shows
    // them faintly on black, so line-row paper pixels are lifted to faint
    // warm gray in proportion to the dip, everything else goes near-black.
    val rowMeanG = DoubleArray(height)
    val leftFrom = width / 12
    val leftTo = width * 95 / 180
    for (y in 0 until height) {
        var sum = 0L
        var count = 0
        for (x in leftFrom until leftTo) {
            val index = y * width + x
            if (visited[index] && (src[index] ushr 24) > 200) {
                sum += src[index] shr 8 and 0xFF
                count++
            }
        }
        rowMeanG[y] = if (count > 0) sum.toDouble() / count else 0.0
    }
    val rowDip = DoubleArray(height)
    for (y in 3 until height - 3) {
        rowDip[y] = (rowMeanG[y - 3] + rowMeanG[y + 3]) / 2 - rowMeanG[y]
    }

    val out = src.copyOf()
    var recolored = 0
    var linePixels = 0
    for (index in src.indices) {
        if (!visited[index]) continue
        val pixel = src[index]
        val alpha = pixel ushr 24
        if (alpha < 16) continue
        val r = pixel shr 16 and 0xFF
        val g = pixel shr 8 and 0xFF
        val b = pixel and 0xFF
        var outR = Math.round(r * 0.05).toInt()
        var outG = Math.round(g * 0.042).toInt()
        var outB = Math.round(b * 0.04 + 2).toInt()
        val y = index / width
        val dip = rowDip[y]
        if (dip > 6.0 && g < rowMeanG[y] + 6) {
            val strength = (dip / 18.0).coerceIn(0.0, 1.0) * 0.85
            outR = Math.round(outR * (1 - strength) + 54 * strength).toInt()
            outG = Math.round(outG * (1 - strength) + 46 * strength).toInt()
            outB = Math.round(outB * (1 - strength) + 34 * strength).toInt()
            linePixels++
        }
        out[index] = (alpha shl 24) or (outR shl 16) or (outG shl 8) or outB
        recolored++
    }

    val total = width * height
    if (recolored < total / 2 || recolored > total * 9 / 10) {
        throw PatchException(
            "original icon $label: yellow-paper-to-black recolor touched $recolored of $total pixels, " +
                "outside the expected paper-background range; refusing to ship a damaged icon",
        )
    }
    log.info(
        "Original icon $label: night paper background blackened $recolored px " +
            "($linePixels ruled-line px kept faint), pencil pixels untouched",
    )
    return out
}

/** Minimal RGBA PNG encoder (filter none, zlib via Deflater). */
fun encodePng(width: Int, height: Int, pixels: IntArray): ByteArray {
    val raw = ByteArrayOutputStream()
    var index = 0
    for (y in 0 until height) {
        raw.write(0)
        for (x in 0 until width) {
            val pixel = pixels[index++]
            raw.write(pixel shr 16 and 0xFF)
            raw.write(pixel shr 8 and 0xFF)
            raw.write(pixel and 0xFF)
            raw.write(pixel ushr 24)
        }
    }
    val deflater = Deflater(9)
    deflater.setInput(raw.toByteArray())
    deflater.finish()
    val compressed = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (!deflater.finished()) {
        val count = deflater.deflate(buffer)
        compressed.write(buffer, 0, count)
    }
    deflater.end()

    val png = ByteArrayOutputStream()
    png.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
    fun chunk(type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        png.write(data.size ushr 24)
        png.write(data.size ushr 16)
        png.write(data.size ushr 8)
        png.write(data.size)
        png.write(typeBytes)
        png.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        val value = crc.value
        png.write((value ushr 24).toInt())
        png.write((value ushr 16).toInt())
        png.write((value ushr 8).toInt())
        png.write(value.toInt())
    }
    val ihdr = ByteArrayOutputStream()
    fun writeInt(value: Int) {
        ihdr.write(value ushr 24)
        ihdr.write(value ushr 16)
        ihdr.write(value ushr 8)
        ihdr.write(value)
    }
    writeInt(width)
    writeInt(height)
    ihdr.write(8) // bit depth
    ihdr.write(6) // color type RGBA
    ihdr.write(0) // compression
    ihdr.write(0) // filter
    ihdr.write(0) // interlace
    chunk("IHDR", ihdr.toByteArray())
    chunk("IDAT", compressed.toByteArray())
    chunk("IEND", ByteArray(0))
    return png.toByteArray()
}

fun originalIconNightPng(originalBytes: ByteArray, darkRgb: Int, label: String): ByteArray {
    val icon = decodeOriginalIcon(originalBytes, label)
    val night = nightVariantPixels(icon, darkRgb, label)
    return encodePng(icon.width, icon.height, night)
}

fun originalNotesIconNightPng(originalBytes: ByteArray, label: String): ByteArray {
    val icon = decodeOriginalIcon(originalBytes, label)
    val night = notesNightVariantPixels(icon, label)
    return encodePng(icon.width, icon.height, night)
}
