package org.ungoogled.patches.colorosnotes.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.ungoogled.patches.coloros.dropOplusTrackEvents
import org.ungoogled.patches.colorosnotes.ColorOsNotesCnConstants.COMPATIBILITY_COLOROS_NOTES_CN
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSNotesCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Permissions a local notes app does not need. Removing INTERNET is the load-bearing change: without it no
 * bundled SDK (HeyTap cloud/AI, NearX/DCC statistics, Azure speech, questionnaire/feedback H5) can
 * exfiltrate or fetch anything itself, whatever its code tries. The channels INTERNET removal does not
 * close on a ColorOS phone are binder IPC to OPPO's statistics providers/services, which upload on the
 * app's behalf; the bytecode cuts below close every measured one (this build bundles BOTH OplusTrack
 * generations — see dropDrsTrackEvents and the dropOplusTrackEvents call).
 *
 * Measured on 17.1.0: 61 uses-permission elements, 54 removed by this patch, 7 kept:
 * FOREGROUND_SERVICE, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, SCHEDULE_EXACT_ALARM, VIBRATE, WAKE_LOCK
 * (note reminders) and the clone's own renamed DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION. Contradictions
 * with the pre-audit design, now measured fact: there is no CAMERA permission (in-app scanning never held
 * it; picker/system-camera intents remain), no READ_MEDIA_* / legacy storage, no location, no contacts, no
 * USE_BIOMETRIC/USE_FINGERPRINT (locked-notes unlock therefore cannot be plain BiometricPrompt under this
 * manifest — see REPORT.md), no USE_EXACT_ALARM. Present and removed beyond the original list:
 * READ_FRAME_BUFFER, REQUEST_INSTALL_PACKAGES, SYSTEM_OVERLAY_WINDOW, FOREGROUND_SERVICE_DATA_SYNC
 * (cloud-sync foreground service; the base FOREGROUND_SERVICE stays), FOREGROUND_SERVICE_MICROPHONE with
 * RECORD_AUDIO, and the launcher-settings / OnePlus-launcher-backup permissions.
 * Removed with a visible cost, decided not accidental:
 * - RECORD_AUDIO: voice-note recording and cloud speech-to-text die together. The mic is the single most
 *   sensitive permission in a notes app and its headline CN feature is cloud STT (Azure initializer in
 *   meta-data); re-adding it is a one-line change here if local voice memos are wanted back.
 * - QUERY_ALL_PACKAGES, GET_ACCOUNTS/MANAGE_ACCOUNTS/USE_CREDENTIALS: cloud account list is a removed
 *   feature; attachment picking needs no permission (SAF / photo picker).
 * Entries in this set that the audited manifest does not declare (CAMERA, location, contacts, media, SMS…)
 * are decision guards only; the exact removed count asserted below is the measured one.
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
    "android.permission.CHANGE_NETWORK_STATE",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_LOCATION_EXTRA_COMMANDS",
    "android.permission.ACCESS_MEDIA_LOCATION",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.FOREGROUND_SERVICE_CAMERA",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.RECORD_AUDIO",
    "android.permission.CAMERA",
    "android.permission.READ_CONTACTS",
    "android.permission.WRITE_CONTACTS",
    "android.permission.GET_ACCOUNTS",
    "android.permission.MANAGE_ACCOUNTS",
    "android.permission.USE_CREDENTIALS",
    "android.permission.GET_ACCOUNTS_PRIVILEGED",
    "android.permission.READ_SMS",
    "android.permission.RECEIVE_SMS",
    "android.permission.SEND_SMS",
    "android.permission.READ_CALL_LOG",
    "android.permission.CALL_PHONE",
    "android.permission.READ_PHONE_STATE",
    "android.permission.QUERY_ALL_PACKAGES",
    ".permission.QUERY_ALL_PACKAGES",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.SYSTEM_OVERLAY_WINDOW",
    "android.permission.WRITE_SETTINGS",
    "android.permission.READ_FRAME_BUFFER",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.MANAGE_MEDIA",
    "android.permission.NFC",
    "android.permission.BLUETOOTH",
    "android.permission.BLUETOOTH_ADMIN",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.NEARBY_WIFI_DEVICES",
    "android.permission.MANAGE_USERS",
    "android.permission.INTERACT_ACROSS_USERS",
    "android.permission.STATUS_BAR",
    "android.permission.BROADCAST_CLOSE_SYSTEM_DIALOGS",
    "android.permission.UPDATE_APP_OPS_STATS",
    "android.permission.USE_RESERVED_DISK",
    "android.permission.DISABLE_KEYGUARD",
    "android.permission.TURN_SCREEN_ON",
    "android.permission.LAUNCH_APP",
    "android.permission.WRITE_SYNC_SETTINGS",
    "android.permission.READ_SYNC_SETTINGS",
    "android.permission.READ_SYNC_STATS",
    "android.permission.BIND_JOB_SERVICE",
    "com.android.launcher.permission.READ_SETTINGS",
    "com.android.launcher.permission.WRITE_SETTINGS",
    "net.oneplus.launcher.permission.READ_BACKUP",
    "net.oneplus.launcher.permission.WRITE_BACKUP",
)

