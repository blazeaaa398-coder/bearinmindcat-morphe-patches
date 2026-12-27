package org.ungoogled.patches.shared

import app.morphe.patcher.patch.PatchException
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Just enough PNG to edit the app's own images while patching.
 *
 * Deliberately not java.awt / javax.imageio: Morphe Manager runs patches ON
 * THE PHONE, where neither exists, so anything that touches pixels has to work
 * with java.util.zip alone. Covers what Android's build tools emit:
 * greyscale, RGB, palette, grey+alpha and RGBA at 1/2/4/8/16-bit depth
 * (sub-byte depths for greyscale/palette, e.g. Maps' 1-bit mask PNGs),
 * non-interlaced. Anything else fails loudly rather than producing a
 * wrong image.
 */
class Png(val width: Int, val height: Int, val argb: IntArray) {

    /** Grey + alpha (colour type 4), the format of Maps' tinted mask PNGs. */
    fun encodeGreyAlpha(): ByteArray = encode(4, 2) { x, y, out, o ->
        val c = argb[y * width + x]
        out[o] = ((c shr 16) and 0xff).toByte()
        out[o + 1] = (c ushr 24).toByte()
    }

    fun encodeRgba(): ByteArray = encode(6, 4) { x, y, out, o ->
        val c = argb[y * width + x]
        out[o] = ((c shr 16) and 0xff).toByte()
        out[o + 1] = ((c shr 8) and 0xff).toByte()
        out[o + 2] = (c and 0xff).toByte()
        out[o + 3] = (c ushr 24).toByte()
    }

    private inline fun encode(colourType: Int, bpp: Int, pixel: (Int, Int, ByteArray, Int) -> Unit): ByteArray {
        val stride = width * bpp
        val raw = ByteArray(height * (stride + 1))
        var prev = ByteArray(stride)
        val cur = ByteArray(stride)
        val trial = ByteArray(stride)
        for (y in 0 until height) {
            for (x in 0 until width) pixel(x, y, cur, x * bpp)
            // Per-row filter chosen by the usual minimum-sum-of-absolute-values heuristic.
            var bestFilter = 0
            var bestSum = Long.MAX_VALUE
            val best = ByteArray(stride)
            for (f in 0..4) {
                applyFilter(f, cur, prev, bpp, trial)
                var sum = 0L
                for (b in trial) sum += kotlin.math.abs(b.toInt())
                if (sum < bestSum) { bestSum = sum; bestFilter = f; trial.copyInto(best) }
            }
            val row = y * (stride + 1)
            raw[row] = bestFilter.toByte()
            best.copyInto(raw, row + 1)
            prev = cur.copyOf()
        }
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.write(SIGNATURE)
        chunk(out, "IHDR", ByteArrayOutputStream().also { h ->
            DataOutputStream(h).apply { writeInt(width); writeInt(height); write(8); write(colourType); write(0); write(0); write(0) }
        }.toByteArray())
        chunk(out, "IDAT", deflate(raw))
        chunk(out, "IEND", ByteArray(0))
        return bytes.toByteArray()
    }

    companion object {
        private val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

        fun decode(data: ByteArray): Png {
            if (data.size < 8 || !data.copyOfRange(0, 8).contentEquals(SIGNATURE)) throw PatchException("not a PNG")
            var pos = 8
            var width = 0; var height = 0; var depth = 0; var type = -1; var interlace = 0
            var palette = IntArray(0)
            var trns: ByteArray? = null
            val idat = ByteArrayOutputStream()
            while (pos + 8 <= data.size) {
                val len = int32(data, pos)
                val name = String(data, pos + 4, 4, Charsets.US_ASCII)
                val body = pos + 8
                when (name) {
                    "IHDR" -> {
                        width = int32(data, body); height = int32(data, body + 4)
                        depth = data[body + 8].toInt() and 0xff; type = data[body + 9].toInt() and 0xff
                        interlace = data[body + 12].toInt() and 0xff
                    }
                    "PLTE" -> palette = IntArray(len / 3) { i ->
                        val o = body + i * 3
                        (0xff shl 24) or ((data[o].toInt() and 0xff) shl 16) or ((data[o + 1].toInt() and 0xff) shl 8) or (data[o + 2].toInt() and 0xff)
                    }
                    "tRNS" -> trns = data.copyOfRange(body, body + len)
                    "IDAT" -> idat.write(data, body, len)
                    "IEND" -> break
                }
                pos = body + len + 4
            }
            if (interlace != 0) throw PatchException("unsupported PNG: bit depth $depth, interlace $interlace")
            val channels = when (type) { 0 -> 1; 2 -> 3; 3 -> 1; 4 -> 2; 6 -> 4; else -> throw PatchException("unsupported PNG colour type $type") }
            val depthOk = when (type) {
                0 -> depth == 1 || depth == 2 || depth == 4 || depth == 8 || depth == 16
                3 -> depth == 1 || depth == 2 || depth == 4 || depth == 8
                else -> depth == 8 || depth == 16
            }
            if (!depthOk) throw PatchException("unsupported PNG: bit depth $depth, colour type $type")
            // Filter distance is whole bytes per pixel, at least 1 for
            // sub-byte depths; rows pack samples MSB-first.
            val bitsPerPixel = channels * depth
            val filterBpp = maxOf(1, (bitsPerPixel + 7) / 8)
            val stride = (width * bitsPerPixel + 7) / 8
            val raw = inflate(idat.toByteArray(), height * (stride + 1))
            val argb = IntArray(width * height)
            val maxSample = (1 shl depth) - 1
            var prev = ByteArray(stride)
            val cur = ByteArray(stride)
            for (y in 0 until height) {
                val row = y * (stride + 1)
                unfilter(raw[row].toInt() and 0xff, raw, row + 1, prev, filterBpp, cur)
                // Raw sample (0..maxSample) of channel c of pixel x.
                fun sample(x: Int, c: Int): Int {
                    val bitPos = (x * channels + c) * depth
                    if (depth == 16) {
                        val o = bitPos / 8
                        return ((cur[o].toInt() and 0xff) shl 8) or (cur[o + 1].toInt() and 0xff)
                    }
                    if (depth == 8) return cur[bitPos / 8].toInt() and 0xff
                    val byte = cur[bitPos / 8].toInt() and 0xff
                    val shift = 8 - depth - (bitPos % 8)
                    return (byte ushr shift) and maxSample
                }
                // Sample scaled to 0..255 (1-bit: 0 or 255).
                fun scaled(x: Int, c: Int): Int =
                    if (depth == 16) sample(x, c) ushr 8 else sample(x, c) * 255 / maxSample
                // tRNS transparent sample(s), compared unscaled.
                fun trnsSample(i: Int): Int? = trns?.let {
                    if (it.size >= (i + 1) * 2) ((it[i * 2].toInt() and 0xff) shl 8) or (it[i * 2 + 1].toInt() and 0xff) else null
                }
                for (x in 0 until width) {
                    argb[y * width + x] = when (type) {
                        0 -> {
                            val a = if (sample(x, 0) == trnsSample(0)) 0 else 0xff
                            (a shl 24) or (scaled(x, 0) * 0x010101)
                        }
                        2 -> {
                            val a = if (sample(x, 0) == trnsSample(0) &&
                                sample(x, 1) == trnsSample(1) &&
                                sample(x, 2) == trnsSample(2)) 0 else 0xff
                            (a shl 24) or (scaled(x, 0) shl 16) or (scaled(x, 1) shl 8) or scaled(x, 2)
                        }
                        3 -> {
                            val i = sample(x, 0)
                            if (i >= palette.size) throw PatchException("PNG palette index $i out of range")
                            val a = trns?.let { if (i < it.size) it[i].toInt() and 0xff else 0xff } ?: 0xff
                            (a shl 24) or (palette[i] and 0xffffff)
                        }
                        4 -> (scaled(x, 1) shl 24) or (scaled(x, 0) * 0x010101)
                        else -> (scaled(x, 3) shl 24) or (scaled(x, 0) shl 16) or (scaled(x, 1) shl 8) or scaled(x, 2)
                    }
                }
                prev = cur.copyOf()
            }
            return Png(width, height, argb)
        }

        private fun int32(d: ByteArray, o: Int) =
            ((d[o].toInt() and 0xff) shl 24) or ((d[o + 1].toInt() and 0xff) shl 16) or ((d[o + 2].toInt() and 0xff) shl 8) or (d[o + 3].toInt() and 0xff)

        private fun paeth(a: Int, b: Int, c: Int): Int {
            val p = a + b - c
            val pa = kotlin.math.abs(p - a); val pb = kotlin.math.abs(p - b); val pc = kotlin.math.abs(p - c)
            return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
        }

        private fun unfilter(filter: Int, raw: ByteArray, off: Int, prev: ByteArray, bpp: Int, out: ByteArray) {
            for (i in out.indices) {
                val x = raw[off + i].toInt() and 0xff
                val a = if (i >= bpp) out[i - bpp].toInt() and 0xff else 0
                val b = prev[i].toInt() and 0xff
                val c = if (i >= bpp) prev[i - bpp].toInt() and 0xff else 0
                out[i] = when (filter) {
                    0 -> x
                    1 -> x + a
                    2 -> x + b
                    3 -> x + ((a + b) ushr 1)
                    4 -> x + paeth(a, b, c)
                    else -> throw PatchException("bad PNG filter $filter")
                }.toByte()
            }
        }

        private fun applyFilter(filter: Int, cur: ByteArray, prev: ByteArray, bpp: Int, out: ByteArray) {
            for (i in cur.indices) {
                val x = cur[i].toInt() and 0xff
                val a = if (i >= bpp) cur[i - bpp].toInt() and 0xff else 0
                val b = prev[i].toInt() and 0xff
                val c = if (i >= bpp) prev[i - bpp].toInt() and 0xff else 0
                out[i] = when (filter) {
                    0 -> x
                    1 -> x - a
                    2 -> x - b
                    3 -> x - ((a + b) ushr 1)
                    else -> x - paeth(a, b, c)
                }.toByte()
            }
        }

        private fun inflate(data: ByteArray, expected: Int): ByteArray {
            val inflater = Inflater()
            inflater.setInput(data)
            val out = ByteArray(expected)
            var n = 0
            while (n < expected && !inflater.finished()) {
                val k = inflater.inflate(out, n, expected - n)
                if (k == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                n += k
            }
            inflater.end()
            if (n != expected) throw PatchException("PNG image data is truncated ($n of $expected bytes)")
            return out
        }

        private fun deflate(data: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.BEST_COMPRESSION)
            deflater.setInput(data)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buf = ByteArray(65536)
            while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
            deflater.end()
            return out.toByteArray()
        }

        private fun chunk(out: DataOutputStream, name: String, body: ByteArray) {
            val crc = CRC32()
            val type = name.toByteArray(Charsets.US_ASCII)
            crc.update(type); crc.update(body)
            out.writeInt(body.size); out.write(type); out.write(body); out.writeInt(crc.value.toInt())
        }
    }
}
