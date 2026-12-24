package org.ungoogled.patches.colorosweather2.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.ungoogled.patches.coloros.dropOplusTrackEvents
import org.ungoogled.patches.colorosweather2.ColorOsWeatherCnConstants.COMPATIBILITY_COLOROS_WEATHER_CN
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSWeatherCN")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Permissions a weather forecast does not need, trimmed to what 17.15.200 actually declares
 * (30 uses-permission entries, 29 unique — ACCESS_BACKGROUND_LOCATION is declared twice).
 * INTERNET is removed HERE on purpose: the separate default-on
 * "Keep weather API only (weather-server.allawntech.com)" patch depends on this one and re-adds it.
 * ACCESS_NETWORK_STATE is kept (see crash-fix note at REMOVED_PERMISSIONS).
 * two for the forecast endpoint. Disable that patch and the clone is offline — forecast
 * dead, by design and stated in its description. That split is the consent switch: no patch
 * combination gives network without the tracker cuts.
 *
 * Kept: ACCESS_COARSE_LOCATION (city-level, only if Бос grants it; manual city search needs
 * none), POST_NOTIFICATIONS (severe-weather alerts), WAKE_LOCK, RECEIVE_BOOT_COMPLETED,
 * VIBRATE, FOREGROUND_SERVICE (refresh job), and the clone's own renamed
 * DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION.
 * Removed: fine/background location (coarse or manual only — this is also the AMap cut, see
 * below), FOREGROUND_SERVICE_LOCATION, Wi-Fi state (SSID = location), QUERY_ALL_PACKAGES,
 * and every OPPO/HeyTap vendor permission (15 entries: mcs push, metis, safe-*, component-safe).
 * Measured total removed: 23 entries. Permissions the prepared list named but this build does
 * not declare (camera, mic, contacts, phone, accounts, media, Bluetooth, NFC, ad-ID, …) are
 * gone from the list — pinned build, no dead entries.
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
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.QUERY_ALL_PACKAGES",
)

/**
 * Component class-name fragments measured against the 17.15.200 manifest (42 activities,
 * 17 services, 13 receivers, 20 providers). Exact expected match count: 26
 * (10 activities, 4 services, 0 receivers, 12 providers deleted).
 *
 * - "com.opos." — Oplus ads (opos/epona/tingle family): 7 activities incl. splash/feed web
 *   views and CalendarAdHelper.
 * - "customer.feedback", "oplus.questionnaire", "heytap.browser.tools" — feedback SDK,
 *   questionnaire, HeyTap browser server-env debug activity (its manifest meta-data carries
 *   the cloud-config hosts the Keep-weather-API patch neutralises).
 * - "heytap.msp" — HeyTap push callback services (2, exported).
 * - "com.oplus.drs." — DRS channel service + upload job service + channel provider.
 * - "heytap.log" — HLog SDK providers (2, :hlog process).
 * - "nearx.track" — NearX track storage providers (5). NearX itself is 171 defined classes;
 *   its uploads ride OkHttp and die with the host neutralisation in Keep-weather-API (or
 *   with INTERNET removal when that patch is off).
 * - "epona" (2 providers), "tingle" (1), "heytap.mspsdk" (push SDK init provider).
 *
 * AMap/Autonavi: 1,329 + 173 defined classes, an API-key meta-data and a native
 * libAMapSDK_MAP, but ZERO declared components — there is no AMap component to disable.
 * The cut is therefore: fine/background location + FOREGROUND_SERVICE_LOCATION removed
 * above, and every *.amap.com / *.autonavi.com host literal redirected to invalid.invalid
 * by the Keep-weather-API patch (the only patch that restores INTERNET). Coarse location
 * and manual city search remain; if city search was AMap-backed it dies and forecast-by-
 * manual-city depends on the weather API's own city endpoint — a device-test check.
 * Deliberately kept: seedling/pantanal card providers and FileShareProvider (widget cards),
 * backup/restore services, WeatherPushActivity/WeatherQueryActivity (stock-system entry
 * points, guarded by vendor permissions the clone cannot hold), WXEntryActivity (WeChat
 * share callback; its open.weixin.qq.com hosts are neutralised, so share-to-WeChat dies).
 */
