package org.ungoogled.patches.maps.resources

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.maps.microg.MicrogSelection
import org.ungoogled.patches.shared.Constants.COMPATIBILITY_MAPS
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

private const val ICON = "@mipmap/maps_2025"
private const val ROUND_ICON = "@mipmap/maps_2025_round"
private const val LEGACY = "ungoogled_legacy_icon"
private const val PIN = "@drawable/product_logo_maps_color_192"
/** MapsActivity's Android 12+ splash theme, which shows a pin of its own (the 2025 one). */
private const val SPLASH_THEME = "GmmTheme.BaseSplashScreen2025"
private const val SPLASH_ICON = "android:windowSplashScreenAnimatedIcon"

/**
 * microG's C -- its own launcher logo, four arcs open to the right -- for microG Maps'
 * icon, so it tells itself apart from Ungoogled Maps. Drawn in the pin image's own space
 * (576 px at xxhdpi) on the pin's circle, centre (288, 208), radius 70, at 86% of it so a
 * white ring stays between the C and the blue; the ring keeps microG's proportions, 30
 * wide at radius 70.
 */
private fun microgC(): String {
    val cx = 288.0
    val cy = 208.0
    val outer = 70.0 * 0.86
    val width = outer * 30 / 70
    val r = outer - width / 2
    fun at(degrees: Int): String {
        val a = Math.toRadians(degrees.toDouble())
        return String.format(Locale.ROOT, "%.2f,%.2f", cx + r * cos(a), cy + r * sin(a))
    }
    val radius = String.format(Locale.ROOT, "%.2f,%.2f", r, r)
    val arcs = listOf(Triple(45, 120, "#E91E63"), Triple(120, 195, "#FF9800"), Triple(195, 240, "#CDDC39"), Triple(240, 315, "#009688"))
    return buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        append("<vector xmlns:android=\"http://schemas.android.com/apk/res/android\"\n")
        append("    android:width=\"192dp\" android:height=\"192dp\"\n")
        append("    android:viewportWidth=\"576\" android:viewportHeight=\"576\">\n")
        for ((from, to, colour) in arcs) {
            append("    <path android:strokeColor=\"$colour\" android:strokeLineCap=\"butt\"\n")
            append("        android:strokeWidth=\"${String.format(Locale.ROOT, "%.2f", width)}\"\n")
            append("        android:pathData=\"M${at(from)} A$radius 0 0,1 ${at(to)}\" />\n")
        }
        append("</vector>\n")
    }
}

/**
 * The launcher icon Maps used before the 2025 gradient one: the flat
 * multicolour pin on white.
 *
 * Built entirely from what this Maps version already ships, so no Google
 * artwork travels with the patch and no second APK is needed: the flat pin
 * itself is still in the app as drawable/product_logo_maps_color_192 (the
 * in-app logo), and the old icon's white background layer is the one the
 * current icon still uses. Only the placement had to be recovered: measured
 * off Maps 25.38's own adaptive foreground, the pin is centred and 48.15% of
 * the 108dp canvas tall. The in-app logo's pin fills 91.67% of its image, so
 * inset by 23.74% on every side it lands exactly there.
 *
 * Because the pin is a reference rather than a copy, Blue pin's recolouring
 * carries over to the launcher icon automatically. Themed-icon launchers get
 * Maps' current monochrome pin, the same silhouette.
 */
@Suppress("unused")
val legacyIconPatch = resourcePatch(
    name = "Legacy icon",
    description = "Disabled in BOS: the latest original Google Maps icon stays, day and night.",
    default = false,
) {
    compatibleWith(COMPATIBILITY_MAPS)

    execute {
        // BOS: intentionally a no-op, same reason as Blue pin: a
        // remembered selection from earlier versions must not bring
        // back the old icon. Latest original Google icon stays.
    }
}
