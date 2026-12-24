package org.ungoogled.patches.colorosclock.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.ungoogled.patches.colorosclock.ColorOsClockCnConstants.COMPATIBILITY_COLOROS_CLOCK_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSClockCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

private fun parse(file: File): Document =
    DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

private fun save(document: Document, file: File) {
    TransformerFactory.newInstance().newTransformer()
        .transform(DOMSource(document), StreamResult(file))
}

/**
 * Permissions a clock does not need, measured against CN 17.9.2 (64 uses-permission entries —
 * FOREGROUND_SERVICE_MEDIA_PLAYBACK is declared twice; every entry below is present in that build,
 * and the vendor-prefix rule below removes the other 31).
 * Removing INTERNET is the load-bearing change: without it no bundled SDK (NearX/HeyTap MSP, DRS
 * statistics, epona/tingle, questionnaire/feedback) can exfiltrate anything itself, and Morning
 * broadcast / online ringtones / weather fetching have no network to stream from.
 * Signature-level android/vendor permissions (INJECT_EVENTS, INTERNAL_SYSTEM_WINDOW,
 * WRITE_SECURE_SETTINGS, STATUS_BAR_SERVICE, START_ACTIVITIES_FROM_BACKGROUND,
 * INTERACT_ACROSS_USERS, STOP_APP_SWITCHES…) are removed too: the re-signed clone can never hold
 * them, declaring them only documents intent. STOP_APP_SWITCHES is in the CN build and was missing
 * from the prepared list — without it the clone would have kept a signature permission.
 * Kept, because alarms must still ring like stock (16 entries): SCHEDULE_EXACT_ALARM +
 * USE_EXACT_ALARM (exact alarms), RECEIVE_BOOT_COMPLETED (boot/locked-boot reschedule —
 * BOOT_COMPLETED and LOCKED_BOOT_COMPLETED on AlarmInitReceiver, measured), POST_NOTIFICATIONS +
 * POST_PROMOTED_NOTIFICATIONS (alert/timer notifications and live-alert promotion), VIBRATE,
 * WAKE_LOCK, TURN_SCREEN_ON, FOREGROUND_SERVICE + FOREGROUND_SERVICE_MEDIA_PLAYBACK x2
 * (AlarmService/TimerService are foregroundServiceType mediaPlayback), READ_MEDIA_AUDIO (custom
 * local ringtone picker; dangerous, granted only if a ringtone is picked), and the clone's own 4
 * declared-permission uses. Removed with a visible cost: SYSTEM_ALERT_WINDOW — the floating
 * mini-timer overlay dies; full-screen alert, notifications and widgets do not need it.
 * READ_EXTERNAL_STORAGE (legacy) goes; the media-audio permission above is the modern path.
 */
// ACCESS_NETWORK_STATE is deliberately KEPT (1.0.33 crash fix): bundled SDK init
// (incl. DRS NetworkUtil) calls ConnectivityManager.getActiveNetworkInfo()/
// getNetworkCapabilities() unguarded, which throws SecurityException when the
// permission is undeclared — clones died on the splash screen. Weather kept it
// via its API patch and was the only clone that opened. The permission reveals
// connectivity type/state only (no SSID/location/transport detail) and, with
// INTERNET removed, grants no traffic. ACCESS_WIFI_STATE stays removed:
// Weather calls WifiManager.getConnectionInfo()/getScanResults() and opens
// without it, so those paths are guarded; SSID/IP detail is not worth restoring.
private val REMOVED_PERMISSIONS = setOf(
    "android.permission.INTERNET",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.WRITE_SETTINGS",
    "android.permission.WRITE_SECURE_SETTINGS",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.EXPAND_STATUS_BAR",
    "android.permission.STATUS_BAR",
    "android.permission.STATUS_BAR_SERVICE",
    "android.permission.ACCESS_KEYGUARD_SECURE_STORAGE",
    "android.permission.INJECT_EVENTS",
    "android.permission.INTERACT_ACROSS_USERS",
    "android.permission.INTERACT_ACROSS_USERS_FULL",
    "android.permission.INTERNAL_SYSTEM_WINDOW",
    "android.permission.MANAGE_USERS",
    "android.permission.START_ACTIVITIES_FROM_BACKGROUND",
    "android.permission.STOP_APP_SWITCHES",
)

