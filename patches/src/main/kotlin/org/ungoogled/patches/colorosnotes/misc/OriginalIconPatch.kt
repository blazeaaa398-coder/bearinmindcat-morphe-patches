package org.ungoogled.patches.colorosnotes.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.colorosnotes.ColorOsNotesCnConstants.COMPATIBILITY_COLOROS_NOTES_CN
import org.ungoogled.patches.shared.originalNotesIconNightPng
import org.w3c.dom.Element
import java.io.File

/**
 * Original launcher icon, day/night — no redraw.
 *
 * Stock Notes ships one xxhdpi PNG (@drawable/ic_launcher_nearme_note, white
 * pencil on a saturated yellow paper tile, no roundIcon, no night variant);
 * any dark tile on the stock app comes from the ColorOS system icon pack
 * keyed to the stock package, so the clone keeps the bright yellow tile at
 * night. The user requires the original icon for both modes with only the
 * background dark at night. The near-white flood fill used for File Manager /
 * Documents would recolor the pencil itself here (it touches the tile edge),
 * so the night variant instead blackens only the connected yellow paper,
 * matching the original international dark tile (pencil and faint lines on
 * black) while preserving its gradient ratios, ruled lines and pencil shadow; the
 * pencil and tip stay pixel-identical. Generated at patch time from the
 * original PNG in the user's APK; no OPPO artwork is shipped in the bundle.
 * Icon resources only; no behaviour change.
 */
@Suppress("unused")
val originalIconPatch = resourcePatch(
    name = "Original icon (day/night)",
    description = "Original stock Notes icon exactly as-is by day; at night the same " +
        "original pencil and faint lines on a black tile (generated from the original icon in " +
        "your APK at patch time, no redrawn glyph).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_NOTES_CN)

    execute {
        decode("res/drawable-xxhdpi/ic_launcher_nearme_note.png")
        val res = this["res"]
        val source = File(res, "drawable-xxhdpi/ic_launcher_nearme_note.png")
        if (!source.isFile) {
            throw PatchException("Notes original icon PNG not found in decoded resources")
        }
        val nightPng = originalNotesIconNightPng(
            originalBytes = source.readBytes(),
            label = "Notes ic_launcher_nearme_note",
        )
        val target = File(res, "drawable-night-xxhdpi/ic_launcher_nearme_note.png")
        target.parentFile.mkdirs()
        target.writeBytes(nightPng)

        document("AndroidManifest.xml").use { manifest ->
            val application = manifest.getElementsByTagName("application").item(0) as? Element
                ?: throw PatchException("no application element in the manifest")
            application.setAttribute("android:icon", "@drawable/ic_launcher_nearme_note")
            application.removeAttribute("android:roundIcon")
        }
    }
}
