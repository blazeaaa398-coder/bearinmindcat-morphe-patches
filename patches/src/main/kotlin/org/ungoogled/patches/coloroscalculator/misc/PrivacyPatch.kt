package org.ungoogled.patches.coloroscalculator.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.coloroscalculator.ColorOsCalculatorCnConstants.COMPATIBILITY_COLOROS_CALCULATOR_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSCalculatorCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

private fun parse(file: File): Document =
    DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

private fun save(document: Document, file: File) {
    TransformerFactory.newInstance().newTransformer()
        .transform(DOMSource(document), StreamResult(file))
}

/**
 * Permissions a calculator does not need, measured against CN 17.4.4 (25 uses-permissions; every entry
 * below is present in that build, and the vendor-prefix rule below removes the other 11).
 * Removing INTERNET is the load-bearing change: without it no bundled SDK (DRS OplusTrack, epona/tingle,
 * HeyTap OpenID, feedback, MSA OAID) can exfiltrate anything itself, live currency rates cannot refresh,
 * and the plugin framework / internet-agree flow has nothing to agree to.
 * Result has NO dangerous permissions at all. Kept, all normal/signature-own level: VIBRATE (key
 * haptics), MODIFY_AUDIO_SETTINGS (spoken-result/TTS volume handling) and the clone's own renamed
 * DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION. Everything else goes, including POST_NOTIFICATIONS and the
 * FOREGROUND_SERVICE trio (only the plugin/float-window services used them, both disabled below),
 * SYSTEM_ALERT_WINDOW (floating calculator dies — a calculator does not need to draw over other apps),
 * WRITE_SETTINGS, the typo'd signature android.Manifest.permission.MODIFY_PHONE_STATE,
 * com.asus.msa.SupplementaryDID.ACCESS (MSA device-id), and the QUERY_ALL_PACKAGES twin, which this
 * build spells literally ".permission.QUERY_ALL_PACKAGES" (measured; the fully qualified spelling the
 * Global proxy suggested would have matched nothing and left it in).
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
    ".permission.QUERY_ALL_PACKAGES",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.WRITE_SETTINGS",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.Manifest.permission.MODIFY_PHONE_STATE",
    "com.asus.msa.SupplementaryDID.ACCESS",
)

/** Vendor uses-permission prefixes: signature trust the clone cannot hold. The clone's own declared
 *  permissions survive via the declared-name set read from the manifest, so patch order (rename first
 *  or not) does not matter. oplus.bracketspace falls under these prefixes. Measured hits: 11
 *  (com.oplus.permission.safe.* x5, com.oppo.permission.safe.* x3, oplus.bracketspace.*,
 *  oplus.permission.OPLUS_COMPONENT_SAFE, oppo.permission.OPPO_COMPONENT_SAFE). */
private val VENDOR_PERMISSION_PREFIXES = listOf(
    "com.oplus.", "com.oppo.", "com.heytap.", "com.coloros.", "oplus.", "oppo.", "heytap.",
    "com.android.launcher.", "com.asus.msa.",
)

/**
 * Components disabled outright (enabled=false, exported=false), each marker measured hitting exactly
 * one component in CN 17.4.4 (8 total): live-currency ExchangeRateActivity, FinTools container,
 * feedback (both processes), plugin framework (PluginService, InternetAgreeService,
 * PluginConfirmActivity), floating-window service. Standard/scientific/history and the offline unit
 * converter (rates ship as assets/…_rate.json, measured) do not touch any of these.
 * Currency honesty: the Converter tab's category list is built in code, so the currency category
 * inside Converter cannot be removed by manifest/layout edits alone. What this patch does: no
 * INTERNET (rates can never refresh or phone home), standalone exchange activity disabled, currency
 * provider unexported, financial-tools entrance hidden. If the in-tab currency page still shows
 * bundled/stale rates on device, removing the category is a bytecode-fingerprint follow-up —
 * deliberately not faked here.
 */
private val DISABLED_COMPONENT_MARKERS = listOf(
    "ExchangeRateActivity", "FinToolsActivity", "customer.feedback", "FeedBackMultiProcessActivity",
    "PluginService", "InternetAgreeService", "PluginConfirmActivity", "FloatWindowService",
)

/**
 * Assistant-facing activities unexported, not disabled (13 measured: 8 unit converters, settings, rate
 * dialog, mini activity, dispatcher, base converter): they must still launch from inside the clone;
 * only the vendor assistant / other apps lose their entry point (their guards were vendor-signature
 * permissions the clone's callers cannot be distinguished by anyway). BaseConvertActivity is already
 * exported=false in stock; setting it again is a no-op kept for the exact count.
 */