/**
 * Declarations stock does not need because it is a signature system app, but the clone does
 * (both measured absent from CN 17.9.2; the patch fails if either is already there):
 * USE_FULL_SCREEN_INTENT — stock declares no such permission and rings via vendor live-alert; a
 * normal app on Android 14+ needs this declaration (alarm-clock category is the sanctioned
 * exemption, still revocable in Settings > Apps > Special access) or the alert degrades to a
 * heads-up notification. This is the exact-alarm/full-screen-intent half of the kept-alarm
 * decision: SCHEDULE_EXACT_ALARM + USE_EXACT_ALARM stay declared above, this adds the missing
 * full-screen half.
 * ACCESS_NOTIFICATION_POLICY — lets Do Not Disturb access be granted to the clone in Settings so
 * its alarm channel can bypass DND like stock; without the declaration the toggle does not exist.
 * Neither is granted by declaring it; both are user/system decisions after install.
 */
private val ADDED_PERMISSIONS = listOf(
    "android.permission.USE_FULL_SCREEN_INTENT",
    "android.permission.ACCESS_NOTIFICATION_POLICY",
)

/** Vendor uses-permission prefixes: signature trust the clone cannot hold. The clone's own declared
 *  permissions (including the com.oplus.alarmclock.permission.* twins, which a prefix rule alone
 *  would eat) survive via the declared-name set read from the manifest, so patch order (rename
 *  first or not) does not matter. Measured vendor hits: 31. */
private val VENDOR_PERMISSION_PREFIXES = listOf(
    "com.oplus.", "com.oppo.", "com.heytap.", "com.coloros.", "oplus.", "oppo.", "heytap.",
    "com.android.launcher.", "com.asus.msa.",
)

/**
 * Components disabled outright (enabled=false, exported=false; 18 measured): questionnaire,
 * feedback, DMP data-donate receiver, IoT receiver, vendor AIDL platform service, ring-for-other
 * entry points x4 (activity, handle activity, its alias, receiver), refusedesktop dial/weather
 * style settings x2, assistant card mini-activities x3, widget-retrieve, backup/restore plugin
 * service, weather-fetch service, floating-timer overlay service. Core alarm/timer/stopwatch/
 * world-clock activities, AlarmService, TimerService, StopWatch services, boot/alarm receivers
 * and all widget receivers stay enabled — widgets keep showing local time/date; only their
 * weather data source is cut. TimerImmersiveService stays exported behind its LIVE_ALERT_SERVICE
 * guard: SystemUI binds it for the live-alert timer, and unexporting it would kill that for no
 * privacy gain (guard is vendor-signature).
 * No component is named nearx/heytap.htms/com.opos in this build (measured), so those prepared
 * markers are gone; NearX code (526 defined classes under com/heytap/) has no manifest component
 * and dies with INTERNET plus the removed htms/mcs <queries> packages.
 */
private val DISABLED_COMPONENT_MARKERS = listOf(
    "questionnaire", "customer.feedback", ".dmp.", "ClockIotReceiver", "PlatformUtilsClockServices",
    "AlarmRingForOther", "refusedesktop", ".mini.", "AppRetrieveActivity", "ClockBRPluginService",
    "ClockWidgetWeatherService", "TimerFloatingViewService",
)

/**
 * Providers unexported, not deleted (21 of 25 measured): code inside the clone that queries them
 * still works (no IllegalArgumentException, no SDK-init crash from a missing provider), but no
 * other app — assistant, launcher cards, HeyTap/epona/tingle IPC, AI support, data-backup — can
 * reach them. The settings-search provider stays exported behind READ_SEARCH_INDEXABLES so clone
 * settings remain searchable in Settings. FileProvider, SPContentProvider and androidx-startup
 * are already exported=false in stock and are not touched; DictFileProvider, FileShareProvider
 * and TingleProvider are already exported=false too (setting it again is a no-op kept for the
 * exact count).
 */
private val UNEXPORTED_PROVIDER_MARKERS = listOf(
    "epona", "tingle", "DictFileProvider", "FileShareProvider", "AiSupport", "DataBackContentProvider",
    "Seedling", "refusedesktop", "ProcessCommunicateProvider", "ClockExportCardProvider",
    "AlarmSnoozeCardProvider", "provider.ClockProvider", "DialClockCitiesContentProvider",
    "WidgetInitProvider",
)