private val DISABLED_COMPONENT_MARKERS = listOf(
    "com.opos.", "customer.feedback", "oplus.questionnaire", "heytap.browser.tools",
    "heytap.msp", "com.oplus.drs.", "heytap.log", "nearx.track",
    "epona", "tingle", "heytap.mspsdk",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET and unneeded permissions; disables telemetry/push/ads components.",
) {
    execute {
        var removedPermissions = 0
        var disabledComponents = 0
        document("AndroidManifest.xml").use { manifest ->
            for (element in manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23")) {
                val name = element.getAttribute("android:name")
                // Every OPPO/HeyTap safe/cloud/mcs permission is signature-level trust the
                // re-signed clone cannot hold anyway; requesting them only documents intent.
                // Drop them all, except the app's own (renamed by Change package name; the
                // unrenamed prefix is kept so applying Privacy alone does not strip its own
                // receiver guard) and the companion Weather Services guard, if ever declared
                // (measured: it is not — no com.coloros.weather.service.* uses-permission).
                val vendor = !name.startsWith("com.coloros.weather2.") &&
                    !name.startsWith("com.coloros.weather.service.") &&
                    (name.startsWith("com.oplus.") || name.startsWith("com.oppo.") ||
                    name.startsWith("com.heytap.") || name.startsWith("com.coloros.") ||
                    name.startsWith("oplus.") || name.startsWith("oppo.") || name.startsWith("heytap."))
                if (name in REMOVED_PERMISSIONS || vendor) {
                    element.parentNode.removeChild(element)
                    removedPermissions++
                }
            }

            val application = manifest.elements("application").single()
            application.setAttribute("android:usesCleartextTraffic", "false")

            // Disable, do not delete: code that resolves these components gets a disabled
            // component (refused/absent) instead of a missing-class crash. Providers are
            // the exception — a disabled provider makes ContentResolver throw
            // IllegalArgumentException on query, so tracker providers are deleted outright
            // and their SDK hand-offs are cut in bytecode below.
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

            // <queries> visibility for the telemetry providers/packages cut in bytecode
            // below. Measured on 17.15.200: 3 provider elements carrying 5 telemetry
            // authority occurrences (DCC track; DRS track + statistics provider + support
            // in one element; statistics provider again), and 5 telemetry package entries
            // (DRS, metis, pantanal.ums, htms, mcs). Visibility alone moves no data, but
            // with the hand-offs cut the clone has no reason to resolve them. Every other
            // <queries> entry (companion weather service, market, browser, documents UI,
            // stock package itself) is left exactly as declared.
            val telemetryAuthorities = setOf(
                "com.oplus.dcc.provider.TrackContentProvider",
                "com.oplus.framework.network.drs.sdk.track",
                "com.oplus.statistics.provider",
                "com.oplus.statistics.support.provider",
            )
            var removedAuthorities = 0
            for (provider in manifest.elements("provider").filter {
                (it.parentNode as? Element)?.tagName == "queries"
            }) {
                val authorities = provider.getAttribute("android:authorities")
                    .split(';').map { it.trim() }.filter { it.isNotEmpty() }
                val kept = authorities.filter { it !in telemetryAuthorities }
                removedAuthorities += authorities.size - kept.size
                if (kept.isEmpty()) {
                    provider.parentNode.removeChild(provider)
                } else if (kept.size != authorities.size) {
                    provider.setAttribute("android:authorities", kept.joinToString(";"))
                }
            }
            val telemetryPackages = setOf(
                "com.oplus.framework.network.drs", "com.oplus.metis",
                "com.oplus.pantanal.ums", "com.heytap.htms", "com.heytap.mcs",
            )
            var removedQueryPackages = 0
            for (pkg in manifest.elements("package").filter {
                (it.parentNode as? Element)?.tagName == "queries"
            }) {
                if (pkg.getAttribute("android:name") in telemetryPackages) {
                    pkg.parentNode.removeChild(pkg)
                    removedQueryPackages++
                }
            }
            log.info(
                "Privacy: $removedAuthorities telemetry query authorities and " +
                    "$removedQueryPackages telemetry query packages removed",
            )
            if (removedAuthorities != 5) {
                throw PatchException("expected 5 telemetry query authorities, found $removedAuthorities")
            }
            if (removedQueryPackages != 5) {
                throw PatchException("expected 5 telemetry query packages, found $removedQueryPackages")
            }
        }
        log.info("Privacy: $removedPermissions permissions removed, $disabledComponents components disabled/removed")
        // Measured on 17.15.200: 23 uses-permission entries removed (incl. the duplicated
        // ACCESS_BACKGROUND_LOCATION), 26 components disabled/deleted. Exact, loud.
        if (removedPermissions != 22) throw PatchException("expected 22 permissions removed, found $removedPermissions")
        if (disabledComponents != 26) throw PatchException("expected 26 tracker components, found $disabledComponents")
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
 * Both statistics generations are bundled in this build (measured): the newer DRS
 * OplusTrack (com.oplus.drs.*, 172 defined classes) AND the older com.oplus.statistics.*
 * (60 defined classes) — Calendar 17.9.0 had only DRS, the launcher ports only the old one.
 * DRS: every agent funnels into SimplerRouter.addTrackEvent (13 invoke sites measured),
 * dispatching to ContentProviderRecorder (content://com.oplus.statistics.provider) and an
 * obfuscated service recorder; cutting the funnel and the provider recorder closes both.
 * Old SDK: ProxyRecorder.addTrackEvent (13 invoke sites) is the funnel the shared
 * dropOplusTrackEvents() helper cuts; its ContentProviderRecorder is cut as well so a
 * direct call cannot reach the statistics provider either. Same parameter shape as
 * ProxyRecorder's (the IRecorder interface both implement).
 * Seedling: no cut — measured absent as a statistics channel here (no
 * com.oplus.seedling classes, no uploadBusinessTrack/uploadTechTrack refs); the pantanal
 * seedling code present is widget-card/file-share, kept. Inventing a Calendar-style
 * Seedling cut would fail the patch on a class this build does not have.
 */
private fun BytecodePatchContext.dropStatisticsHandOffs() {
    val drsParams = "Landroid/content/Context;Ljava/lang/String;Lcom/oplus/drs/statistics/data/TrackEvent;"
    dropHandOff("Lcom/oplus/drs/statistics/record/SimplerRouter;", "addTrackEvent", drsParams)
    dropHandOff("Lcom/oplus/drs/statistics/record/ContentProviderRecorder;", "addTrackEvent", drsParams)
    dropOplusTrackEvents()
    dropHandOff(
        "Lcom/oplus/statistics/record/ContentProviderRecorder;", "addTrackEvent",
        "Landroid/content/Context;Lcom/oplus/statistics/data/TrackEvent;",
    )
}

/**
 * com.heytap.statistics.NearMeStatistics is ColorOS framework code, not in the APK, so
 * there is no SDK method to cut. Measured on 17.15.200: exactly 2 call sites of
 * onBaseEvent. Each invoke becomes a nop (void return, no move-result to fix up).
 * Any other count means the pinned build changed and the patch fails loudly.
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
    if (callSiteClasses.size != 2) {
        throw PatchException("expected 2 NearMeStatistics.onBaseEvent call sites, found ${callSiteClasses.size}")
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
    if (replaced != 2) throw PatchException("replaced $replaced of 2 NearMeStatistics.onBaseEvent calls")
    log.info("Privacy: 2 NearMeStatistics.onBaseEvent calls removed")
}

/**
 * Trackers, ads, push and personalised services out; INTERNET out with them.
 * The channels INTERNET removal does not close on a ColorOS phone are binder IPC to OPPO's
 * statistics providers/services, which upload on the app's behalf — the bytecode cuts above
 * close every measured one: DRS SimplerRouter + ContentProviderRecorder, old-statistics
 * ProxyRecorder + ContentProviderRecorder, and the 2 framework NearMeStatistics call sites.
 * NearX (171 classes) uploads over OkHttp; with this patch alone there is no INTERNET, and
 * with Keep-weather-API its heytapmobi hosts are redirected to invalid.invalid.
 * Forecast network is NOT restored here — that is the separate, clearly named
 * "Keep weather API only (weather-server.allawntech.com)" patch, default on, which depends on this one.
 * Risk kept visible: SDK init code paths that assume their provider exists may throw on
 * first launch; that is the first thing device testing must check (rollback: uninstall clone).
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers, ads, account, push and personalized services",
    description = "No telemetry/push/ads components, no fine location, no INTERNET " +
        "(forecast network is the separate weather-server.allawntech.com patch). ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_WEATHER_CN)
    dependsOn(manifestPrivacyPatch)

    execute {
        dropStatisticsHandOffs()
        dropNearMeStatisticsCalls()
    }
}
