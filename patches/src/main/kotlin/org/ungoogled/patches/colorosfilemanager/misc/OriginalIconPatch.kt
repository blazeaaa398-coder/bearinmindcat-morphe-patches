package org.ungoogled.patches.colorosfilemanager.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.colorosfilemanager.ColorOsFileManagerCnConstants.COMPATIBILITY_COLOROS_FILE_MANAGER_CN
import org.ungoogled.patches.shared.originalIconNightPng
import org.w3c.dom.Element
import java.io.File

/**
 * Original launcher icon, day/night — no redraw.
 *
 * Stock File Manager ships one light xxxhdpi PNG
 * (@drawable/ic_launcher_filemanager, blue folder with pale sheet on a
 * near-white tile); the dark tile on the stock app comes from the ColorOS
 * system icon pack keyed to the stock package, so the clone stayed white at
 * night. The 1.0.39/1.0.40 redrawn folder icons were rejected by the user
 * ("use original ones for both night/day mode"). This patch keeps the
 * original PNG exactly as the day icon and adds a drawable-night-xxxhdpi
 * variant generated at patch time from that original PNG in the user's APK:
 * only the connected near-white tile background is recolored black,
 * the folder and enclosed pale sheet stay pixel-identical. Icon resources
 * only; no behaviour change.
 */
@Suppress("unused")
val originalIconPatch = resourcePatch(
    name = "Original icon (day/night)",
    description = "Original stock File Manager icon exactly as-is by day; at night the " +
        "same original folder on a black tile (generated from the original " +
        "icon in your APK at patch time, no redrawn glyph).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_FILE_MANAGER_CN)

    execute {
        decode("res/drawable-xxxhdpi/ic_launcher_filemanager.png")
        val res = this["res"]
        val source = File(res, "drawable-xxxhdpi/ic_launcher_filemanager.png")
        if (!source.isFile) {
            throw PatchException("File Manager original icon PNG not found in decoded resources")
        }
        val nightPng = originalIconNightPng(
            originalBytes = source.readBytes(),
            darkRgb = 0x000000,
            label = "File Manager ic_launcher_filemanager",
        )
        val target = File(res, "drawable-night-xxxhdpi/ic_launcher_filemanager.png")
        target.parentFile.mkdirs()
        target.writeBytes(nightPng)

        document("AndroidManifest.xml").use { manifest ->
            val application = manifest.getElementsByTagName("application").item(0) as? Element
                ?: throw PatchException("no application element in the manifest")
            application.setAttribute("android:icon", "@drawable/ic_launcher_filemanager")
            application.removeAttribute("android:roundIcon")
        }
    }
}
