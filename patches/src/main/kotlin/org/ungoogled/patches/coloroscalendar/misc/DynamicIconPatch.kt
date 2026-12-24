package org.ungoogled.patches.coloroscalendar.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.coloroscalendar.ColorOsCalendarConstants.COMPATIBILITY_COLOROS_CALENDAR
import org.ungoogled.patches.shared.bosCalendarForeground
import org.ungoogled.patches.shared.writeBosAdaptiveIcon
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSCalendar")

// Alias/resource keys stay Latin (internal component names); the glyph text drawn on
// the tile is the Russian weekday abbreviation, as on the stock icon (1.0.40 fix).
private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val WEEKDAY_LABELS = mapOf(
    "Mon" to "ПН", "Tue" to "ВТ", "Wed" to "СР", "Thu" to "ЧТ",
    "Fri" to "ПТ", "Sat" to "СБ", "Sun" to "ВС",
)

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

private fun Element.childElements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Dynamic-date + dark-mode launcher icon.
 *
 * Target look is the original international ColorOS launcher icon from the user's
 * home-screen screenshot: small blue Russian weekday (ЧТ) over a large date (24),
 * black date on a light tile by day, white date on a black tile at night. The CN
 * APK only carries a static light vector (fixed Chinese weekday, fixed date 28);
 * the moving date and dark tile on the stock app come from the ColorOS system icon
 * pack keyed to com.coloros.calendar, so the clone cannot reuse them. By explicit
 * user request this patch generates the 217 weekday/date variants (blue Russian
 * weekday ПН..ВС over a large date in the original tile proportions/typography;
 * light tile by day, black tile with white date in drawable-night, full-bleed
 * background so the launcher's chosen mask shapes it), declares one activity-alias
 * per combination
 * targeting AllInOneActivity, and merges the bos-calendar-icon extension, which enables
 * exactly today's alias from Application.attachBaseContext and from a
 * BOOT_COMPLETED/DATE_CHANGED/TIME_CHANGED/TIMEZONE_CHANGED receiver.
 *
 * Only the launcher presentation changes: AllInOneActivity loses its MAIN/LAUNCHER
 * filter so a single alias is the launcher entry; every other intent filter, the trio
 * patches and diagnostics are untouched. RECEIVE_BOOT_COMPLETED is already declared and
 * kept by the privacy patch (asserted/added here for safety). First launch after install
 * (or first midnight/boot) moves the placeholder Mon-1 alias to today; switching aliases
 * at midnight may make the home-screen shortcut flicker or be recreated by the launcher.
 */
private val dynamicIconResources = resourcePatch(
    description = "Adaptive dynamic-date icons (217 weekday/date aliases, dark tile at night) " +
        "and the date-switch receiver for the Calendar clone.",
) {
    execute {
        decode("res/mipmap*")
        val res = this["res"]

        var icons = 0
        for (weekday in WEEKDAYS) {
            for (day in 1..31) {
                val suffix = "${weekday.lowercase()}_$day"
                writeBosAdaptiveIcon(
                    res = res,
                    iconName = "bos_cal_$suffix",
                    fgName = "bos_cal_fg_$suffix",
                    fgLightPaths = bosCalendarForeground(WEEKDAY_LABELS.getValue(weekday), day, "#17171A"),
                    fgNightPaths = bosCalendarForeground(WEEKDAY_LABELS.getValue(weekday), day, "#FFFFFF"),
                    bgLight = "#FFFFFF",
                    bgNight = "#000000",
                )
                icons++
            }
        }
        if (icons != 217) throw PatchException("expected 217 calendar icons, wrote $icons")

        document("AndroidManifest.xml").use { manifest ->
            val root = manifest.documentElement
            val application = manifest.elements("application").singleOrNull()
                ?: throw PatchException("no application element in the manifest")
            val label = application.getAttribute("android:label").ifEmpty { "Calendar" }
            application.setAttribute("android:icon", "@mipmap/bos_cal_mon_1")
            application.setAttribute("android:roundIcon", "@mipmap/bos_cal_mon_1")

            // The launcher entry moves to the aliases; AllInOneActivity keeps every
            // other filter (view/insert/shortcut intents) exactly as stock.
            val mainActivity = manifest.elements("activity").singleOrNull {
                it.getAttribute("android:name") == "com.android.calendar.AllInOneActivity"
            } ?: throw PatchException("AllInOneActivity not found in the manifest")
            var removedLauncherFilters = 0
            for (filter in mainActivity.childElements("intent-filter")) {
                val actions = filter.childElements("action").map { it.getAttribute("android:name") }
                val categories = filter.childElements("category").map { it.getAttribute("android:name") }
                if ("android.intent.action.MAIN" in actions &&
                    "android.intent.category.LAUNCHER" in categories
                ) {
                    filter.parentNode.removeChild(filter)
                    removedLauncherFilters++
                }
            }
            if (removedLauncherFilters != 1) {
                throw PatchException(
                    "expected 1 MAIN/LAUNCHER filter on AllInOneActivity, removed $removedLauncherFilters",
                )
            }

            var aliases = 0
            for (weekday in WEEKDAYS) {
                for (day in 1..31) {
                    val alias = manifest.createElement("activity-alias")
                    alias.setAttribute("android:name", ".BosIcon$weekday$day")
                    alias.setAttribute("android:targetActivity", "com.android.calendar.AllInOneActivity")
                    alias.setAttribute("android:exported", "true")
                    alias.setAttribute("android:enabled", if (weekday == "Mon" && day == 1) "true" else "false")
                    alias.setAttribute("android:icon", "@mipmap/bos_cal_${weekday.lowercase()}_$day")
                    alias.setAttribute("android:roundIcon", "@mipmap/bos_cal_${weekday.lowercase()}_$day")
                    alias.setAttribute("android:label", label)
                    val filter = manifest.createElement("intent-filter")
                    val action = manifest.createElement("action")
                    action.setAttribute("android:name", "android.intent.action.MAIN")
                    filter.appendChild(action)
                    val category = manifest.createElement("category")
                    category.setAttribute("android:name", "android.intent.category.LAUNCHER")
                    filter.appendChild(category)
                    alias.appendChild(filter)
                    application.appendChild(alias)
                    aliases++
                }
            }
            if (aliases != 217) throw PatchException("expected 217 icon aliases, wrote $aliases")

            val receiver = manifest.createElement("receiver")
            receiver.setAttribute(
                "android:name",
                "org.ungoogled.boscalicon.BosCalendarIconReceiver",
            )
            receiver.setAttribute("android:exported", "true")
            receiver.setAttribute("android:enabled", "true")
            val receiverFilter = manifest.createElement("intent-filter")
            for (actionName in listOf(
                "android.intent.action.BOOT_COMPLETED",
                "android.intent.action.DATE_CHANGED",
                "android.intent.action.TIME_SET",
                "android.intent.action.TIMEZONE_CHANGED",
            )) {
                val action = manifest.createElement("action")
                action.setAttribute("android:name", actionName)
                receiverFilter.appendChild(action)
            }
            receiver.appendChild(receiverFilter)
            application.appendChild(receiver)

            val hasBootPermission = manifest.elements("uses-permission").any {
                it.getAttribute("android:name") == "android.permission.RECEIVE_BOOT_COMPLETED"
            }
            if (!hasBootPermission) {
                val permission = manifest.createElement("uses-permission")
                permission.setAttribute("android:name", "android.permission.RECEIVE_BOOT_COMPLETED")
                root.appendChild(permission)
                log.info("Dynamic icon: RECEIVE_BOOT_COMPLETED was absent, declared it")
            }
            log.info("Dynamic icon: $icons adaptive icons, $aliases aliases, receiver declared")
        }
    }
}

@Suppress("unused")
val dynamicIconPatch = bytecodePatch(
    name = "Original icon (day/night)",
    description = "Original international ColorOS Calendar icon style: blue Russian weekday " +
        "(ПН ВТ СР ЧТ ПТ СБ ВС) over today's real date, black date on a light tile by day, " +
        "white date on a black tile at night (217 generated weekday/date variants switched " +
        "at midnight/boot/first launch, matching the stock international launcher look). " +
        "The home-screen shortcut may flicker or be recreated when the date alias switches " +
        "at midnight.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALENDAR)
    extendWith("extensions/bos-calendar-icon.mpe")
    dependsOn(dynamicIconResources)

    execute {
        val applicationClass = "Lcom/coloros/calendar/app/app/OPlusCalendarApplication;"
        val matches = mutableClassDefByOrNull(applicationClass)?.methods?.filter {
            it.name == "attachBaseContext" && it.returnType == "V" &&
                it.parameterTypes.joinToString("") == "Landroid/content/Context;"
        } ?: throw PatchException("$applicationClass not found for dynamic icon hook")
        if (matches.size != 1) {
            throw PatchException(
                "dynamic icon hook $applicationClass.attachBaseContext: expected 1 method, found ${matches.size}",
            )
        }
        val method = matches.single()
        if (method.implementation == null) {
            throw PatchException("dynamic icon hook $applicationClass.attachBaseContext has no implementation")
        }
        method.addInstructions(
            0,
            "invoke-static {p1}, Lorg/ungoogled/boscalicon/BosCalendarIcon;->update(Landroid/content/Context;)V",
        )
        log.info("Dynamic icon: hooked Application.attachBaseContext entry")
    }
}