/** <queries> packages that only serve network/vendor features (24 measured, exact names): speech
 *  assistant x2, float assistant, boot registration, weather x3, ROM update x2, pictorial,
 *  AI assistant, smart engine, pangu, smart home, ohome, security permission, pantanal UMS,
 *  HeyTap health, DMP, assistant screen, metis, DRS framework, HeyTap htms/mcs. Kept: the two
 *  launcher/view intents, Qualcomm power-off alarm, calendar x2 (widget date click), documents
 *  UI x2 (ringtone/file picking). */
private val REMOVED_QUERY_PACKAGES = setOf(
    "com.coloros.speechassist",
    "com.heytap.speechassist",
    "com.coloros.floatassistant",
    "com.coloros.bootreg",
    "com.coloros.weather.service",
    "com.nearme.romupdate",
    "com.oplus.romupdate",
    "com.heytap.pictorial",
    "com.coloros.weather2",
    "net.oneplus.weather",
    "com.oplus.ai.assistant",
    "com.oplus.smartengine",
    "com.pangu.itools",
    "com.heytap.smarthome",
    "com.oppo.ohome",
    "com.oplus.securitypermission",
    "com.oplus.pantanal.ums",
    "com.heytap.health",
    "com.oplus.dmp",
    "com.coloros.assistantscreen",
    "com.oplus.metis",
    "com.oplus.framework.network.drs",
    "com.heytap.htms",
    "com.heytap.mcs",
)

/** Telemetry authorities in the single <queries> provider element (3 measured). Visibility alone
 *  moves no data, but with the DRS hand-off cut in bytecode below the clone has no reason to
 *  resolve these providers at all. */
private val REMOVED_QUERY_AUTHORITIES = setOf(
    "com.oplus.framework.network.drs.sdk.track",
    "com.oplus.statistics.provider",
    "com.oplus.statistics.support.provider",
)

/** Layout view ids that exist only for weather data or the questionnaire card; every id exists in
 *  the CN 17.9.2 resource table (measured). Hidden, not deleted: code that looks them up still
 *  finds them. date_weather_container is deliberately NOT hidden — it can hold the date half of a
 *  date+weather widget; an empty weather area inside it is harmless, a missing date is not. */