private val UNEXPORTED_ACTIVITY_MARKERS = listOf(
    ".activity.unit.", "SettingActivity", "RateDialogActivity", "MiniActivity", "DispatcherActivity",
    "BaseConvertActivity",
)

/**
 * Providers unexported, not deleted (6 measured): internal queries still work (no SDK-init crash from
 * a missing provider), external reach ends — epona x2 / tingle IPC, currency provider, lock-screen
 * card providers x2. Settings-search provider stays exported behind READ_SEARCH_INDEXABLES;
 * calculator/unit providers and androidx-startup are already exported=false in stock. TingleProvider
 * is already exported=false; setting it again is a no-op kept for the exact count.
 */
private val UNEXPORTED_PROVIDER_MARKERS = listOf(
    "epona", "tingle", "CurrencyConvertProvider", "card.Calculator",
)

/** <queries> packages that only serve vendor/account features (8 measured, exact names): boot
 *  registration, bracket space, phone manager, DRS framework, FinShell wallet, assistant screen,
 *  pantanal UMS, HeyTap OpenID account. Kept: documents UI x2 (file picking) and the TTS intent. */
private val REMOVED_QUERY_PACKAGES = setOf(
    "com.coloros.bootreg",
    "com.oplus.bracketspace",
    "com.coloros.phonemanager",
    "com.oplus.framework.network.drs",
    "com.finshell.wallet",
    "com.coloros.assistantscreen",
    "com.oplus.pantanal.ums",
    "com.heytap.openid",
)

/** Telemetry authorities in the single <queries> provider element (3 measured). Visibility alone
 *  moves no data, but with the DRS hand-off cut in bytecode below the clone has no reason to resolve
 *  these providers at all. */
private val REMOVED_QUERY_AUTHORITIES = setOf(
    "com.oplus.framework.network.drs.sdk.track",
    "com.oplus.statistics.provider",
    "com.oplus.statistics.support.provider",
)

/** Layout view ids that exist only as entrances to network/financial features. Hidden, not deleted:
 *  code that looks them up still finds them. The id exists in the CN 17.4.4 resource table
 *  (id/financial_tools_container). The loan calculator itself is offline math and is left alone; if
 *  its only entrance was this container, it becomes unreachable, which is acceptable — it is not part
 *  of standard/scientific/history/offline-converter. */