/**
 * Component class-name fragments whose only job is telemetry, push, HeyTap cloud/account, AI
 * extract/writing/summary, cloud speech, questionnaire/feedback, or handing note data to assistant cards
 * and the device-migration plugin. Every marker was verified against the measured 17.1.0 component list
 * (55 activities, 2 aliases, 25 services, 22 receivers, 29 providers) and hits at least once; the
 * pre-audit markers that matched nothing here (dcc.provider.Track, statistics, com.opos., SlpConfig as a
 * class name, token.verify, heytap.htms/msp/mspsdk, cloudsyncability, CloudPushService, .ai./Aigc/
 * AiWriting/AiSummary/AiTranslate, cloudspeech/SpeechToText/.asr., .x5./smtt/.tbs. WebView downloaders,
 * amap.api) were removed rather than kept as decoration — DCC/DRS/statistics live in <queries> and dex,
 * not in declared components, and are cut there. Measured result: 26 components disabled, 18 providers
 * deleted, asserted exactly below.
 * Deliberately NOT matched: the editor/paint/widget/search/settings core, OCR (OcrConverterActivity may
 * work on picked images), touch-share, the seedling FileShareProvider (share path; the seedling upload
 * entry points are absent from this build — see REPORT.md), sell-mode and force-alert components.
 * The three card providers (seedling/seeding/smart-summary) are deleted on purpose: they are exported
 * note-data surfaces for the assistant, guarded only by a signature permission the clone neither holds
 * nor should answer to; assistant cards die, in-app notes and widgets do not.
 */
