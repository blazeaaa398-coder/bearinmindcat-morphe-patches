package org.ungoogled.patches.colorosrecorder.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.ungoogled.patches.colorosrecorder.ColorOsRecorderCnConstants.COMPATIBILITY_COLOROS_RECORDER_CN
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSRecorderCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Kept on purpose — the recorder's actual job, all measured present on 17.10.2: RECORD_AUDIO +
 * MODIFY_AUDIO_SETTINGS (mic), FOREGROUND_SERVICE / FOREGROUND_SERVICE_MICROPHONE /
 * FOREGROUND_SERVICE_MEDIA_PLAYBACK + POST_NOTIFICATIONS + POST_PROMOTED_NOTIFICATIONS + WAKE_LOCK
 * (background recording with its notification, playback), READ_MEDIA_AUDIO (existing recordings via
 * MediaStore, incl. ones stock made; declared twice in stock, both elements kept), SCHEDULE_EXACT_ALARM
 * (scheduled recordings), VIBRATE, and the clone's own renamed dynamic-receiver permission.
 * Measured absences against the pre-audit design: no BLUETOOTH_CONNECT (only legacy BLUETOOTH/
 * BLUETOOTH_ADMIN, removed below — Bluetooth mic routing therefore depends on MODIFY_AUDIO_SETTINGS and
 * the system audio policy, a device-test check) and no RECEIVE_BOOT_COMPLETED. Both stay in this set as
 * decision guards; they match nothing on the audited build.
 * NOT kept, by decision: call-recording permissions. Measured: this build declares none of
 * READ_PHONE_STATE/READ_CALL_LOG/PROCESS_OUTGOING_CALLS/ANSWER_PHONE_CALLS/CAPTURE_AUDIO_OUTPUT at all.
 * Call recording is a signature-privileged dialer feature; the re-signed clone cannot promise it, so it
 * does not pretend to — stock stays installed for that, and the call-record sync/receiver components are
 * disabled below.
 */
private val KEPT_PERMISSIONS = setOf(
    "android.permission.RECORD_AUDIO",
    "android.permission.MODIFY_AUDIO_SETTINGS",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.POST_PROMOTED_NOTIFICATIONS",
    "android.permission.WAKE_LOCK",
    "android.permission.VIBRATE",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.RECEIVE_BOOT_COMPLETED",
    "android.permission.SCHEDULE_EXACT_ALARM",
)