private val HIDDEN_VIEW_IDS = setOf(
    "financial_tools_container",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET and unneeded permissions; disables currency/plugin/feedback components.",
) {
    execute {
        var removedPermissions = 0
        var removedQueryPackages = 0
        var removedQueryAuthorities = 0
        var removedStatisticsLibraries = 0
        var disabledComponents = 0
        var unexportedActivities = 0
        var unexportedProviders = 0
        document("AndroidManifest.xml").use { manifest ->
            val ownPackage = manifest.documentElement.getAttribute("package")
            // Own declared permissions (renamed or not) guard the clone's own components: keep,
            // unless explicitly listed above. Reading the declared set makes this independent of
            // whether Change package name already ran.
            val declared = manifest.elements("permission")
                .map { it.getAttribute("android:name") }.toSet()
            for (element in manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23")) {
                val name = element.getAttribute("android:name")
                val own = name in declared ||
                    (name.startsWith("$ownPackage.") && name !in REMOVED_PERMISSIONS)
                val vendor = !own && VENDOR_PERMISSION_PREFIXES.any { name.startsWith(it) }
                if (name in REMOVED_PERMISSIONS || vendor) {
                    element.parentNode.removeChild(element)
                    removedPermissions++
                }
            }

            val application = manifest.elements("application").single()
            application.setAttribute("android:usesCleartextTraffic", "false")
            // Stock networkSecurityConfig (@0x7f140005, measured present) permits cleartext; with no
            // INTERNET it is dead weight and a bad example — drop the reference entirely.
            if (!application.hasAttribute("android:networkSecurityConfig")) {
                throw PatchException("expected stock android:networkSecurityConfig to remove")
            }
            application.removeAttribute("android:networkSecurityConfig")

            // Statistics framework library: com.coloros.statistics, optional (required=false) in
            // stock, gone in the clone so DRS has no framework half to bind to. The two
            // androidx.window libraries stay.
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
                    when {
                        DISABLED_COMPONENT_MARKERS.any { it in name } -> {
                            element.setAttribute("android:enabled", "false")
                            element.setAttribute("android:exported", "false")
                            disabledComponents++
                        }
                        tag == "activity" && UNEXPORTED_ACTIVITY_MARKERS.any { it in name } -> {
                            element.setAttribute("android:exported", "false")
                            unexportedActivities++
                        }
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
            "Privacy: $removedPermissions permissions removed, $removedQueryPackages query packages and " +
                "$removedQueryAuthorities query authorities removed, $removedStatisticsLibraries statistics " +
                "libraries removed, $disabledComponents components disabled, $unexportedActivities activities " +
                "and $unexportedProviders providers unexported",
        )
        // Measured on CN 17.4.4 (pinned target, exact counts are the wrong-build guard):
        // 25 uses-permissions, 22 removed (VIBRATE + MODIFY_AUDIO_SETTINGS + own receiver permission
        // kept); 8 of 10 query packages + all 3 telemetry query authorities removed; 1 statistics
        // uses-library; 8 components disabled; 13 activities and 6 providers unexported.
        if (removedPermissions != 21) throw PatchException("removed $removedPermissions permissions, expected 21")
        if (removedQueryPackages != REMOVED_QUERY_PACKAGES.size) {
            throw PatchException("removed $removedQueryPackages query packages, expected ${REMOVED_QUERY_PACKAGES.size}")
        }
        if (removedQueryAuthorities != REMOVED_QUERY_AUTHORITIES.size) {
            throw PatchException(
                "removed $removedQueryAuthorities query authorities, expected ${REMOVED_QUERY_AUTHORITIES.size}",
            )
        }
        if (removedStatisticsLibraries != 1) {
            throw PatchException("removed $removedStatisticsLibraries statistics libraries, expected 1")
        }
        if (disabledComponents != 8) throw PatchException("disabled $disabledComponents components, expected 8")
        if (unexportedActivities != 13) {
            throw PatchException("unexported $unexportedActivities activities, expected 13")
        }
        if (unexportedProviders != 6) throw PatchException("unexported $unexportedProviders providers, expected 6")

        decode("res/layout", "res/layout-*")
        val res = this["res"]
        var hidden = 0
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
                            touched = true
                        }
                    }
                    if (touched) save(document, file)
                }
            }
        log.info("Privacy: $hidden financial-tools views hidden")
        if (hidden == 0) throw PatchException("no financial-tools entrance view found to hide")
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
 * (65 defined classes under com/oplus/drs/, measured). Every DRS agent funnels into
 * SimplerRouter.addTrackEvent (13 invoke sites measured), which dispatches to IRecorder
 * implementations (1 invoke site): ContentProviderRecorder inserts into
 * content://com.oplus.statistics.provider (x2 string occurrences) and
 * content://com.oplus.framework.network.drs.sdk.track (x1). Cutting SimplerRouter stops the funnel
 * before any recorder runs; cutting ContentProviderRecorder as well closes the provider hand-off
 * even if called directly. The older com.oplus.statistics.record.ProxyRecorder the launcher ports
 * cut (shared dropOplusTrackEvents) does not exist in this build — no such class in the audit — so
 * it is not called here; that mismatch is what broke the first Calendar version on device.
 * No other measured binder telemetry channel exists in CN 17.4.4: no NearMeStatistics.onBaseEvent
 * references, no Seedling StatisticsTrackUtil / pantanal-ums-track authority, no statistics
 * component in the manifest. HeyTap OpenID (38 defined classes) and feedback
 * (rest-cn-feedback.heytapmobi.com) die with INTERNET and the removed OpenID <queries> package;
 * no measured hand-off method exists to cut for them, so none is invented.
 */
private fun BytecodePatchContext.dropDrsTrackEvents() {
    val params = "Landroid/content/Context;Ljava/lang/String;Lcom/oplus/drs/statistics/data/TrackEvent;"
    dropHandOff("Lcom/oplus/drs/statistics/record/SimplerRouter;", "addTrackEvent", params)
    dropHandOff("Lcom/oplus/drs/statistics/record/ContentProviderRecorder;", "addTrackEvent", params)
}

/**
 * No trackers, no network, no account: INTERNET and cleartext gone, every dangerous/signature/vendor
 * permission gone (only VIBRATE + MODIFY_AUDIO_SETTINGS + own receiver permission remain),
 * DRS/epona/tingle/feedback/plugin/float-window components disabled or unexported, statistics
 * library and account/wallet/telemetry queries removed, financial-tools entrance hidden, and the DRS
 * event funnel returns at once so OPPO's statistics provider receives nothing over binder either —
 * the one exfiltration channel INTERNET removal alone does not close on ColorOS.
 * Kept working by design: standard + scientific calculator, history, offline unit/base converter
 * (asset rates), settings, haptics, spoken results.
 * Dies by design: live currency refresh (standalone exchange screen disabled; in-tab currency
 * category may still render stale/bundled rates — see DISABLED_COMPONENT_MARKERS note), FinTools,
 * floating calculator, plugin/internet-agree flow, feedback, HeyTap account/OpenID, assistant
 * entry points.
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET, no trackers/account/live currency; calculator and offline converter stay. ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALCULATOR_CN)
    dependsOn(manifestPrivacyPatch)

    execute {
        dropDrsTrackEvents()
    }
}