private val DISABLED_COMPONENT_MARKERS = listOf(
    // Telemetry / log / config providers (NearX track storage, epona, tingle, HeyTap log, SLP config).
    "nearx.track", "epona", "tingle", "heytap.log", "com.slp.library",
    // HeyTap cloud sync (both SyncNoteServive spellings are OPPO's) and its data provider.
    "heytap.cloudkit", "cloud.sync.note",
    // Account SDK login/receivers/init provider, both account stacks.
    "accountsdk", "opnearmesdk",
    // AI extract (cutout/enhance/super-text), AI-writer kit provider, big-model info, AI collect,
    // AI summary entry alias, speech entry (mic removed), camera keep-alive (no camera permission).
    "ai_extract", "aiwriter", "BigModelInfoActivity", "AICollectService",
    "SummaryTransparentActivity", "SpeechTransparentActivity", "CameraKeepAliveService",
    // Push, questionnaire, customer feedback.
    "note.opush", "questionnaire", "customer.feedback",
    // Assistant card providers exposing note data, migration/backup-restore plugin services,
    // DMP dictionary provider.
    "SmartSummaryCardProvider", "SeedlingCardProvider", "SeedingCardProvider",
    "migrate.backuprestore", "dmp.sdk",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET and unneeded permissions; disables telemetry/push/cloud/AI components.",
) {
    execute {
        var removedPermissions = 0
        var disabledComponents = 0
        var deletedProviders = 0
        var internetSeen = false
        document("AndroidManifest.xml").use { manifest ->
            for (element in manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23")) {
                val name = element.getAttribute("android:name")
                if (name == "android.permission.INTERNET") internetSeen = true
                // Every OPPO/HeyTap/OnePlus safe/cloud/mcs permission is signature-level trust the
                // re-signed clone cannot hold anyway; requesting them only documents intent. Drop them
                // all. The clone's own declared permission was renamed by ChangePackageNamePatch first
                // (org.ungoogled.colorosnotes.*) and no longer matches these prefixes, so it survives:
                // it guards its own receivers. Order matters — privacyPatch dependsOn the rename.
                val vendor = !name.startsWith("com.coloros.note.") &&
                    (name.startsWith("com.oplus.") || name.startsWith("com.oppo.") ||
                    name.startsWith("com.heytap.") || name.startsWith("com.coloros.") ||
                    name.startsWith("com.oneplus.") ||
                    name.startsWith("oplus.") || name.startsWith("oppo.") || name.startsWith("heytap.") ||
                    name.startsWith("com.asus.msa."))
                if (name in REMOVED_PERMISSIONS || vendor) {
                    element.parentNode.removeChild(element)
                    removedPermissions++
                }
            }

            val application = manifest.elements("application").single()
            application.setAttribute("android:usesCleartextTraffic", "false")
            // Measured: allowBackup is already "false" in stock; set it anyway so the clone's stance
            // does not depend on that staying true. Notes must not ride cloud auto-backup out.
            application.setAttribute("android:allowBackup", "false")

            // Never disable the launcher entry, whatever its class name contains.
            val launcherActivities = manifest.elements("activity").filter { activity ->
                val actions = activity.getElementsByTagName("action")
                val categories = activity.getElementsByTagName("category")
                (0 until actions.length).any {
                    (actions.item(it) as Element).getAttribute("android:name") == "android.intent.action.MAIN"
                } && (0 until categories.length).any {
                    (categories.item(it) as Element).getAttribute("android:name") == "android.intent.category.LAUNCHER"
                }
            }.map { it.getAttribute("android:name") }.toSet()

            // Disable, do not delete: code that resolves these components gets a disabled component
            // (refused/absent) instead of a missing-class crash. Providers are the exception — a disabled
            // provider makes ContentResolver throw IllegalArgumentException on query, so tracker/cloud
            // providers are deleted outright and their SDK call sites are cut in bytecode below.
            for (tag in listOf("service", "receiver", "activity", "activity-alias")) {
                for (element in manifest.elements(tag)) {
                    val name = element.getAttribute("android:name")
                    if (name in launcherActivities) continue
                    if (DISABLED_COMPONENT_MARKERS.any { it in name }) {
                        element.setAttribute("android:enabled", "false")
                        element.setAttribute("android:exported", "false")
                        disabledComponents++
                        log.info("Privacy: disabled $tag $name")
                    }
                }
            }
            for (provider in manifest.elements("provider").filter { it.parentNode == application }) {
                val name = provider.getAttribute("android:name")
                if (DISABLED_COMPONENT_MARKERS.any { it in name }) {
                    provider.parentNode.removeChild(provider)
                    deletedProviders++
                    log.info("Privacy: deleted provider $name")
                }
            }

            // Measured: no AccountAuthenticator/SyncAdapter service exists in this build (cloud sync is
            // CloudKit's own service, disabled above), so this loop must find nothing. It stays as a
            // loud guard: a build that grows one fails here instead of duplicating stock's accountType.
            var authOrSyncServices = 0
            for (service in manifest.elements("service")) {
                val actions = service.getElementsByTagName("action")
                val isAuthOrSync = (0 until actions.length).any {
                    (actions.item(it) as Element).getAttribute("android:name") in
                        setOf("android.accounts.AccountAuthenticator", "android.content.SyncAdapter")
                }
                if (isAuthOrSync) authOrSyncServices++
            }
            if (authOrSyncServices != 0) {
                throw PatchException("$authOrSyncServices authenticator/sync services found, expected 0 on 17.1.0")
            }

            // <queries> visibility declarations for the telemetry providers/services cut in bytecode
            // below. Measured on 17.1.0: 6 telemetry authority occurrences across 4 provider elements
            // (statistics provider x3, statistics support, DCC track, DRS track; one element also names
            // com.oplus.ocar.OCarEntryProvider, which is kept) and 4 telemetry/push packages. There is
            // no com.heytap.htms.BinderProvider authority and no com.oplus.utrace.agent package in this
            // build, unlike Calendar — they are not listed, so the counts stay exact. Visibility alone
            // moves no data, but with the hand-offs cut the clone has no reason to resolve these at all.
            val telemetryAuthorities = setOf(
                "com.oplus.statistics.provider",
                "com.oplus.statistics.support.provider",
                "com.oplus.dcc.provider.TrackContentProvider",
                "com.oplus.framework.network.drs.sdk.track",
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
                "com.heytap.htms", "com.heytap.mcs",
                "com.oplus.pantanal.ums", "com.oplus.framework.network.drs",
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
            if (removedAuthorities != 6) {
                throw PatchException("removed $removedAuthorities telemetry query authorities, expected 6")
            }
            if (removedQueryPackages != 4) {
                throw PatchException("removed $removedQueryPackages telemetry query packages, expected 4")
            }
        }
        log.info(
            "Privacy: $removedPermissions permissions removed, $disabledComponents components disabled, " +
                "$deletedProviders providers deleted",
        )
        // INTERNET must have been there to remove; if it was not, this is not the expected CN build.
        if (!internetSeen) throw PatchException("INTERNET permission not found — unexpected Notes build")
        // Measured on 17.1.0: 54 of 61 uses-permission elements removed, 26 components disabled,
        // 18 providers deleted. Exact counts are the wrong-build guard for the pinned version.
        if (removedPermissions != 53) {
            throw PatchException("removed $removedPermissions permissions, expected 53 on 17.1.0")
        }
        if (disabledComponents != 26 || deletedProviders != 18) {
            throw PatchException(
                "disabled $disabledComponents components and deleted $deletedProviders providers, " +
                    "expected 26 and 18 on 17.1.0",
            )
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
 * DRS OplusTrack (com.oplus.drs.statistics.*, 134 defined classes in this build). Every DRS agent funnels
 * into SimplerRouter.addTrackEvent (13 measured invoke sites), which dispatches to IRecorder
 * implementations: ContentProviderRecorder inserts into content://com.oplus.statistics.provider (plus
 * /support and content://com.oplus.framework.network.drs.sdk.track), ServiceRecorder starts a service.
 * Cutting SimplerRouter stops the funnel before any recorder runs; cutting ContentProviderRecorder as
 * well closes the provider hand-off even if called directly. Signatures are the Calendar-measured ones
 * for the same SDK; dropHandOff fails loudly if this build's differ.
 */
private fun BytecodePatchContext.dropDrsTrackEvents() {
    val params = "Landroid/content/Context;Ljava/lang/String;Lcom/oplus/drs/statistics/data/TrackEvent;"
    dropHandOff("Lcom/oplus/drs/statistics/record/SimplerRouter;", "addTrackEvent", params)
    dropHandOff("Lcom/oplus/drs/statistics/record/ContentProviderRecorder;", "addTrackEvent", params)
}

/**
 * com.heytap.statistics.NearMeStatistics is not in the APK — it is ColorOS framework code the app calls
 * directly, so there is no SDK method to cut. Measured on 17.1.0: exactly 4 call sites of onBaseEvent,
 * each invoke becomes a nop (void return, no move-result to fix up), the same call-site cut Calendar
 * uses. Any other count means the pinned build changed and the patch fails loudly instead of leaving a
 * live channel. (The account SDK's IStatistics.onBaseEvent is referenced but has 0 measured invoke
 * sites; its components are disabled in the manifest half.)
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
    if (callSiteClasses.size != 4) {
        throw PatchException("expected 4 NearMeStatistics.onBaseEvent call sites, found ${callSiteClasses.size}")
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
    if (replaced != 4) throw PatchException("replaced $replaced of 4 NearMeStatistics.onBaseEvent calls")
    log.info("Privacy: 4 NearMeStatistics.onBaseEvent calls removed")
}

/** Exact-1 void cut; fails loudly if the pinned build changed. */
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
    log.info("Privacy: $className.$methodName returns at once (cloud/account/push/AI init disabled)")
}

/** Exact-1 boolean gate forced false; fails loudly if the pinned build changed. */
private fun BytecodePatchContext.forceFalseExact(
    className: String,
    methodName: String,
    parameterTypes: String,
) {
    val matches = mutableClassDefByOrNull(className)?.methods?.filter {
        it.name == methodName && it.returnType == "Z" &&
            it.parameterTypes.joinToString("") == parameterTypes
    } ?: throw PatchException("$className not found for $methodName cut")
    if (matches.size != 1) {
        throw PatchException("expected 1 $className.$methodName($parameterTypes)Z, found ${matches.size}")
    }
    val method = matches.single()
    if (method.implementation == null) {
        throw PatchException("$className.$methodName has no implementation")
    }
    method.addInstructions(0, "const/4 v0, 0x0\nreturn v0")
    log.info("Privacy: $className.$methodName forced false (cloud AI gate closed)")
}

/**
 * Cloud/account/push/AI init cuts (BOS 1.0.41 candidate1).
 * Device evidence 2026-12-24 23:06:52-23:07:11: six clone process starts;
 * NoteListFragment is reached, sync-close succeeds, DB counts are 0, then the
 * process restarts 1.8-4.8 s later. The CloudKit judgeOCloudState
 * SecurityException (missing INTERNET) is logged and wrapped, so it is
 * exonerated as the direct fatal; the fatal sits in async init racing after
 * sync-close. This patch previously removed INTERNET/permissions/components
 * but left every cloud SDK init entry point live, so they still initialize
 * each launch without their components, permissions or signature trust.
 * All six cuts are removed-feature machinery in a no-INTERNET clone; local
 * notes/folders/search/reminders (AlarmUtils)/share/widgets/paint do not use
 * them. Deliberately NOT cut in candidate1: closeCloudSync hygiene (completes
 * successfully), TodoProviderHelper (status -1 early return), DMP search init,
 * OplusTrack.init/ShareSDK/paint migration/card refresh — the unique
 * candidate diagnostics log decides if any of those is next.
 */
private fun BytecodePatchContext.dropCloudAccountPushAiInits() {
    // 1. Prime suspect: unguarded plain Thread -> initSync (GlobalScope),
    //    initAccount (AcAccountManager.init), initPush (HeytapPushManager.init)
    //    with components/permissions/queries stripped; a throw in the raw
    //    thread/GlobalScope kills the process shortly after sync-close.
    //    Caveat: the account SDK deferred never completes, so account/cloud UI
    //    entries (already dead features) may hang if opened; the device
    //    checklist must not tap them and must report if they stay visible.
    dropExactVoid("Lcom/nearme/note/MyApplication;", "ensureNetworkSdksInitialized", "")
    // 2. CloudKit judge entry: report the same failure state the device log
    //    already reaches (onError) instead of running the judge IPC, so the
    //    guide UI settles identically. Interface asserted exactly below.
    dropCloudKitJudgeEntry()
    // 3. Unguarded lifecycleScope OPush register/bind. Local note reminders
    //    are AlarmUtils and are kept.
    dropExactVoid("Lcom/nearme/note/main/MainActivity;", "registerPushIfNeeded", "")
    // 4. Legacy cloud sync raw Thread (ocloud authorities, stripped
    //    permissions). Only this method returns; the surrounding callback is
    //    untouched so AlarmUtils.init still runs for reminders.
    dropExactVoid("Lcom/nearme/note/MyApplication;", "initSyncManager", "")
    // 5. Tangram cloud-config fetch; tingle provider is deleted and there is
    //    no INTERNET, so the fetch can only fail or binder-hand-off.
    dropExactVoid("Lcom/nearme/note/util/CloudControlUtil;", "handleCloudControl", "")
    // 6. AI Ask: stop the DMP binder support check on every list open and
    //    close the live cloud gate (device log: isAiAskSupportCloud:true).
    //    Local search is a separate path and is regression-checked on device.
    dropExactVoid(
        "Lcom/nearme/note/main/note/NoteListViewModel;",
        "initAiAskIsSupport",
        "",
    )
    forceFalseExact(
        "Lcom/nearme/note/main/note/NoteListViewModel;",
        "isAiAskSupportWithCloud",
        "Z",
    )
}

/**
 * com.oplus.cloudkit.n.b(w) is the static CloudKit judge entry; w is the
 * callback interface (onStart/onSuccess/onError(I), measured on 17.1.0).
 * Prepending onError(2) + return mimics the observed failure state without
 * running the judge IPC. Both the entry method and the callback interface
 * method assert exactly one match on the pinned build.
 */
private fun BytecodePatchContext.dropCloudKitJudgeEntry() {
    val callback = mutableClassDefByOrNull("Lcom/oplus/cloudkit/w;")?.methods?.filter {
        it.name == "onError" && it.returnType == "V" &&
            it.parameterTypes.joinToString("") == "I"
    } ?: throw PatchException("Lcom/oplus/cloudkit/w; not found for CloudKit judge cut")
    if (callback.size != 1) {
        throw PatchException("expected 1 Lcom/oplus/cloudkit/w;->onError(I)V, found ${callback.size}")
    }
    val matches = mutableClassDefByOrNull("Lcom/oplus/cloudkit/n;")?.methods?.filter {
        it.name == "b" && it.returnType == "V" &&
            it.parameterTypes.joinToString("") == "Lcom/oplus/cloudkit/w;"
    } ?: throw PatchException("Lcom/oplus/cloudkit/n; not found for CloudKit judge cut")
    if (matches.size != 1) {
        throw PatchException(
            "expected 1 Lcom/oplus/cloudkit/n;->b(Lcom/oplus/cloudkit/w;)V, found ${matches.size}",
        )
    }
    val method = matches.single()
    if (method.implementation == null) {
        throw PatchException("Lcom/oplus/cloudkit/n;->b has no implementation")
    }
    method.addInstructions(
        0,
        """
        const/4 v0, 0x2
        invoke-interface {p0, v0}, Lcom/oplus/cloudkit/w;->onError(I)V
        return-void
        """.trimIndent(),
    )
    log.info("Privacy: CloudKit judge entry reports onError(2) at once (cloud judge IPC disabled)")
}

/**
 * No trackers, no cloud: INTERNET and cleartext gone, mic/contacts/location/all-packages/account gone,
 * NearX/HeyTap push/cloud/account/AI-extract/summary/speech/questionnaire components disabled or deleted,
 * assistant-card and migration providers deleted, auto-backup off, and every measured binder hand-off to
 * OPPO's statistics providers/services returns at once or is removed at the call site.
 * This build bundles BOTH OplusTrack generations, unlike Calendar (DRS only) and Recorder (DRS only):
 * the older com.oplus.statistics.* stack is present with 89 defined classes and
 * ProxyRecorder.addTrackEvent has 13 measured invoke sites, so the fork's dropOplusTrackEvents() cut
 * (ProxyRecorder.addTrackEvent(Context, com.oplus.statistics.data.TrackEvent) returns at once) is
 * correct here and kept — with the DRS and NearMeStatistics cuts added, which the pre-audit version
 * missed. Seedling StatisticsTrackUtil.uploadBusinessTrack/uploadTechTrack, which Calendar cuts, have
 * no method references at all in this build (pantanal/seedling classes exist, the upload entry points do
 * not), so no cut is invented for them; the pantanal.ums <queries> package is removed above and the
 * residual ums content-authority strings are noted in REPORT.md. NearX track uploads over the network
 * and dies with INTERNET; its storage providers are deleted above.
 * What dies with it, by design: HeyTap cloud sync + push + account login, AI extract/writing/summary,
 * cloud speech-to-text, voice-note recording, assistant cards, migration-plugin backup, questionnaire/
 * feedback, template/font downloads. Core local notes, folders, checklists, attachments via picker,
 * reminders, export and (subject to the locked-notes audit in REPORT.md) locked notes need none of it.
 * Risk kept visible: SDK init code paths that assume their provider exists may throw on first launch;
 * that is the first thing device testing must check (see REPORT.md rollback).
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET, no telemetry/push/cloud/AI components, no mic/contacts/location permissions. ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it). Cloud/account/push/AI-Ask SDK inits disabled (they initialized every launch without their components/permissions and the clone died seconds after the note list opened).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_NOTES_CN)
    // The measured counts in both halves assume the rename ran first (53 permissions with the clone's
    // own renamed permission surviving the vendor sweep; 29 providers before 18 are deleted here).
    dependsOn(changePackageNamePatch, manifestPrivacyPatch)

    execute {
        dropCloudAccountPushAiInits()
        dropOplusTrackEvents()
        dropDrsTrackEvents()
        dropNearMeStatisticsCalls()
    }
}