private val HIDDEN_VIEW_IDS = setOf(
    "main_questionnaire_card_vstub", "layout_weather", "weather_info", "calendar_weather_show",
    "iv_weather_type", "resident_iv_weather_type", "local_weather_des_txt", "local_weather_description",
    "local_weather_info_txt", "local_weather_info_refresh_container", "local_weather_info_refresh_img",
    "resident_weather_description", "resident_weather_info_txt",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET and unneeded permissions; disables telemetry/weather/vendor components.",
) {
    execute {
        var removedPermissions = 0
        var addedPermissions = 0
        var removedQueryPackages = 0
        var removedQueryAuthorities = 0
        var removedStatisticsLibraries = 0
        var disabledComponents = 0
        var unexportedProviders = 0
        document("AndroidManifest.xml").use { manifest ->
            val ownPackage = manifest.documentElement.getAttribute("package")
            // Own declared permissions (renamed or not, com.coloros.* and com.oplus.* twins alike)
            // guard the clone's own components: keep. Reading the declared set makes this
            // independent of whether Change package name already ran.
            val declared = manifest.elements("permission")
                .map { it.getAttribute("android:name") }.toSet()
            val existing = mutableSetOf<String>()
            for (element in manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23")) {
                val name = element.getAttribute("android:name")
                existing += name
                val own = name in declared || name.startsWith("$ownPackage.")
                val vendor = !own && VENDOR_PERMISSION_PREFIXES.any { name.startsWith(it) }
                if (name in REMOVED_PERMISSIONS || vendor) {
                    element.parentNode.removeChild(element)
                    removedPermissions++
                    existing -= name
                }
            }
            for (name in ADDED_PERMISSIONS) {
                if (name in existing) {
                    throw PatchException("$name already declared; not the measured CN 17.9.2 manifest")
                }
                val element = manifest.createElement("uses-permission")
                element.setAttribute("android:name", name)
                manifest.documentElement.appendChild(element)
                addedPermissions++
            }

            val application = manifest.elements("application").single()
            application.setAttribute("android:usesCleartextTraffic", "false")
            // Measured: CN 17.9.2 declares no android:networkSecurityConfig. If one appears, this
            // is not the pinned build and its cleartext rules need a fresh look, not a silent pass.
            if (application.hasAttribute("android:networkSecurityConfig")) {
                throw PatchException("unexpected android:networkSecurityConfig in CN 17.9.2 manifest")
            }

            // Statistics framework libraries: com.coloros.statistics + com.oplus.statistics, both
            // optional (required=false) in stock, gone in the clone so DRS has no framework half
            // to bind to. The two androidx.window libraries stay.
            for (library in manifest.elements("uses-library")) {
                if ("statistics" in library.getAttribute("android:name")) {
                    library.parentNode.removeChild(library)
                    removedStatisticsLibraries++
                }
            }

            for (queries in manifest.elements("queries")) {
                val children = queries.childNodes.let { list ->
                    (0 until list.length).map { list.item(it) }.filterIsInstance<Element>()
                }
                for (child in children) {
                    when (child.tagName) {
                        "package" -> if (child.getAttribute("android:name") in REMOVED_QUERY_PACKAGES) {
                            queries.removeChild(child)
                            removedQueryPackages++
                        }
                        "provider" -> {
                            val authorities = child.getAttribute("android:authorities")
                                .split(';').map { it.trim() }.filter { it.isNotEmpty() }
                            val kept = authorities.filter { it !in REMOVED_QUERY_AUTHORITIES }
                            removedQueryAuthorities += authorities.size - kept.size
                            if (kept.isEmpty()) {
                                queries.removeChild(child)
                            } else if (kept.size != authorities.size) {
                                child.setAttribute("android:authorities", kept.joinToString(";"))
                            }
                        }
                    }
                }
            }

            for (tag in listOf("activity", "activity-alias", "service", "receiver")) {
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
                if (UNEXPORTED_PROVIDER_MARKERS.any { it in name }) {
                    provider.setAttribute("android:exported", "false")
                    unexportedProviders++
                }
            }
        }
        log.info(
            "Privacy: $removedPermissions permissions removed, $addedPermissions added, " +
                "$removedQueryPackages query packages and $removedQueryAuthorities query authorities " +
                "removed, $removedStatisticsLibraries statistics libraries removed, " +
                "$disabledComponents components disabled, $unexportedProviders providers unexported",
        )
        // Measured on CN 17.9.2 (pinned target, exact counts are the wrong-build guard):
        // 64 uses-permission entries, 48 removed, 16 kept (exact alarms, boot, notifications,
        // media-playback foreground service, own declared uses…), 2 added; 24 of 29 query
        // packages + all 3 telemetry query authorities removed; 2 statistics uses-libraries;
        // 18 components disabled; 21 of 25 providers unexported.
        if (removedPermissions != 47) throw PatchException("removed $removedPermissions permissions, expected 47")
        if (addedPermissions != ADDED_PERMISSIONS.size) {
            throw PatchException("added $addedPermissions permissions, expected ${ADDED_PERMISSIONS.size}")
        }
        if (removedQueryPackages != REMOVED_QUERY_PACKAGES.size) {
            throw PatchException("removed $removedQueryPackages query packages, expected ${REMOVED_QUERY_PACKAGES.size}")
        }
        if (removedQueryAuthorities != REMOVED_QUERY_AUTHORITIES.size) {
            throw PatchException(
                "removed $removedQueryAuthorities query authorities, expected ${REMOVED_QUERY_AUTHORITIES.size}",
            )
        }
        if (removedStatisticsLibraries != 2) {
            throw PatchException("removed $removedStatisticsLibraries statistics libraries, expected 2")
        }
        if (disabledComponents != 18) throw PatchException("disabled $disabledComponents components, expected 18")
        if (unexportedProviders != 21) throw PatchException("unexported $unexportedProviders providers, expected 21")

        // Morning broadcast switch (streaming weather/news voice at alarm time) out of settings:
        // res/xml/alarm_setting_prefs.xml exists in CN 17.9.2 and the Morning broadcast strings
        // are present, but the pref key itself lives inside the XML file, which the audit's
        // resource dump does not expand — so the key name (morning_switch, from the prepared
        // proxy measurement) is the one unverified token here. Without INTERNET the feature can
        // only fail silently either way; a missing key is logged loudly, not silently skipped,
        // and does not fail the whole privacy patch over a cosmetic switch.
        decode("res/xml", "res/layout", "res/layout-*")
        val res = this["res"]
        var prefsRemoved = 0
        File(res, "xml").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            if ("morning_switch" !in file.readText()) return@forEach
            val document = parse(file)
            var touched = false
            for (element in document.elements("*")) {
                if (element.getAttribute("android:key") == "morning_switch") {
                    element.parentNode.removeChild(element)
                    prefsRemoved++
                    touched = true
                }
            }
            if (touched) save(document, file)
        }
        log.info("Privacy: $prefsRemoved morning-broadcast preferences removed")
        if (prefsRemoved == 0) {
            log.warning("Privacy: morning_switch preference not found — switch may remain, stream still cut")
        }
        if (prefsRemoved > 1) throw PatchException("removed $prefsRemoved morning_switch preferences, expected at most 1")

        var hidden = 0
        val hiddenIds = mutableSetOf<String>()
        res.listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }
            ?.forEach { dir ->
                dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                    val text = file.readText()
                    if (HIDDEN_VIEW_IDS.none { "@+id/$it\"" in text || "@id/$it\"" in text }) return@forEach
                    val document = parse(file)
                    var touched = false
                    for (element in document.elements("*")) {
                        val id = element.getAttribute("android:id")
                            .removePrefix("@+id/").removePrefix("@id/")
                        if (id in HIDDEN_VIEW_IDS) {
                            element.setAttribute("android:visibility", "gone")
                            hidden++
                            hiddenIds += id
                            touched = true
                        }
                    }
                    if (touched) save(document, file)
                }
            }
        log.info("Privacy: $hidden weather/questionnaire views hidden (${hiddenIds.size} of ${HIDDEN_VIEW_IDS.size} ids)")
        if (hidden == 0) throw PatchException("no weather/questionnaire views found to hide")
        val missingIds = HIDDEN_VIEW_IDS - hiddenIds
        if (missingIds.isNotEmpty()) {
            log.warning("Privacy: layout ids not found in any decoded layout: $missingIds")
        }
    }
}