/**
 * Removing INTERNET is the load-bearing change: without it no bundled SDK can upload recordings,
 * transcripts or telemetry itself, and cloud transcription / AI summary / translation / backup have no
 * transport. The channels INTERNET removal does not close on a ColorOS phone are binder IPC to OPPO's
 * statistics providers/services; the bytecode cuts below close every measured one. This build bundles
 * only the newer DRS OplusTrack (com.oplus.drs.statistics.*, 44 defined classes): the older
 * com.oplus.statistics.record.ProxyRecorder the launcher ports cut does not exist here (1 defined class
 * under com/oplus/statistics/, no ProxyRecorder reference), so the pre-audit dropOplusTrackEvents() call
 * would have failed on this APK and is replaced by the Calendar-style DRS + NearMeStatistics cuts.
 * Measured on 17.10.2: 57 uses-permission elements (55 unique; READ_MEDIA_AUDIO and
 * heytap.permission.cloud.ACCESS_CLOUD are each declared twice), 44 removed, 13 kept. Present and
 * removed beyond the original list: FOREGROUND_SERVICE_DATA_SYNC (cloud-sync foreground service; mic and
 * media-playback types stay), READ_MEDIA_VISUAL_USER_SELECTED, legacy BLUETOOTH/BLUETOOTH_ADMIN.
 * Contacts and location go too — a voice recorder needs neither; measured: neither is declared, so
 * recordings were never stamped from this manifest. Legacy external-storage permissions go as well:
 * MediaStore (READ_MEDIA_AUDIO) is the supported path to existing files. Caveat recorded in REPORT.md:
 * MediaStore rows owned by stock may refuse rename/trim/delete from the clone without a user-consent
 * write request — playback/list/share still work. Entries absent from the audited manifest are decision
 * guards only; the exact removed count asserted below is the measured one.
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
    "android.permission.ACCESS_MEDIA_LOCATION",
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.READ_CONTACTS",
    "android.permission.WRITE_CONTACTS",
    "android.permission.GET_ACCOUNTS",
    "android.permission.MANAGE_ACCOUNTS",
    "android.permission.USE_CREDENTIALS",
    "android.permission.READ_PHONE_STATE",
    "android.permission.READ_PHONE_NUMBERS",
    "android.permission.READ_CALL_LOG",
    "android.permission.PROCESS_OUTGOING_CALLS",
    "android.permission.ANSWER_PHONE_CALLS",
    "android.permission.CAPTURE_AUDIO_OUTPUT",
    "android.permission.MANAGE_OWN_CALLS",
    "android.permission.CALL_PHONE",
    "android.permission.CAMERA",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.WRITE_SETTINGS",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.BODY_SENSORS",
    "android.permission.ACTIVITY_RECOGNITION",
    "android.permission.NEARBY_WIFI_DEVICES",
    "android.permission.BLUETOOTH",
    "android.permission.BLUETOOTH_ADMIN",
    "android.permission.BLUETOOTH_SCAN",
    "android.permission.BLUETOOTH_ADVERTISE",
    "android.permission.NFC",
    "android.permission.SEND_SMS",
    "android.permission.READ_SMS",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.MANAGE_USERS",
    "android.permission.INTERACT_ACROSS_USERS",
    "android.permission.STATUS_BAR",
    "android.permission.BROADCAST_CLOSE_SYSTEM_DIALOGS",
    "android.permission.UPDATE_APP_OPS_STATS",
    "android.permission.DISABLE_KEYGUARD",
    "android.permission.TURN_SCREEN_ON",
)

/**
 * Component class-name fragments whose only job is telemetry, push, HeyTap cloud/account, cloud-AI
 * (transcription / AI summary / link share), questionnaire/feedback, or handing recordings to assistant
 * cards, AI commands, DMP search indexing and the backup/restore plugin. Every marker was verified
 * against the measured 17.10.2 component list (26 activities, 3 aliases, 17 services, 10 receivers,
 * 26 providers) and hits at least once; the pre-audit markers that matched nothing here
 * (dcc.provider.Track, statistics, heytap.htms/msp/mspsdk, cloudsyncability, com.opos., token.verify,
 * .transcription./Transcription/SpeechToText/speechcloud/VoiceCloud, AiSummary/AiNote/CloudTranslate/
 * CloudBackup/AiCloud spellings, amap.api, .ads./AdService/AdActivity) were removed rather than kept as
 * decoration — the real cloud-AI components are named convertservice, summary and cloudkit in this build,
 * and DCC/DRS/statistics live in <queries> and dex, cut there. Measured result: 24 components disabled,
 * 16 providers deleted, asserted exactly below.
 * Deliberately NOT matched: RecorderService, PlaybackService, RecordStateService/Provider, BrowseFile,
 * EditRecordActivity, the recorder's own RecorderProvider and FileProvider, small-card/dragonfly widget
 * providers, the seedling FileShareProvider (share path; seedling upload entry points are absent from
 * this build — see REPORT.md), sell-mode and the encrypt-box receiver. The seedling card provider and
 * AI-commands provider are deleted on purpose: exported recording-data surfaces for the assistant,
 * guarded only by a signature permission the clone neither holds nor should answer to.
 * convertservice (NewConvertTextService/AutoGeneratedTextJobService) is the transcription path: disabling
 * it cuts cloud transcription, and if any part of it was on-device conversion that dies too — stated
 * plainly rather than promised either way. StartRecordFromAiActivity is disabled so the assistant cannot
 * start the mic in the clone; recording from the clone's own UI is untouched.
 */
