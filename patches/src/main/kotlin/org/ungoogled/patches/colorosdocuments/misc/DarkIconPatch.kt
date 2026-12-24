package org.ungoogled.patches.colorosdocuments.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.colorosdocuments.ColorOsDocumentsCnConstants.COMPATIBILITY_COLOROS_DOCUMENTS_CN
import org.ungoogled.patches.shared.bosDocumentsForeground
import org.ungoogled.patches.shared.writeBosAdaptiveIcon
import org.w3c.dom.Element

/**
 * Dark-mode launcher icon. Stock Documents ships a single light WebP for icon and
 * roundIcon; the near-black tile on the stock app in dark mode comes from the ColorOS
 * system icon pack keyed to the stock package, so the clone's tile stays light at night
 * (device-confirmed 2026-12-24, clone otherwise works excellently). This patch points
 * the clone at our own adaptive icon: upright stacked blue pages as the stock glyph (same day and night),
 * full-bleed background that is light by day and near-black in drawable-night, no baked
 * corner shape — the launcher's chosen mask applies. Icon resources only.
 */
@Suppress("unused")
val darkIconPatch = resourcePatch(
    name = "Dark-mode icon",
    description = "Own adaptive launcher icon (original upright blue pages) whose tile background " +
        "follows dark mode instead of staying light at night.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_DOCUMENTS_CN)

    execute {
        decode("res/mipmap*")
        val res = this["res"]
        val glyph = bosDocumentsForeground()
        writeBosAdaptiveIcon(
            res = res,
            iconName = "bos_docs_icon",
            fgName = "bos_docs_icon_fg",
            fgLightPaths = glyph,
            fgNightPaths = glyph,
            bgLight = "#FFFFFF",
            bgNight = "#0D0E11",
        )

        document("AndroidManifest.xml").use { manifest ->
            val application = manifest.getElementsByTagName("application").item(0) as? Element
                ?: throw PatchException("no application element in the manifest")
            application.setAttribute("android:icon", "@mipmap/bos_docs_icon")
            application.setAttribute("android:roundIcon", "@mipmap/bos_docs_icon")
        }
    }
}
