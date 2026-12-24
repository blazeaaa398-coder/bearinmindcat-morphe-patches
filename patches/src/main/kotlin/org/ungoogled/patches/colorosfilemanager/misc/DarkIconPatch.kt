package org.ungoogled.patches.colorosfilemanager.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.colorosfilemanager.ColorOsFileManagerCnConstants.COMPATIBILITY_COLOROS_FILE_MANAGER_CN
import org.ungoogled.patches.shared.bosFolderForeground
import org.ungoogled.patches.shared.writeBosAdaptiveIcon
import org.w3c.dom.Element

/**
 * Dark-mode launcher icon. Stock File Manager ships a single light xxxhdpi PNG; the dark
 * tile on the stock app comes from the ColorOS system icon pack keyed to the stock
 * package, so the clone stays on a white tile at night (device-confirmed 2026-12-24,
 * clone otherwise works). This patch points the clone at our own adaptive icon: blue
 * folder with a pale sheet (same glyph day and night), full-bleed background that is
 * light by day and dark charcoal in drawable-night, no baked corner shape — the
 * launcher's chosen mask applies. Icon resources only; no behaviour change.
 */
@Suppress("unused")
val darkIconPatch = resourcePatch(
    name = "Dark-mode icon",
    description = "Own adaptive launcher icon (blue folder) whose tile background follows " +
        "dark mode instead of staying white at night.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_FILE_MANAGER_CN)

    execute {
        decode("res/mipmap*")
        val res = this["res"]
        val glyph = bosFolderForeground()
        writeBosAdaptiveIcon(
            res = res,
            iconName = "bos_files_icon",
            fgName = "bos_files_icon_fg",
            fgLightPaths = glyph,
            fgNightPaths = glyph,
            bgLight = "#FFFFFF",
            bgNight = "#17181C",
        )

        document("AndroidManifest.xml").use { manifest ->
            val application = manifest.getElementsByTagName("application").item(0) as? Element
                ?: throw PatchException("no application element in the manifest")
            application.setAttribute("android:icon", "@mipmap/bos_files_icon")
            application.setAttribute("android:roundIcon", "@mipmap/bos_files_icon")
        }
    }
}
