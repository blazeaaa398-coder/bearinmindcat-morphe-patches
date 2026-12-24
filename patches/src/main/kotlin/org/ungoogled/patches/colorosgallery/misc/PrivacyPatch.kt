package org.ungoogled.patches.colorosgallery.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import org.ungoogled.patches.colorosgallery.ColorOsGalleryCnConstants.COMPATIBILITY_COLOROS_GALLERY_CN
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSGalleryCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Permissions a local gallery does not need, measured against 17.31.8 [CN]: the manifest requests
 * 87 uses-permissions. Removing INTERNET is the load-bearing change: without it no bundled SDK
 * (HeyTap cloud albums, AI retouch/search, face/people cloud sync, ads, template downloads — the
 * dex names cloudkit-api-cn, ai-repair.ocloud, album-idcard and videoclip hosts) can exfiltrate
 * or fetch anything itself. The channels INTERNET removal does not close on a ColorOS phone are
 * binder/content hand-offs to OPPO's statistics providers/services, which upload on the app's
 * behalf; the bytecode cuts below close every measured one (DRS funnel + provider recorder,
 * 4 framework NearMeStatistics call sites), and the <queries> telemetry visibility is removed.
 *
 * Kept, deliberately — the core of the app: READ_MEDIA_IMAGES + READ_MEDIA_VIDEO +
 * READ_MEDIA_VISUAL_USER_SELECTED (the shared MediaStore library, with grant/partial-access
 * choice at first launch), SET_WALLPAPER, VIBRATE, WAKE_LOCK, FOREGROUND_SERVICE +
 * FOREGROUND_SERVICE_DATA_SYNC, POST_NOTIFICATIONS, and the clone's own renamed declared
 * permissions (they guard its own providers/receivers; see the declared-name protection in the
 * manifest patch). MediaStore write consent needs NO permission: trash/delete/move/edit-save go
 * through createTrashRequest/createDeleteRequest/createWriteRequest dialogs.
 *
 * MANAGE_EXTERNAL_STORAGE is KEPT (user choice, variant A stock behaviour, 2026-12-24):
 * keeping the declaration lets Settings grant All-files access, which restores stock
 * delete/edit/move without per-operation consent dialogs; the user grants it manually, and
 * with INTERNET removed the broad local access cannot exfiltrate. (The guide-screen loop
 * seen on device was NOT this declaration: it was the type-0 base-permission gate requiring
 * ACCESS_MEDIA_LOCATION, which this patch removes — see neutralizeMediaLocationGate below.
 * The type-1 All-files guide is a separate screen reached only after the base gate passes.)
 * MANAGE_MEDIA is NOT requested by this build at all (0 hits) — it stays in the removed set
 * as a guard, and the exact removed-count assertion will fail loudly if a same-version
 * variant carries it, forcing a re-audit rather than a silent change of behaviour.
 * Also removed with a visible cost: ACCESS_MEDIA_LOCATION + location set (EXIF GPS stripped,
 * map/location grouping dies — MapActivity is disabled below), READ_MEDIA_AUDIO (audio files
 * vanish from the library; video sound still plays), RECORD_AUDIO, READ_CONTACTS (share-by-
 * contact / people naming die), READ_CALENDAR, legacy READ/WRITE_EXTERNAL_STORAGE (scoped
 * storage + MediaStore cover ColorOS 17; READ_EXTERNAL_STORAGE is maxSdk 32 anyway),
 * WRITE_MEDIA_STORAGE / WRITE_SECURE_SETTINGS / READ_FRAME_BUFFER / GET_APP_OPS_STATS and the
 * other signature-level requests a re-signed clone could never hold.
 * Zero-hit entries from the prepared (unmeasured) list were dropped, not kept as decoration:
 * CAMERA, QUERY_ALL_PACKAGES, SMS/call-log/phone, GET_ACCOUNTS/MANAGE_ACCOUNTS/USE_CREDENTIALS,
 * Bluetooth admin/scan, sync-settings, RECEIVE_BOOT_COMPLETED and friends are simply not
 * requested by this build. USE_BIOMETRIC/USE_FINGERPRINT and FOREGROUND_SERVICE_MEDIA_PLAYBACK
 * are likewise absent, so nothing here keeps or removes them; private-album unlock must go
 * through the ColorOS privacy service / device credential, which device testing has to prove.
 *
 * Every remaining OPPO/HeyTap/Oplus vendor uses-permission is removed by the prefix sweep in the
 * manifest patch (42 of the removed): signature-level trust the re-signed clone cannot hold
 * anyway. 87 requested − 72 removed = 15 kept (ACCESS_NETWORK_STATE and
 * MANAGE_EXTERNAL_STORAGE kept deliberately, plus media/core and the clone's own renamed
 * declared permissions).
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
    "android.permission.CHANGE_WIFI_MULTICAST_STATE",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_MEDIA_LOCATION",
    "android.permission.RECORD_AUDIO",
    "android.permission.READ_CONTACTS",
    "android.permission.READ_CALENDAR",
    "android.permission.READ_BASIC_PHONE_STATE",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.SYSTEM_OVERLAY_WINDOW",
    "android.permission.WRITE_SETTINGS",
    "android.permission.WRITE_SECURE_SETTINGS",
    "android.permission.READ_FRAME_BUFFER",
    "android.permission.GET_APP_OPS_STATS",
    "android.permission.KILL_BACKGROUND_PROCESSES",
    "android.permission.POST_PROMOTED_NOTIFICATIONS",
    "android.permission.SCHEDULE_EXACT_ALARM",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.WRITE_MEDIA_STORAGE",
    // Absent in the measured build (see doc above); guard entry, contributes 0 to the count.
    "android.permission.MANAGE_MEDIA",
    "android.permission.NFC",
    "android.permission.BLUETOOTH",
    "android.permission.BLUETOOTH_CONNECT",
    "android.permission.NEARBY_WIFI_DEVICES",
    "com.oplusos.providers.sticker.permission.READ_DB",
    "com.oplusos.providers.sticker.permission.READ_FILE",
    "mediatek.permission.ACCESS_APU_SYS",
)

