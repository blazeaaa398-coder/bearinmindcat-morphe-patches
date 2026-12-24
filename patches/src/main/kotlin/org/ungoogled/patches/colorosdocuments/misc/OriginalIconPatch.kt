package org.ungoogled.patches.colorosdocuments.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.colorosdocuments.ColorOsDocumentsCnConstants.COMPATIBILITY_COLOROS_DOCUMENTS_CN
import org.ungoogled.patches.shared.originalIconNightPng
import org.w3c.dom.Element
import java.io.File

/**
 * Original launcher icon, day/night — no redraw.
 *
 * Stock Documents ships one light WebP (@drawable/ic_doc_viewer, stacked blue
 * pages on a near-white tile) for icon and roundIcon; the black tile on
 * the stock app in dark mode comes from the ColorOS system icon pack keyed to
 * the stock package, so the clone stayed light at night. The 1.0.39/1.0.40
 * redrawn pages icons were rejected by the user ("use original ones for both
 * night/day mode"). This patch keeps the original WebP exactly as the day
 * icon and adds a drawable-night PNG variant generated at patch time from
 * that original WebP in the user's APK: only the connected near-white tile
 * background is recolored black, the pages stay pixel-identical.
 * Icon resources only; no behaviour change.
 */
@Suppress("unused")
val originalIconPatch = resourcePatch(
    name = "Original icon (day/night)",
    description = "Original stock Documents icon exactly as-is by day; at night the " +
        "same original stacked pages on a black tile (generated from the " +
        "original icon in your APK at patch time, no redrawn glyph).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_DOCUMENTS_CN)

    execute {
        decode("res/drawable/ic_doc_viewer.webp")
        val res = this["res"]
        val source = File(res, "drawable/ic_doc_viewer.webp")
        if (!source.isFile) {
            throw PatchException("Documents original icon WebP not found in decoded resources")
        }
        val nightPng = originalIconNightPng(
            originalBytes = source.readBytes(),
            darkRgb = 0x000000,
            label = "Documents ic_doc_viewer",
        )
        val target = File(res, "drawable-night/ic_doc_viewer.png")
        target.parentFile.mkdirs()
        target.writeBytes(nightPng)

        document("AndroidManifest.xml").use { manifest ->
            val application = manifest.getElementsByTagName("application").item(0) as? Element
                ?: throw PatchException("no application element in the manifest")
            application.setAttribute("android:icon", "@drawable/ic_doc_viewer")
            application.setAttribute("android:roundIcon", "@drawable/ic_doc_viewer")
        }
    }
}