/** Makes one measured void hand-off method return at once; fails loudly if the pinned build changed. */
private fun BytecodePatchContext.dropHandOff(className: String, methodName: String, parameterTypes: String) {
    val method = mutableClassDefByOrNull(className)?.methods?.firstOrNull {
        it.name == methodName && it.returnType == "V" &&
            it.parameterTypes.joinToString("") == parameterTypes
    } ?: throw PatchException("$className.$methodName($parameterTypes) not found")
    method.addInstructions(0, "return-void")
    log.info("Privacy: $className.$methodName returns at once")
}

/**
 * DRS OplusTrack (com.oplus.drs.statistics.*), the statistics SDK this build actually bundles
 * (41 defined classes under com/oplus/drs/, measured). Every DRS agent funnels into
 * SimplerRouter.addTrackEvent (13 invoke sites measured), which dispatches to IRecorder
 * implementations (1 invoke site): ContentProviderRecorder inserts into
 * content://com.oplus.statistics.provider (x2 string occurrences) and
 * content://com.oplus.framework.network.drs.sdk.track (x1). Cutting SimplerRouter stops the funnel
 * before any recorder runs; cutting ContentProviderRecorder as well closes the provider hand-off
 * even if called directly. The older com.oplus.statistics.record.ProxyRecorder the launcher ports
 * cut (shared dropOplusTrackEvents) does not exist in this build — no such class in the audit — so
 * it is not called here; that mismatch is what broke the first Calendar version on device.
 * Seedling: this build bundles com.oplus.pantanal.seedling (82 defined classes, card providers
 * unexported above, pantanal <queries> package removed), but the audit shows no
 * com.oplus.seedling.sdk StatisticsTrackUtil and no content://com.oplus.pantanal.ums.track
 * authority, so the Calendar upload cut has no measured target here and is not invented. The
 * pantanal UMS binder strings that remain (ums.statictis, ums.IntentProvider, ums.decision) are
 * a named residual: visibility to that package is removed and INTERNET is gone, but an explicit
 * binder call from seedling code is not cut by this patch.
 */