/**
 * Component class-name fragments measured against the 17.31.8 [CN] manifest (64 activities,
 * 10 aliases, 24 services, 16 receivers, 39 providers). Every fragment hits at least one real
 * component and the union is exact: 45 components disabled (15 activities, 1 alias, 17 services,
 * 12 receivers) and 17 providers deleted, asserted below. The prepared marker list was mostly
 * zero-hit on this build (dcc.provider.Track, statistics, heytap.htms/msp/mspsdk, cloudsyncability,
 * CloudPushService, .face./FaceDetect/FaceRecogn, .people./PeopleAlbum, .ai./Aigc/AiErase/
 * MagicErase/AiEnhance/AiSearch/SmartSearch, pictorial/magazine, amap.api, com.opos., SlpConfig,
 * token.verify — none of those names exist here; face/people/AI features live inside the editor
 * and scan code, not in separately-named components, and the map is Baidu, not AMap). What does
 * exist and is cut: HeyTap cloudkit sync, ocloudsync/cloudsyncpage cloud-album UI, shared album,
 * NAS backup switch, cloud-media photopicker provider, account SDK receivers, push, DLNA cast,
 * phone-clone backup/restore plugins, AI-retouch seedling card, live-sticker AI matting,
 * AppFunctions (assistant) services, remote player/cache, pay SDK, questionnaire/feedback,
 * NearX track providers, HeyTap log providers, Epona/Tingle IPC providers, DMP analyzer
 * provider and the seedling file-share provider.
 * Deliberately NOT cut: the photo/video editor activities (in-APK, see REPORT — they lose
 * INTERNET with everything else), collage, search, widget providers, the internal database
 * providers (gallery/cloud/config/cache/watermark — exported=false local DBs; deleting them
 * would break internal queries for no privacy gain), CryptoKit init (private-album crypto),
 * pantaconnect SdkInitProvider, and the scan services (GalleryScanService /
 * LifeStoryManualScanService + AlarmReceiver): their names do not prove face/people indexing
 * vs plain MediaStore album scanning, disabling them could gut albums/search, and without
 * INTERNET any indexing stays on-device. That residual is flagged for device testing.
 * There is no AccountAuthenticator/SyncAdapter service in this build (0 hits), so the prepared
 * authenticator-disabling loop is gone; cloud sync here is CloudSyncService + ocloudsync.
 */