private val DISABLED_COMPONENT_MARKERS = listOf(
    // Telemetry / log / config providers (NearX track storage, both epona, tingle, HeyTap log, SLP).
    "nearx.track", "epona", "tingle", "heytap.log", "com.slp.library",
    // HeyTap/Recorder cloud sync + push (sync settings, cloud permission, CloudSyncService,
    // CloudPushService, sync-retry receiver, cloud data provider) and account receivers.
    "cloudkit", "accountsdk",
    // Cloud-AI: AI summary (service, source provider, duration-warning UI), transcription/convert,
    // NS cloud plugin, link sharing, big-model info, AI-commands provider, assistant record entry.
    "summary", "convertservice", "plugin.ns.cloud", "oplusns", "LinkShare",
    "LargeModelInfoActivity", "aicommands", "StartRecordFromAiActivity",
    // Questionnaire, customer feedback.
    "questionnaire", "customer.feedback",
    // Call-recording sync/receiver (not promised in the clone), backup/restore plugin,
    // DMP search-center provider/receiver, seedling card provider.
    "SyncCallRecordService", "CallRecordingReceiver", "RecorderBRPluginService",
    "SearchCenterProvider", "CenterDmpPackageReceiver", "RecordSeedlingCardWidgetProvider",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET/cloud-AI/contacts/location permissions; disables telemetry/push/cloud components. Keeps mic, foreground recording service, notifications, MediaStore audio.",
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
                if (name in KEPT_PERMISSIONS) continue
                // Every OPPO/HeyTap/Oplus vendor permission is signature-level trust the re-signed
                // clone cannot hold anyway; requesting them only documents intent. Drop them all,
                // except the app's own declared permission (renamed by ChangePackageNamePatch first,
                // so it no longer matches these prefixes) which guards its own receivers. Order
                // matters — privacyPatch dependsOn the rename.
                val vendor = !name.startsWith("com.coloros.soundrecorder.") &&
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
            // Measured: allowBackup is already "false" in stock (requestLegacyExternalStorage is true
            // and stays — it is inert without the legacy storage permissions removed above). No cloud
            // backup of app data either way: recordings/file tags stay on the phone. Files themselves
            // live in shared storage/MediaStore and are unaffected.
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
            // (refused/absent) instead of a missing-class crash. Providers are the exception — a
            // disabled provider makes ContentResolver throw on query, so tracker/cloud providers are
            // deleted outright. Two provider kinds are never touched: a documents provider (SAF entry
            // point, guarded by MANAGE_DOCUMENTS; none is declared in this build) and FileProvider
            // (share/open-with; androidx.core.content.FileProvider here, matched by no marker anyway).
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
                val actions = provider.getElementsByTagName("action")
                val isDocumentsProvider = (0 until actions.length).any {
                    (actions.item(it) as Element).getAttribute("android:name") ==
                        "android.content.action.DOCUMENTS_PROVIDER"
                } || provider.getAttribute("android:permission") == "android.permission.MANAGE_DOCUMENTS"
                // Exact class only: a blanket *FileProvider exemption would also spare
                // com.heytap.log.kit.file.LogFileProvider (HeyTap log surface, measured
                // present) — that one must be deleted like the other log providers.
                val isFileProvider = name == "androidx.core.content.FileProvider"
                if (isDocumentsProvider || isFileProvider) continue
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
                throw PatchException("$authOrSyncServices authenticator/sync services found, expected 0 on 17.10.2")
            }

            // <queries> visibility declarations for the telemetry providers/services cut in bytecode
            // below. Measured on 17.10.2: 5 telemetry authority occurrences across 3 provider elements
            // (DRS track + statistics provider + statistics support in one element, DCC track,
            // statistics provider alone) and 5 telemetry/push packages. There is no
            // com.heytap.htms.BinderProvider authority in this build, unlike Calendar — it is not
            // listed, so the counts stay exact. Visibility alone moves no data, but with the
            // hand-offs cut the clone has no reason to resolve these packages at all.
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
                "com.heytap.htms", "com.heytap.mcs", "com.oplus.pantanal.ums",
                "com.oplus.framework.network.drs", "com.oplus.utrace.agent",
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
                throw PatchException("removed $removedAuthorities telemetry query authorities, expected 5")
            }
            if (removedQueryPackages != 5) {
                throw PatchException("removed $removedQueryPackages telemetry query packages, expected 5")
            }
        }
        log.info(
            "Privacy: $removedPermissions permissions removed, $disabledComponents components disabled, " +
                "$deletedProviders providers deleted",
        )
        if (!internetSeen) throw PatchException("INTERNET permission not found — unexpected Recorder build")
        // Measured on 17.10.2: 44 of 57 uses-permission elements removed, 24 components disabled,
        // 16 providers deleted. Exact counts are the wrong-build guard for the pinned version.
        if (removedPermissions != 43) {
            throw PatchException("removed $removedPermissions permissions, expected 43 on 17.10.2")
        }
        if (disabledComponents != 24 || deletedProviders != 16) {
            throw PatchException(
                "disabled $disabledComponents components and deleted $deletedProviders providers, " +
                    "expected 24 and 16 on 17.10.2",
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
 * DRS OplusTrack (com.oplus.drs.statistics.*), the only statistics SDK generation this build bundles.
 * Every DRS agent funnels into SimplerRouter.addTrackEvent (13 measured invoke sites), which dispatches
 * to IRecorder implementations: ContentProviderRecorder inserts into
 * content://com.oplus.statistics.provider (plus /support and
 * content://com.oplus.framework.network.drs.sdk.track). Cutting SimplerRouter stops the funnel before
 * any recorder runs; cutting ContentProviderRecorder as well closes the provider hand-off even if called
 * directly. Signatures are the Calendar-measured ones for the same SDK; dropHandOff fails loudly if this
 * build's differ. One obfuscated class (Lfd3;) also references an addTrackEvent method — if it is a
 * further IRecorder implementation it sits behind the SimplerRouter funnel; if it is called directly,
 * that residual is noted in REPORT.md rather than guessed at here.
 */
private fun BytecodePatchContext.dropDrsTrackEvents() {
    val params = "Landroid/content/Context;Ljava/lang/String;Lcom/oplus/drs/statistics/data/TrackEvent;"
    dropHandOff("Lcom/oplus/drs/statistics/record/SimplerRouter;", "addTrackEvent", params)
    dropHandOff("Lcom/oplus/drs/statistics/record/ContentProviderRecorder;", "addTrackEvent", params)
}

/**
 * com.heytap.statistics.NearMeStatistics is not in the APK — it is ColorOS framework code the app calls
 * directly, so there is no SDK method to cut. Measured on 17.10.2: exactly 4 call sites of onBaseEvent,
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

/**
 * No INTERNET, no cloud transcription/AI summary/translation/backup, no trackers, no contacts/location.
 * Kept: microphone, foreground-service background recording + notification, playback/list/rename/trim/
 * share of local files, existing recordings via MediaStore. Dies by design: every cloud-AI button
 * (tapping one may do nothing or error — it has no network and its components are disabled), HeyTap
 * account sync, link sharing, assistant-started recording. Call recording is NOT promised: it needs
 * signature privileges the clone does not have and this build declares no call permissions anyway; stock
 * remains the call recorder. Seedling StatisticsTrackUtil.uploadBusinessTrack/uploadTechTrack, which
 * Calendar cuts, have no method references at all in this build (pantanal/seedling classes exist, the
 * upload entry points do not), so no cut is invented for them; the pantanal.ums and utrace.agent
 * <queries> packages are removed above and the residual ums content-authority strings are noted in
 * REPORT.md. NearX track uploads over the network and dies with INTERNET; its storage providers are
 * deleted above. Risk kept visible: SDK init paths that assume a deleted provider exists may throw on
 * first launch — first device test checks exactly that (see REPORT.md rollback: uninstall clone, stock
 * untouched).
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET or cloud AI, no telemetry/push/ads, no contacts/location. Mic and background recording kept. ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_RECORDER_CN)
    // The measured counts in both halves assume the rename ran first (43 permissions with the clone's
    // own renamed permission surviving the vendor sweep; 26 providers before 16 are deleted here).
    dependsOn(changePackageNamePatch, manifestPrivacyPatch)

    execute {
        dropDrsTrackEvents()
        dropNearMeStatisticsCalls()
    }
}
