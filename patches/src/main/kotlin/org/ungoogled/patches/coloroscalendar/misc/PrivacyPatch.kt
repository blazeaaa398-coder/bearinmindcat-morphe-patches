package org.ungoogled.patches.coloroscalendar.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.coloros.dropOplusTrackEvents
import org.ungoogled.patches.coloroscalendar.ColorOsCalendarConstants.COMPATIBILITY_COLOROS_CALENDAR
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSCalendar")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Permissions a calendar does not need. Removing INTERNET is the load-bearing change: without it no bundled
 * SDK (NearX/DCC/HeyTap/AMap/ads, 13 native libs) can exfiltrate anything itself. The one channel INTERNET
 * removal does not close on a ColorOS phone is binder IPC to OPPO's statistics service, which uploads on the
 * app's behalf — dropOplusTrackEvents() below cuts that at the SDK's single hand-off point, the same cut the
 * bearinmindcat ColorOS launcher ports use. Kept: READ/WRITE_CALENDAR, POST_NOTIFICATIONS, VIBRATE,
 * RECEIVE_BOOT_COMPLETED, SCHEDULE_EXACT_ALARM/USE_EXACT_ALARM, WAKE_LOCK, FOREGROUND_SERVICE (reminders),
 * GET_ACCOUNTS + sync-settings reads (account list), READ_CONTACTS is removed (attendee picker degrades to
 * manual entry; re-add if Бос uses invite-by-contact).
 */
private val REMOVED_PERMISSIONS = setOf(
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_WIFI_STATE",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_LOCATION_EXTRA_COMMANDS",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.RECORD_AUDIO",
    "android.permission.READ_CONTACTS",
    "android.permission.QUERY_ALL_PACKAGES",
    ".permission.QUERY_ALL_PACKAGES",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.WRITE_SETTINGS",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.MANAGE_ACCOUNTS",
    "android.permission.USE_CREDENTIALS",
    "android.permission.GET_ACCOUNTS_PRIVILEGED",
    "android.permission.MANAGE_USERS",
    "android.permission.INTERACT_ACROSS_USERS",
    "android.permission.STATUS_BAR",
    "android.permission.BROADCAST_CLOSE_SYSTEM_DIALOGS",
    "android.permission.UPDATE_APP_OPS_STATS",
    "android.permission.USE_RESERVED_DISK",
    "android.permission.DISABLE_KEYGUARD",
    "android.permission.TURN_SCREEN_ON",
    "android.permission.LAUNCH_APP",
    "android.permission.SUBSCRIBED_FEEDS_READ",
    "android.permission.SUBSCRIBED_FEEDS_WRITE",
    "android.permission.WRITE_SYNC_SETTINGS",
)

/** Component class-name fragments whose only job is telemetry, push, cloud, ads or CN location. */
private val DISABLED_COMPONENT_MARKERS = listOf(
    "nearx.track", "dcc.provider.Track", "statistics", "heytap.htms", "heytap.msp", "heytap.mspsdk",
    "heytap.log", "heytap.cloudkit", "cloudsyncability", "CloudPushService", "amap.api",
    "com.opos.", "epona", "tingle", "SlpConfig", "token.verify",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET and unneeded permissions; disables telemetry/push/cloud components.",
) {
    execute {
        var removedPermissions = 0
        var disabledComponents = 0
        document("AndroidManifest.xml").use { manifest ->
            for (element in manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23")) {
                val name = element.getAttribute("android:name")
                // Every OPPO/HeyTap safe/cloud/mcs permission is signature-level trust the re-signed clone
                // cannot hold anyway; requesting them only documents intent. Drop them all.
                val vendor = !name.startsWith("com.coloros.calendar.") &&
                    (name.startsWith("com.oplus.") || name.startsWith("com.oppo.") ||
                    name.startsWith("com.heytap.") || name.startsWith("com.coloros.") ||
                    name.startsWith("oplus.") || name.startsWith("oppo.") || name.startsWith("heytap.") ||
                    name.startsWith("com.asus.msa."))
                if (name in REMOVED_PERMISSIONS || vendor) {
                    element.parentNode.removeChild(element)
                    removedPermissions++
                }
            }
            // The clone's own declared permissions were renamed by ChangePackageNamePatch and are kept:
            // they guard its own providers/receivers. (They no longer match the vendor prefixes above
            // once renamed; order matters — apply Change package name first, as bundle defaults do.)

            val application = manifest.elements("application").single()
            application.setAttribute("android:usesCleartextTraffic", "false")

            // Disable, do not delete: code that resolves these components gets a disabled component
            // (refused/absent) instead of a missing-class crash. Providers are the exception — a disabled
            // provider makes ContentResolver throw IllegalArgumentException on query, so tracker providers
            // are deleted outright and their SDK call sites are cut in bytecode below.
            for (tag in listOf("service", "receiver", "activity")) {
                for (element in manifest.elements(tag)) {
                    val name = element.getAttribute("android:name")
                    if (DISABLED_COMPONENT_MARKERS.any { it in name }) {
                        element.setAttribute("android:enabled", "false")
                        element.setAttribute("android:exported", "false")
                        disabledComponents++
                    }
                }
            }
            for (provider in manifest.elements("provider").filter { it.parentNode == application }) {
                val name = provider.getAttribute("android:name")
                if (DISABLED_COMPONENT_MARKERS.any { it in name }) {
                    provider.parentNode.removeChild(provider)
                    disabledComponents++
                }
            }

            // The subscription authenticator/sync adapter duplicates stock's accountType
            // (com.coloros.calendar.subscription) — two authenticators for one account type conflict.
            // Subscriptions/CalDAV/iCloud-CN/Feishu/DingTalk logins are removed features (no INTERNET),
            // so the authenticator and sync services go off.
            for (service in manifest.elements("service")) {
                val actions = service.getElementsByTagName("action")
                val isAuthOrSync = (0 until actions.length).any {
                    (actions.item(it) as Element).getAttribute("android:name") in
                        setOf("android.accounts.AccountAuthenticator", "android.content.SyncAdapter")
                }
                if (isAuthOrSync) {
                    service.setAttribute("android:enabled", "false")
                    disabledComponents++
                }
            }
        }
        log.info("Privacy: $removedPermissions permissions removed, $disabledComponents components disabled/removed")
        if (removedPermissions < 30) throw PatchException("only $removedPermissions permissions removed")
        if (disabledComponents < 10) throw PatchException("only $disabledComponents tracker components found")
    }
}

/**
 * No trackers, no hieroglyphs' network half: INTERNET and cleartext gone, location/mic/contacts/all-packages
 * gone, NearX/DCC/HeyTap push/cloud/ads/AMap components disabled or deleted, and OplusTrack's event hand-off
 * returns at once so OPPO's statistics service receives nothing over binder either.
 * What dies with it, by design: weather, holiday/subscription downloads, HeyTap cloud sync and push,
 * AMap location in event editor, Breeno/assistant cards, course timetable sync. Core calendar, Google
 * accounts via the system CalendarProvider, reminders and widgets' local data do not need any of it.
 * Risk kept visible: SDK init code paths that assume their provider exists may throw on first launch;
 * that is the first thing device testing must check (see README rollback).
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET, no telemetry/push/cloud/ads components, no location/mic/contacts permissions.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALENDAR)
    dependsOn(manifestPrivacyPatch)

    execute {
        dropOplusTrackEvents()
    }
}