private val DISABLED_COMPONENT_MARKERS = listOf(
    // Cloud albums / sync / account / push.
    "cloudsyncpage", "ocloudsync", "basecloudability", "heytap.cloudkit", "SharedAlbumMainActivity",
    "GalleryCloudMediaProvider", "NasBackupSwitchProvider", "framework.push",
    "framework.abilities.account.AccountManager", "oplus.accountsdk",
    // Telemetry / log / IPC / analyzer providers.
    "nearx.track", "heytap.log", "epona", "tingle", "dmp.sdk.analyzer",
    "pantanal.seedling.file.provider.FileShareProvider",
    // AI surfaces with their own components.
    "AiRetouchSeedlingCardProvider", "EditorSeedlingBringToFront", "LiveStickerBgMatting", "appfunctions",
    // Network-adjacent features: cast, external-device download/fluid cloud, remote player, web content.
    "dlna", "ExternalDownloadForegroundService", "ExternalDeviceFluidCloud", "tblplayer",
    "business_lib.ui.activity.CommonWebActivity",
    // Map/location grouping (EXIF GPS permission is removed above).
    "mappage.MapActivity",
    // Phone-clone backup/restore plugins, gallery sync, keep-alive scheduler, sell mode.
    "phoneclonepage", "SyncGallery3dService", "standard_lib.scheduler.KeepAliveService",
    "SellModeBroadcastReceiver",
    // Pay, questionnaire, feedback, third-party music callback.
    "pay.opensdk", "AtlasPayFileProvider", "questionnaire", "customer.feedback", "QQMusicCallback",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET and unneeded permissions; disables telemetry/push/cloud/AI components.",
) {
    execute {
        var removedPermissions = 0
        var disabledComponents = 0
        var deletedProviders = 0
        var internetSeen = false
        var mediaPermissionsKept = 0
        document("AndroidManifest.xml").use { manifest ->
            // The clone's own declared permissions (renamed by ChangePackageNamePatch, which must be
            // applied first) guard its own providers/receivers and are never removed, whatever prefix
            // the chosen clone package happens to start with.
            val declaredOwn = manifest.elements("permission")
                .map { it.getAttribute("android:name") }.toSet()
            for (element in manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23")) {
                val name = element.getAttribute("android:name")
                if (name == "android.permission.INTERNET") internetSeen = true
                if (name in setOf(
                        "android.permission.READ_MEDIA_IMAGES",
                        "android.permission.READ_MEDIA_VIDEO",
                        "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
                    )
                ) mediaPermissionsKept++
                if (name in declaredOwn) continue
                // Every OPPO/HeyTap/Oplus vendor permission is signature-level trust the re-signed
                // clone cannot hold anyway; requesting them only documents intent. Drop them all.
                val vendor = name.startsWith("com.oplus.") || name.startsWith("com.oppo.") ||
                    name.startsWith("com.heytap.") || name.startsWith("com.coloros.") ||
                    name.startsWith("oplus.") || name.startsWith("oppo.") || name.startsWith("heytap.") ||
                    name.startsWith("com.asus.msa.")
                if (name in REMOVED_PERMISSIONS || vendor) {
                    element.parentNode.removeChild(element)
                    removedPermissions++
                }
            }

            val application = manifest.elements("application").single()
            application.setAttribute("android:usesCleartextTraffic", "false")
            // Already false in the measured build; set explicitly so it stays that way. Gallery
            // metadata/private-album data must not ride cloud auto-backup out of the clone.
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
            // disabled provider makes ContentResolver throw IllegalArgumentException on query, so
            // tracker/cloud providers are deleted outright and their hand-offs are cut in bytecode
            // below. The app's own media/file/database/widget providers match no marker and stay.
            for (tag in listOf("activity", "activity-alias", "service", "receiver")) {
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

            // Measured: GalleryOpenProvider (com.oppo.gallery3d.open.provider) and SmartOpenProvider
            // (com.open.gallery.smart.provider) are exported with NO permission guard — any app that
            // knows the (renamed) authority could query album data from the clone. They are external-
            // openability surfaces for other OPPO apps; the standalone clone does not need them
            // exported, and same-UID internal use is unaffected by exported=false. The other exported
            // providers that remain are guarded by vendor/own signature permissions (reported as a
            // residual system-integration surface, not silently broken here).
            var unexportedProviders = 0
            for (provider in manifest.elements("provider").filter { it.parentNode == application }) {
                val name = provider.getAttribute("android:name")
                if (name in setOf(
                        "com.oplus.gallery.openabilitypage.GalleryOpenProvider",
                        "com.oplus.gallery.openabilitypage.SmartOpenProvider",
                    )
                ) {
                    provider.setAttribute("android:exported", "false")
                    unexportedProviders++
                    log.info("Privacy: unexported unguarded provider $name")
                }
            }
            if (unexportedProviders != 2) {
                throw PatchException("expected 2 unguarded exported providers, found $unexportedProviders")
            }

            // <queries> visibility declarations for the telemetry providers/services cut in bytecode
            // below. Measured on 17.31.8 [CN]: 3 provider elements; the telemetry authorities are
            // exactly com.oplus.statistics.provider (sharing an element with the kept
            // com.oplus.ocar.OCarEntryProvider) and com.oplus.dcc.provider.TrackContentProvider —
            // 2 occurrences. There is no statistics.support, drs.sdk.track or htms BinderProvider
            // authority in this build's queries (the DRS track authority appears only as a dex
            // string). Telemetry packages: pantanal.ums, utrace.agent, htms and the DRS framework
            // package — 4. Visibility alone moves no data, but with the hand-offs cut the clone
            // has no reason to resolve these at all. Other queries (account/cloud/AI-unit/video-
            // editor packages) stay: they are feature-visibility declarations for dead features,
            // and removing them would not block explicit intents anyway — see REPORT residual.
            val telemetryAuthorities = setOf(
                "com.oplus.statistics.provider",
                "com.oplus.dcc.provider.TrackContentProvider",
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
                "com.oplus.framework.network.drs",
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
            if (removedAuthorities != 2) {
                throw PatchException("expected 2 telemetry query authorities, removed $removedAuthorities")
            }
            if (removedQueryPackages != 4) {
                throw PatchException("expected 4 telemetry query packages, removed $removedQueryPackages")
            }
        }
        log.info(
            "Privacy: $removedPermissions permissions removed, $disabledComponents components disabled, " +
                "$deletedProviders providers deleted, $mediaPermissionsKept media permissions kept",
        )
        // INTERNET must have been there to remove; if it was not, this is not the expected CN build.
        if (!internetSeen) throw PatchException("INTERNET permission not found — unexpected Gallery build, re-audit first")
        // Measured exact counts for 17.31.8 [CN]: 87 uses-permissions, 72 removed, 15 kept
        // (ACCESS_NETWORK_STATE + MANAGE_EXTERNAL_STORAGE kept deliberately, see above);
        // 45 components disabled, 17 providers deleted; all 3 media permissions present and kept.
        if (removedPermissions != 72) throw PatchException("expected 72 permissions removed, removed $removedPermissions")
        if (disabledComponents != 45) throw PatchException("expected 45 components disabled, disabled $disabledComponents")
        if (deletedProviders != 17) throw PatchException("expected 17 providers deleted, deleted $deletedProviders")
        if (mediaPermissionsKept != 3) {
            throw PatchException("expected 3 READ_MEDIA_* permissions kept, found $mediaPermissionsKept")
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
 * DRS OplusTrack (com.oplus.drs.statistics.*), measured in this build: 131 defined classes under
 * com/oplus/drs/, addTrackEvent references on SimplerRouter (13 invoke sites), IRecorder
 * (1 dispatch invoke), ContentProviderRecorder and ServiceRecorder. Every DRS agent funnels into
 * SimplerRouter.addTrackEvent, which dispatches to IRecorder implementations:
 * ContentProviderRecorder inserts into content://com.oplus.statistics.provider (that authority
 * and content://com.oplus.framework.network.drs.sdk.track both appear as dex strings) and
 * ServiceRecorder starts a service with an Intent. Cutting SimplerRouter stops the funnel before
 * any recorder runs; cutting ContentProviderRecorder as well closes the provider hand-off even
 * if called directly. The older com.oplus.statistics.record.ProxyRecorder that the prepared code
 * cut via dropOplusTrackEvents() does NOT exist here: no ProxyRecorder appears among the measured
 * addTrackEvent references (only the four DRS classes above), so that cut would fail on device —
 * the same failure the Calendar patch hit before its measured rewrite. Parameter types are the
 * DRS SDK signature proven on the Calendar build (same record classes); dropHandOff fails loudly
 * if this build's signature differs.
 */
private fun BytecodePatchContext.dropDrsTrackEvents() {
    val params = "Landroid/content/Context;Ljava/lang/String;Lcom/oplus/drs/statistics/data/TrackEvent;"
    dropHandOff("Lcom/oplus/drs/statistics/record/SimplerRouter;", "addTrackEvent", params)
    dropHandOff("Lcom/oplus/drs/statistics/record/ContentProviderRecorder;", "addTrackEvent", params)
}

/**
 * Seedling: deliberately NO bytecode cut, because the measured entry points are absent. The audit
 * watch list included uploadBusinessTrack/uploadTechTrack and neither name appears in any dex
 * method reference or invoke site in this build, so there is no StatisticsTrackUtil hand-off to
 * cut and inventing one would fail loudly on a class that is not there. What is present: the
 * pantanal/seedling SDK (79 defined classes under com/oplus/pantanal/, seedling Logger invokes,
 * oplus.seedling.provider meta-data), the AiRetouch seedling card provider and the seedling
 * file-share provider (both deleted in the manifest patch), the pantanal.ums queries package
 * (removed above), and dex strings naming com.oplus.pantanal.ums.* content authorities
 * (IntentProvider/statictis/decision/proofhub). If seedling code inserts into those authorities
 * through generic ContentResolver calls, that channel is NOT cut by anything measured here —
 * flagged as a residual risk in the REPORT, not papered over with an invented fingerprint.
 */

/**
 * com.heytap.statistics.NearMeStatistics is not in the APK — it is ColorOS framework code the app
 * calls directly, so there is no SDK method to cut. Measured on 17.31.8 [CN]: exactly 4 invoke
 * sites of onBaseEvent (Calendar had 5; this build has 4). Each invoke becomes a nop (void
 * return, no move-result to fix up). The other measured onBaseEvent reference,
 * com.heytap.service.accountsdk.IStatistics, has 0 invoke sites and needs no cut. Any other
 * count means the pinned build changed and the patch fails loudly instead of leaving a live
 * channel.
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
 * Permission-guide loop fix (device-proven on 1.0.34, fresh install, "Allow all" chosen):
 * the base-permission gate array zob0.a is built in zob0.<clinit> from exactly three
 * const-strings — READ_MEDIA_VIDEO, ACCESS_MEDIA_LOCATION, READ_MEDIA_IMAGES (measured
 * order in classes.dex) — and BasePermissionsActivity requests the missing subset of that
 * array. ACCESS_MEDIA_LOCATION is removed from the manifest above, so Android auto-denies
 * it instantly with no dialog; any denial launches PermissionsGuideActivity type 0, whose
 * onResume finishes only when all three are granted. Impossible in the clone: tap Enable
 * re-requests the undeclared permission, instant deny, photos flash behind the guide, back
 * to the same screen forever. All-files (type-1 guide) is never reached.
 *
 * Fix: replace the ACCESS_MEDIA_LOCATION const-string in zob0.<clinit> with a duplicate
 * READ_MEDIA_IMAGES. Array length stays 3 (a caller iterates a hardcoded i < 3), the gate
 * then requires images+video only, and ACCESS_MEDIA_LOCATION stays undeclared, so EXIF GPS
 * remains stripped. The guide itself is NOT bypassed: a legitimate media denial still
 * shows it. Every other zob0.a consumer measured across all 18 dex files is a permission
 * check of the same kind (MainActivity, BasePermissionsActivity, PermissionsGuideActivity,
 * CTAHelper, Collage/AbsPermission, editor/search/recycle-bin activities, the disabled
 * ocloudsync code, aiunit helpers); the only behaviour change for them is that the check
 * passes on images+video and location-dependent UI proceeds with stripped EXIF, which is
 * already the clone's state. Assert-or-fail on the pinned build: exactly one zob0 class,
 * exactly one <clinit>, exactly the three measured const-strings, exactly one
 * ACCESS_MEDIA_LOCATION among them, and the array stored to zob0.a in the same method.
 */
private fun BytecodePatchContext.neutralizeMediaLocationGate() {
    val gateClass = "Lcom/oplus/aiunit/vision/zob0;"
    val cls = mutableClassDefByOrNull(gateClass)
        ?: throw PatchException("zob0 permission-gate class not found — unexpected Gallery build, re-audit first")
    val clinits = cls.methods.filter { it.name == "<clinit>" }
    if (clinits.size != 1) {
        throw PatchException("expected exactly 1 zob0.<clinit>, found ${clinits.size}")
    }
    val clinit = clinits.single()
    val instructions = clinit.implementation?.instructions?.toList()
        ?: throw PatchException("zob0.<clinit> has no implementation")
    val constStrings = instructions.mapIndexedNotNull { index, insn ->
        val ref = (insn as? ReferenceInstruction)?.reference as? StringReference
            ?: return@mapIndexedNotNull null
        if (insn.opcode != Opcode.CONST_STRING) return@mapIndexedNotNull null
        index to ref.string
    }
    val expected = listOf(
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.ACCESS_MEDIA_LOCATION",
        "android.permission.READ_MEDIA_IMAGES",
    )
    if (constStrings.map { it.second } != expected) {
        throw PatchException(
            "zob0.<clinit> const-strings ${constStrings.map { it.second }} != measured $expected — re-audit first",
        )
    }
    val storesGateArray = instructions.any { insn ->
        val ref = (insn as? ReferenceInstruction)?.reference as? FieldReference
        ref != null && ref.definingClass == gateClass && ref.name == "a" &&
            ref.type == "[Ljava/lang/String;"
    }
    if (!storesGateArray) {
        throw PatchException("zob0.<clinit> does not store the gate array to zob0.a — re-audit first")
    }
    val (index, _) = constStrings.single { it.second == "android.permission.ACCESS_MEDIA_LOCATION" }
    val register = (instructions[index] as? OneRegisterInstruction)?.registerA
        ?: throw PatchException("zob0.<clinit> ACCESS_MEDIA_LOCATION const-string has no register")
    clinit.replaceInstruction(
        index,
        "const-string v$register, \"android.permission.READ_MEDIA_IMAGES\"",
    )
    log.info(
        "Privacy: media-location gate element neutralised " +
            "(zob0.a now requires READ_MEDIA_IMAGES + READ_MEDIA_VIDEO only; " +
            "ACCESS_MEDIA_LOCATION stays undeclared, EXIF GPS stripped)",
    )
}

/**
 * No trackers, no cloud: INTERNET and cleartext gone, location/EXIF-GPS/mic/contacts gone,
 * MANAGE_EXTERNAL_STORAGE kept for stock behaviour (user grants All-files manually; the stock
 * permission gate loops without the declaration) and MANAGE_MEDIA absent, cloud-album/sync/
 * account/push/AI-card/map/cast/pay components disabled or
 * deleted (45 + 17, measured), telemetry <queries> visibility removed, and every measured binder
 * hand-off to OPPO's statistics providers/services returns at once or is removed at the call
 * site (DRS SimplerRouter + ContentProviderRecorder, 4 NearMeStatistics calls). NearX track
 * uploads over the network and dies with INTERNET; its providers are deleted.
 * Kept: READ_MEDIA_IMAGES/VIDEO + partial-access consent, the shared MediaStore library incl.
 * trash, the in-APK local viewer/editor (crop/filter/adjust/markup/collage), wallpaper setting,
 * private album (empty in the clone), widgets' local data.
 * What dies with it, by design: HeyTap cloud albums + push, shared albums, NAS backup, AI
 * retouch card/matting/AppFunctions, map/location grouping, DLNA cast, pay, questionnaire/
 * feedback, audio files in the library. Face/people and in-editor AI features have no separate
 * components to disable; they lose INTERNET and their entry views are hidden by the
 * No-hieroglyphs patch where layouts carry them. Risk kept visible: SDK init code paths that
 * assume a deleted provider exists may throw on first launch; that is the first thing device
 * testing must check.
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET, no telemetry/push/cloud/AI components. All-files access kept for stock delete/edit behaviour (grant it manually when the app asks). Permission-guide loop fixed: the base gate no longer requires the removed ACCESS_MEDIA_LOCATION, so Allow all for photos/videos closes the guide; EXIF GPS stays stripped. ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_GALLERY_CN)
    dependsOn(manifestPrivacyPatch)

    execute {
        dropDrsTrackEvents()
        dropNearMeStatisticsCalls()
        neutralizeMediaLocationGate()
    }
}