private fun BytecodePatchContext.dropDrsTrackEvents() {
    val params = "Landroid/content/Context;Ljava/lang/String;Lcom/oplus/drs/statistics/data/TrackEvent;"
    dropHandOff("Lcom/oplus/drs/statistics/record/SimplerRouter;", "addTrackEvent", params)
    dropHandOff("Lcom/oplus/drs/statistics/record/ContentProviderRecorder;", "addTrackEvent", params)
}

/**
 * com.heytap.statistics.NearMeStatistics is not in the APK — it is ColorOS framework code the app
 * calls directly (framework type reference, measured), so there is no SDK method to cut. Measured
 * on CN 17.9.2: exactly 1 call site of onBaseEvent. The invoke becomes a nop (void return, no
 * move-result to fix up), the same call-site cut the Calendar patch uses for its 5 sites. Any
 * other count means the pinned build changed and the patch fails loudly instead of leaving a
 * live channel.
 */
private fun BytecodePatchContext.dropNearMeStatisticsCalls() {
    val nearMe = "Lcom/heytap/statistics/NearMeStatistics;"
    val callSiteClasses = mutableListOf<String>()
    classDefForEach { classDef ->
        for (method in classDef.methods) {
            method.implementation?.instructions?.forEach { insn ->
                val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                    ?: return@forEach
                if (ref.definingClass == nearMe && ref.name == "onBaseEvent") {
                    callSiteClasses += classDef.type
                }
            }
        }
    }
    if (callSiteClasses.size != 1) {
        throw PatchException("expected 1 NearMeStatistics.onBaseEvent call site, found ${callSiteClasses.size}")
    }
    var replaced = 0
    for (type in callSiteClasses.distinct()) {
        mutableClassDefBy(type).methods.forEach { method ->
            val instructions = method.implementation?.instructions?.toList() ?: return@forEach
            instructions.forEachIndexed { index, insn ->
                val ref = (insn as? ReferenceInstruction)?.reference as? MethodReference
                    ?: return@forEachIndexed
                if (ref.definingClass == nearMe && ref.name == "onBaseEvent") {
                    // replaceInstruction keeps labels (and any try range starting on the call).
                    method.replaceInstruction(index, "nop")
                    replaced++
                }
            }
        }
    }
    if (replaced != 1) throw PatchException("replaced $replaced of 1 NearMeStatistics.onBaseEvent calls")
    log.info("Privacy: 1 NearMeStatistics.onBaseEvent call removed")
}

/**
 * No trackers, no network: INTERNET and cleartext gone, location/all-packages/overlay/signature
 * permissions gone, NearX/DRS/HeyTap/epona/tingle/questionnaire/feedback components disabled or
 * unexported, statistics libraries and queries removed, weather views hidden, Morning broadcast
 * switch removed, the DRS event funnel returns at once and the single framework
 * NearMeStatistics call is nopped, so OPPO's statistics providers receive nothing over binder
 * either — the channels INTERNET removal alone does not close on ColorOS.
 * Kept working by design: exact alarms (SCHEDULE_EXACT_ALARM + USE_EXACT_ALARM kept,
 * USE_FULL_SCREEN_INTENT + ACCESS_NOTIFICATION_POLICY declarations added), full-screen alert,
 * boot reschedule, notifications/vibrate, timer/stopwatch/world clock, local ringtones, local
 * widgets.
 * Dies by design: weather data everywhere, Morning broadcast, online ringtones, floating
 * mini-timer, assistant cards/mini-activities, ring-for-other-app, vendor backup/restore,
 * feedback/questionnaire.
 * Signature privileges are lost (clone is a normal app): power-off alarm, legal-holiday/workday
 * ring data refresh, live-alert promotion and component-safe IPC may degrade — first device test
 * decides.
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET, no telemetry/weather/Morning broadcast, alarms and widgets stay local. ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CLOCK_CN)
    dependsOn(manifestPrivacyPatch)

    execute {
        dropDrsTrackEvents()
        dropNearMeStatisticsCalls()
    }
}
