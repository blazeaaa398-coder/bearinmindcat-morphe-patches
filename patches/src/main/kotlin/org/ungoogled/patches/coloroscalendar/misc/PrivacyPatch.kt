package org.ungoogled.patches.coloroscalendar.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.ungoogled.patches.coloroscalendar.ColorOsCalendarConstants.COMPATIBILITY_COLOROS_CALENDAR
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSCalendar")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Permissions a calendar does not need. Removing INTERNET is the load-bearing change: without it no bundled
 * SDK (NearX/DCC/HeyTap/AMap/ads, 13 native libs) can exfiltrate anything itself. The channels INTERNET
 * removal does not close on a ColorOS phone are binder IPC to OPPO's statistics providers/services, which
 * upload on the app's behalf. Measured on 17.9.0 (dex inspection): this build bundles the newer DRS
 * OplusTrack (com.oplus.drs.statistics.*), not the older com.oplus.statistics.record.ProxyRecorder the
 * launcher ports cut — that class does not exist here, which is why the first version of this patch failed
 * on device. The bytecode cuts below close every measured binder hand-off: DRS SimplerRouter (the funnel
 * all DRS agents call) and ContentProviderRecorder (content://com.oplus.statistics.provider), Seedling
 * StatisticsTrackUtil uploads (content://com.oplus.pantanal.ums.track), and the 5 call sites of the
 * framework's NearMeStatistics.onBaseEvent. Kept: READ/WRITE_CALENDAR, POST_NOTIFICATIONS, VIBRATE,
 * RECEIVE_BOOT_COMPLETED, SCHEDULE_EXACT_ALARM/USE_EXACT_ALARM, WAKE_LOCK, FOREGROUND_SERVICE (reminders),
 * GET_ACCOUNTS + sync-settings reads (account list), READ_CONTACTS is removed (attendee picker degrades to
 * manual entry; re-add if Бос uses invite-by-contact).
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

            // <queries> visibility declarations for the telemetry providers/services cut in bytecode
            // below. Measured on 17.9.0: 5 provider elements carrying 8 telemetry authority occurrences
            // (statistics provider/support, DCC track, DRS track, HeyTap htms binder; one element also
            // names com.oplus.ocar.OCarEntryProvider, which is kept). Visibility alone moves no data,
            // but with the hand-offs cut the clone has no reason to resolve these packages at all.
            val telemetryAuthorities = setOf(
                "com.oplus.statistics.provider",
                "com.oplus.statistics.support.provider",
                "com.oplus.dcc.provider.TrackContentProvider",
                "com.oplus.framework.network.drs.sdk.track",
                "com.heytap.htms.BinderProvider",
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
                "com.heytap.htms", "com.oplus.pantanal.ums", "com.oplus.utrace.agent",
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
            if (removedAuthorities < 5) {
                throw PatchException("only $removedAuthorities telemetry query authorities found")
            }
            if (removedQueryPackages != telemetryPackages.size) {
                throw PatchException("only $removedQueryPackages telemetry query packages found")
            }
        }
        log.info("Privacy: $removedPermissions permissions removed, $disabledComponents components disabled/removed")
        if (removedPermissions < 30) throw PatchException("only $removedPermissions permissions removed")
        if (disabledComponents < 10) throw PatchException("only $disabledComponents tracker components found")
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
 * Device-proven launch crash (BOS diagnostics, bundle 1.0.36, Calendar 17.9.0 on PLG110):
 * AllInOneActivity.onCreate calls WindowUtils.registerWindowModeChange(), which registers an
 * OplusZoomWindowManager observer. ColorOS gates that binder call behind the signature vendor
 * permission oplus.permission.OPLUS_COMPONENT_SAFE, so the re-signed clone dies with
 * SecurityException before the first frame. Redeclaring the permission cannot help: the clone
 * does not hold OPPO's signature. The observer only tracks zoom/floating-window mode, so the
 * registration method returns at once. Other zoom paths are already guarded in this build:
 * WindowUtils.isInZoomMode() catches Exception, the UIConfigMonitor register/unregister helper
 * catches Throwable, and COUI's getCurrentZoomWindowState() call is try/caught. Broadcast
 * registerReceiver/sendBroadcast uses of OPPO_COMPONENT_SAFE only name the permission senders or
 * receivers must hold; the registering/sending app does not need to hold it.
 */
private fun BytecodePatchContext.dropZoomWindowObserverRegistration() {
    val className =
        "Lcom/coloros/calendar/foundation/utillib/devicehelper/WindowUtils;"
    val matches = mutableClassDefByOrNull(className)?.methods?.filter {
        it.name == "registerWindowModeChange" && it.returnType == "V" &&
            it.parameterTypes.isEmpty()
    } ?: throw PatchException("$className not found for zoom-window cut")
    if (matches.size != 1) {
        throw PatchException(
            "expected 1 WindowUtils.registerWindowModeChange()V, found ${matches.size}",
        )
    }
    val method = matches.single()
    if (method.implementation == null) {
        throw PatchException("WindowUtils.registerWindowModeChange has no implementation")
    }
    method.addInstructions(0, "return-void")
    log.info("Privacy: WindowUtils.registerWindowModeChange returns at once (zoom-window observer disabled)")
}

/**
 * Post-consent SDK inits (BOS 1.0.40). Device evidence: terms + permission dialog render,
 * after full Allow the clone exits, and every relaunch splash-exits. Static trace of
 * 17.9.0: accepting terms sets agreeInternet=true and RequestInternetDialog.commonAgreeOps
 * calls OPlusCalendarApplication.e() (HeyTap account SDK, AcAccountManager.init), g()
 * (commercial/ads SDK, FeedAdManager.init) and j() (OPOS monitor SDK) unguarded; e() and
 * j() also run unguarded in Application.onCreate, gated only on agreeInternet — which is
 * why the first launch reached terms (agreeInternet still false) and every launch after
 * acceptance dies before the first frame in the re-signed, INTERNET-less clone whose
 * account/ads/monitor components and vendor permissions this patch removes. The static
 * f() initCloudSync, k() initPushAgent and m() registerStatisticsDispatcher are the same
 * class of hand-off (HeyTap cloud sync / push / statistics dispatcher) and are cut with
 * them. None of these serve the local calendar: CalendarProvider CRUD, Google events via
 * the system sync adapter, reminders and widgets do not touch them. Each cut asserts
 * exactly one matching void method on the pinned build.
 */
private fun BytecodePatchContext.dropExactVoid(className: String, methodName: String, parameterTypes: String) {
    val matches = mutableClassDefByOrNull(className)?.methods?.filter {
        it.name == methodName && it.returnType == "V" &&
            it.parameterTypes.joinToString("") == parameterTypes
    } ?: throw PatchException("$className not found for $methodName cut")
    if (matches.size != 1) {
        throw PatchException("expected 1 $className.$methodName($parameterTypes)V, found ${matches.size}")
    }
    val method = matches.single()
    if (method.implementation == null) {
        throw PatchException("$className.$methodName has no implementation")
    }
    method.addInstructions(0, "return-void")
    log.info("Privacy: $className.$methodName returns at once (post-consent SDK init disabled)")
}

private fun BytecodePatchContext.dropPostConsentSdkInits() {
    val app = "Lcom/coloros/calendar/app/app/OPlusCalendarApplication;"
    dropExactVoid(app, "e", "") // initAccountBaseSDK (HeyTap account)
    dropExactVoid(app, "g", "") // initCommercialSDK (ads)
    dropExactVoid(app, "j", "") // initOPOSMonotorSdk (monitor)
    dropExactVoid(app, "f", "Landroid/content/Context;") // initCloudSync
    dropExactVoid(app, "k", "Landroid/content/Context;") // initPushAgent
    dropExactVoid(app, "m", "Landroid/content/Context;") // registerStatisticsDispatcher
}

/**
 * Cloud-sync ability gate + subscription-card inits (BOS 1.0.40, same crash family).
 * cb7.a() (dex Lcb7;) is "cloud-sync ability present AND agreeInternet": the Allow click's
 * commonAgreeOps calls wc3 cloud/push init directly (setAdminIsLoginToCloudSync,
 * initCloudSyncConfig, initPushAgent, trigRecoveryNow) unguarded behind that gate, and
 * async cloud load / CloudKit observer / cloud login-logout hooks key off it too.
 * Forcing a() false closes the whole HeyTap cloud surface at its single gate; b() only
 * drives cloud-sync settings-row visibility, so forcing it false also hides that dead
 * row. AllInOneActivity.Y() is Pantanal/Seedling subscription-card init (bd5.a +
 * xb3.b callback registration, unguarded tail) run after consent and on relaunch;
 * MonthFragment.a0() is checkSubscribeCardState -> subscription list sync after
 * agreement. Both are pure subscription-card work the clone must not run; local month
 * view, CalendarProvider CRUD, reminders and widgets do not touch them.
 */
private fun BytecodePatchContext.forceFalseExact(className: String, methodName: String) {
    val matches = mutableClassDefByOrNull(className)?.methods?.filter {
        it.name == methodName && it.returnType == "Z" && it.parameterTypes.isEmpty()
    } ?: throw PatchException("$className not found for $methodName cut")
    if (matches.size != 1) {
        throw PatchException("expected 1 $className.$methodName()Z, found ${matches.size}")
    }
    val method = matches.single()
    if (method.implementation == null) {
        throw PatchException("$className.$methodName has no implementation")
    }
    method.addInstructions(0, "const/4 v0, 0x0\nreturn v0")
    log.info("Privacy: $className.$methodName forced false (cloud-sync gate closed)")
}

private fun BytecodePatchContext.dropCloudAndSubscriptionCards() {
    forceFalseExact("Lcb7;", "a")
    forceFalseExact("Lcb7;", "b")
    dropExactVoid("Lcom/android/calendar/AllInOneActivity;", "Y", "")
    dropExactVoid("Lcom/android/calendar/ui/main/calendar/month/MonthFragment;", "a0", "")
}

/**
 * Tangram cloud-config load (BOS 1.0.41 candidate1, single-variable cut).
 * Device evidence after 1.0.40: Calendar clone still exits after terms/full
 * permission and on relaunch; the only log received was the stale 1.0.36 zoom
 * crash, so the remaining agreeInternet-gated init paths were re-audited
 * statically. CloudOperate.setCloudParamAndLoad(Context) is called from the
 * b0() IO coroutine only when agreeInternet is true — i.e. first after terms
 * acceptance and on every relaunch, exactly the reported symptom — and drives
 * Tangram cloud-config service registration plus MSP IPC (ad/holiday/task-BR/
 * switch/sub-card config loads) in the re-signed, INTERNET-less clone whose
 * cloud components and vendor permissions this patch removes. None of it
 * serves the local calendar: CalendarProvider CRUD, Google events via the
 * system sync adapter, reminders, widgets and month/week/day views use local
 * defaults without cloud config. Questionnaire/initLog/HeytapID and
 * recovery/migration/fragment/WindowUtils paths are deliberately NOT stacked
 * in candidate1; if the clone still exits, the unique candidate diagnostics
 * log decides the next targeted cut.
 */
private fun BytecodePatchContext.dropCloudOperateConfigLoad() {
    dropExactVoid(
        "Lcom/coloros/calendar/app/cloudconfig/CloudOperate;",
        "setCloudParamAndLoad",
        "Landroid/content/Context;",
    )
}

/**
 * DRS OplusTrack (com.oplus.drs.statistics.*), the statistics SDK this build actually bundles. Every DRS
 * agent (app start, page visit, common/dynamic events, exception, user action, static period data) funnels
 * into SimplerRouter.addTrackEvent, which dispatches to IRecorder implementations: ContentProviderRecorder
 * inserts into content://com.oplus.statistics.provider/track_event (plus /support and
 * content://com.oplus.framework.network.drs.sdk.track), and an obfuscated recorder starts a service with
 * an Intent. Cutting SimplerRouter stops the funnel before any recorder runs; cutting
 * ContentProviderRecorder as well closes the provider hand-off even if called directly. The older
 * com.oplus.statistics.record.ProxyRecorder the launcher ports cut does not exist in this build.
 */
private fun BytecodePatchContext.dropDrsTrackEvents() {
    val params = "Landroid/content/Context;Ljava/lang/String;Lcom/oplus/drs/statistics/data/TrackEvent;"
    dropHandOff("Lcom/oplus/drs/statistics/record/SimplerRouter;", "addTrackEvent", params)
    dropHandOff("Lcom/oplus/drs/statistics/record/ContentProviderRecorder;", "addTrackEvent", params)
}

/**
 * Seedling statistics uploads hand events to content://com.oplus.pantanal.ums.track (business/technology)
 * over binder. Both upload entry points return at once; the $default synthetic wrappers delegate to them.
 */
private fun BytecodePatchContext.dropSeedlingTrackUploads() {
    val params = "Landroid/content/Context;Ljava/lang/String;Ljava/util/Map;Ljava/lang/String;"
    dropHandOff("Lcom/oplus/seedling/sdk/statistics/StatisticsTrackUtil;", "uploadBusinessTrack", params)
    dropHandOff("Lcom/oplus/seedling/sdk/statistics/StatisticsTrackUtil;", "uploadTechTrack", params)
}

/**
 * com.heytap.statistics.NearMeStatistics is not in the APK — it is ColorOS framework code the app calls
 * directly, so there is no SDK method to cut. Measured on 17.9.0: exactly 5 call sites of
 * onBaseEvent(Context, int, BaseEvent), all in obfuscated app classes. Each invoke becomes a nop
 * (void return, no move-result to fix up), the same call-site cut the ColorOS camera telemetry patch
 * uses for the log service. Any other count means the pinned build changed and the patch fails loudly
 * instead of leaving a live channel.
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
    if (callSiteClasses.size != 5) {
        throw PatchException("expected 5 NearMeStatistics.onBaseEvent call sites, found ${callSiteClasses.size}")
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
    if (replaced != 5) throw PatchException("replaced $replaced of 5 NearMeStatistics.onBaseEvent calls")
    log.info("Privacy: 5 NearMeStatistics.onBaseEvent calls removed")
}

/**
 * No trackers, no hieroglyphs' network half: INTERNET and cleartext gone, location/mic/contacts/all-packages
 * gone, NearX/DCC/HeyTap push/cloud/ads/AMap components disabled or deleted, and every measured binder
 * hand-off to OPPO's statistics providers/services returns at once or is removed at the call site, so
 * nothing reaches them either. NearX track uploads over OkHttp and dies with INTERNET.
 * What dies with it, by design: weather, holiday/subscription downloads, HeyTap cloud sync and push,
 * AMap location in event editor, Breeno/assistant cards, course timetable sync. Core calendar, Google
 * accounts via the system CalendarProvider, reminders and widgets' local data do not need any of it.
 * Risk kept visible: SDK init code paths that assume their provider exists may throw on first launch;
 * that is the first thing device testing must check (see README rollback).
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET, no telemetry/push/cloud/ads components, no location/mic/contacts permissions. ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it). Zoom/floating-window observer registration disabled (ColorOS signature permission the clone cannot hold; it crashed launch). HeyTap account, ads, OPOS monitor, cloud-sync, push and statistics-dispatcher inits disabled (they run unguarded after terms acceptance and crashed the clone on every launch after consent).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALENDAR)
    dependsOn(manifestPrivacyPatch)

    execute {
        dropPostConsentSdkInits()
        dropCloudAndSubscriptionCards()
        dropCloudOperateConfigLoad()
        dropZoomWindowObserverRegistration()
        dropDrsTrackEvents()
        dropSeedlingTrackUploads()
        dropNearMeStatisticsCalls()
    }
}
