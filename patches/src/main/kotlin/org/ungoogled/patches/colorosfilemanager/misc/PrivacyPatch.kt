package org.ungoogled.patches.colorosfilemanager.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.ungoogled.patches.colorosfilemanager.ColorOsFileManagerCnConstants.COMPATIBILITY_COLOROS_FILE_MANAGER_CN
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSFileManagerCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * ⚠ THE CONSCIOUS EXCEPTION, STATED LOUDLY: MANAGE_EXTERNAL_STORAGE (all-files access) is KEPT,
 * and it is kept ONLY paired with removing INTERNET in this same patch. A file manager without
 * all-files access cannot browse/copy/move/delete outside MediaStore categories and per-folder
 * SAF grants — that guts the app, which is why the permission stays. But all-files access plus
 * network is exactly the exfiltration shape this patch exists to prevent: any code left in the
 * clone can read/write shared storage, so the clone must have no transport to send anything
 * anywhere. Neither half is acceptable alone. Do not apply this patch partially, do not re-add
 * INTERNET to this clone for any "just cloud drive" reason, and do not keep
 * MANAGE_EXTERNAL_STORAGE if INTERNET removal ever stops applying — the manifest patch asserts
 * the pair (INTERNET present-and-removed AND MANAGE_EXTERNAL_STORAGE present-and-kept) and
 * fails loudly otherwise. The user still has to grant "All files access" manually in system
 * settings; Android does not grant it silently to a normal app, and ColorOS may additionally
 * warn — that prompt is expected, not a bug. ACCESS_LOCAL_NETWORK is removed with INTERNET, so
 * the LAN/SMB surface loses both its transport and its local-network permission.
 *
 * Measured against 17.14.0 [CN]: 62 uses-permission entries (61 unique; VIBRATE is declared
 * twice). Kept (14 entries): MANAGE_EXTERNAL_STORAGE (above), READ_EXTERNAL_STORAGE +
 * WRITE_EXTERNAL_STORAGE (legacy/category paths; this build requests no READ_MEDIA_* at all —
 * category views must ride all-files access + legacy read, a first-test check),
 * REQUEST_INSTALL_PACKAGES (open an APK to install it, still gated by the system installer;
 * REQUEST_DELETE_PACKAGES is not requested by this build), POST_NOTIFICATIONS +
 * FOREGROUND_SERVICE + FOREGROUND_SERVICE_DATA_SYNC + FOREGROUND_SERVICE_SPECIAL_USE
 * (copy/move/archive progress), WAKE_LOCK, VIBRATE x2, RECEIVE_BOOT_COMPLETED, and the clone's
 * own renamed declared permissions that are also requested (2). Removed: 48 entries — the
 * explicit set below (14) plus every OPPO/HeyTap/Oplus vendor uses-permission via the prefix
 * sweep (34). 62 − 48 = 14 kept.
 *
 * Removed with intent: INTERNET + network/wifi state + ACCESS_LOCAL_NETWORK (cloud drives,
 * LAN/SMB/FTP/WebDAV, PC-connect, ads and trackers lose their transport at once),
 * QUERY_ALL_PACKAGES and com.android.permission.GET_INSTALLED_APPS (open-with uses intent
 * resolution, not package enumeration; the "Apps"/installed-APK category may come up empty —
 * first-test check, re-add only if actually used), ACCESS_COARSE_LOCATION (a file browser needs
 * no location; ACCESS_MEDIA_LOCATION / ACCESS_FINE_LOCATION are not requested by this build),
 * SYSTEM_ALERT_WINDOW, WRITE_MEDIA_STORAGE, ACCESS_CACHE_FILESYSTEM, BATTERY_STATS,
 * DEVICE_POWER, the WPS snapshot bind permission, and android.permission.MANAGE_DOCUMENTS as a
 * uses-permission — measured: this build has no DocumentsProvider for it to guard (see
 * ChangePackageNamePatch), and requesting a signature permission the clone cannot hold only
 * documents intent. Zero-hit entries from the prepared (unmeasured) list were dropped:
 * contacts/accounts/mic/camera/phone/SMS/Bluetooth/NFC/body-sensors and friends are simply not
 * requested here.
 */
private val KEPT_PERMISSIONS = setOf(
    // ⚠ Kept ONLY because INTERNET is removed in this same patch — see the doc above.
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "android.permission.WAKE_LOCK",
    "android.permission.VIBRATE",
    "android.permission.RECEIVE_BOOT_COMPLETED",
)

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
    "android.permission.ACCESS_LOCAL_NETWORK",
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.WRITE_MEDIA_STORAGE",
    "android.permission.ACCESS_CACHE_FILESYSTEM",
    "android.permission.BATTERY_STATS",
    "android.permission.DEVICE_POWER",
    "android.permission.MANAGE_DOCUMENTS",
    "cn.wps.moffice.lite.permission.BIND_SNAPSHOT_SERVICE",
    "com.android.permission.GET_INSTALLED_APPS",
)

/**
 * Component class-name fragments measured against the 17.14.0 [CN] manifest (57 activities,
 * 2 aliases, 23 services, 11 receivers, 41 providers). Every fragment hits at least one real
 * component and the union is exact: 22 components disabled (10 activities, 1 alias, 9 services,
 * 2 receivers) and 15 providers deleted, asserted below. The prepared marker list was almost
 * entirely zero-hit on this build: no Baidu/Aliyun/OneDrive/GoogleDrive/Dropbox, no
 * .smb./SmbClient/Samba, no .ftp./FtpClient/Sftp, no WebDav, no .lan./LanShare, no
 * CloudDrive/CloudStorage/.cloud., no .ads./AdService, no Cleaner/JunkClean/Promotion/Upsell,
 * no heytap.htms/msp/mspsdk/log, no dcc/statistics/amap components — cloud/LAN here is named
 * drivebrowser, remotedevice, networkneighbor and pcconnect, and ads/cleaner have no manifest
 * components at all (advertising code exists in dex — AdvertControlUtilsKt — and dies with
 * INTERNET; its entry views are hidden by the No-hieroglyphs patch). What is cut: cloud-drive
 * browser + document download + account logout, remote-device category/download/thumbnail,
 * network-neighbour (LAN) activities/transfer, PC-connect, HeyTap cloudkit sync, account SDK
 * init/receiver, WeChat entry, super-app platform, questionnaire/feedback, phone-clone
 * backup/restore plugin, simulate-click service, remote player/cache, NearX track providers,
 * Epona/Tingle IPC providers, DMP analyzer provider, seedling card/file-share providers.
 * Deliberately NOT cut: private-safe/vault surfaces (the clone's safe is its own empty vault;
 * stock's contents stay in stock's private storage), the documents/FileProvider providers
 * (androidx FileProvider at com.oplus.dfs.fileprovider and MyFileProvider — renamed, never
 * deleted; there is no DocumentsProvider in this build), recycle-bin providers, label/card
 * widget providers other than the seedling ones, pantaconnect SdkInitProvider, and the
 * fileservice operate/list services that do the actual local file work.
 * There is no AccountAuthenticator/SyncAdapter service in this build (0 hits), so the prepared
 * authenticator-disabling loop is gone; account/cloud here is drivebrowser + cloudkit + the
 * usercenter account SDK.
 */
private val DISABLED_COMPONENT_MARKERS = listOf(
    // Cloud drive / remote device / LAN neighbour / PC connect — the remote-storage surface.
    "drivebrowser", "remotedevice", "networkneighbor", "pcconnect",
    // HeyTap cloud sync + account SDK.
    "heytap.cloudkit", "usercenter.accountsdk",
    // Telemetry / IPC / analyzer / seedling providers.
    "nearx.track", "epona", "tingle", "dmp.sdk.analyzer",
    "pantanal.seedling.file.provider.FileShareProvider",
    "DownloadSeedlingCardProvider", "NewFilesSeedlingCardWidgetProvider",
    // WeChat entry, super-app platform, questionnaire, feedback.
    "wxapi.WXEntryActivity", "superapp", "questionnaire.CdpH5Activity", "feedback",
    // Phone-clone backup/restore plugin, simulate-click, remote player/cache.
    "backuprestore.FileManagerBRPluginService", "simulateclick", "tblplayer",
)

/** Providers that must never be deleted, whatever a marker says: share/open-with depends on them. */
private val NEVER_DELETE_PROVIDERS = setOf(
    "androidx.core.content.FileProvider",
    "com.oplus.filemanager.provider.MyFileProvider",
)

/**
 * SuperAppActivity is NOT a cloud/account surface despite the "superapp" marker: it is the
 * phone-mode host activity for the local source-folder tiles (Download, Bluetooth received
 * files, Share, third-party source folders). Tapping Bluetooth (category 256, local paths
 * bluetooth/ + Download/Bluetooth/) builds an explicit intent to this activity; with it
 * disabled the click threw ActivityNotFoundException and the retained task restored into
 * the same broken route on every relaunch (device-confirmed 2026-12-24). It hosts a local
 * file list under all-files access — no network, account or provider call — so it stays
 * enabled, but exported=false kills the external SUPER_APP/SOURCES_DOC entry; internal
 * explicit intents are same-package and unaffected. No BLUETOOTH permission exists in
 * stock or is needed: the tile only lists already-received files.
 */
private val NEVER_DISABLE_COMPONENTS = setOf(
    "com.filemanager.superapp.ui.superapp.SuperAppActivity",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET/cloud/LAN/ads/account permissions and components. " +
        "⚠ Keeps MANAGE_EXTERNAL_STORAGE (all-files access) ONLY because INTERNET is removed in this same patch — " +
        "never re-add INTERNET to this clone.",
) {
    execute {
        var removedPermissions = 0
        var disabledComponents = 0
        var deletedProviders = 0
        var internetWasPresent = false
        var manageExternalKept = false
        var queryAllPackagesRemoved = false
        document("AndroidManifest.xml").use { manifest ->
            // The clone's own declared permissions (renamed by ChangePackageNamePatch, which must be
            // applied first) guard its own providers and are never removed, whatever prefix the
            // chosen clone package happens to start with.
            val declaredOwn = manifest.elements("permission")
                .map { it.getAttribute("android:name") }.toSet()
            for (element in manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23")) {
                val name = element.getAttribute("android:name")
                if (name == "android.permission.INTERNET") internetWasPresent = true
                if (name == "android.permission.MANAGE_EXTERNAL_STORAGE") manageExternalKept = true
                if (name in KEPT_PERMISSIONS || name in declaredOwn) continue
                // Every OPPO/HeyTap/Oplus vendor permission is signature-level trust the re-signed
                // clone cannot hold anyway; requesting them only documents intent. Drop them all.
                val vendor = name.startsWith("com.oplus.") || name.startsWith("com.oppo.") ||
                    name.startsWith("com.heytap.") || name.startsWith("com.coloros.") ||
                    name.startsWith("oplus.") || name.startsWith("oppo.") || name.startsWith("heytap.") ||
                    name.startsWith("com.asus.msa.")
                if (name in REMOVED_PERMISSIONS || vendor) {
                    if (name == "android.permission.QUERY_ALL_PACKAGES") queryAllPackagesRemoved = true
                    element.parentNode.removeChild(element)
                    removedPermissions++
                }
            }

            val application = manifest.elements("application").single()
            application.setAttribute("android:usesCleartextTraffic", "false")
            // Already false in the measured build; set explicitly so it stays that way. No cloud
            // backup of app data: file tags/private-safe metadata stay on the phone. (Files
            // themselves live in shared storage and are unaffected.)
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
            // below. The FileProvider providers are never deleted (NEVER_DELETE_PROVIDERS); there
            // is no DocumentsProvider in this build to protect.
            var superAppHostKept = 0
            for (tag in listOf("activity", "activity-alias", "service", "receiver")) {
                for (element in manifest.elements(tag)) {
                    val name = element.getAttribute("android:name")
                    if (name in launcherActivities) continue
                    if (name in NEVER_DISABLE_COMPONENTS) {
                        // Local source-folder host (Download/Bluetooth/Share tiles): keep
                        // enabled or those tiles crash; exported=false closes the external
                        // SUPER_APP/SOURCES_DOC entry. See NEVER_DISABLE_COMPONENTS.
                        element.setAttribute("android:enabled", "true")
                        element.setAttribute("android:exported", "false")
                        superAppHostKept++
                        log.info("Privacy: kept local source-folder host $name (exported=false)")
                        continue
                    }
                    if (DISABLED_COMPONENT_MARKERS.any { it in name }) {
                        element.setAttribute("android:enabled", "false")
                        element.setAttribute("android:exported", "false")
                        disabledComponents++
                        log.info("Privacy: disabled $tag $name")
                    }
                }
            }
            if (superAppHostKept != 1) {
                throw PatchException("expected 1 SuperAppActivity host kept, found $superAppHostKept")
            }
            for (provider in manifest.elements("provider").filter { it.parentNode == application }) {
                val name = provider.getAttribute("android:name")
                if (name in NEVER_DELETE_PROVIDERS) continue
                if (DISABLED_COMPONENT_MARKERS.any { it in name }) {
                    provider.parentNode.removeChild(provider)
                    deletedProviders++
                    log.info("Privacy: deleted provider $name")
                }
            }

            // <queries> visibility declarations for the telemetry providers/services cut in bytecode
            // below. Measured on 17.14.0 [CN]: 2 provider elements carrying exactly 4 telemetry
            // authority occurrences (com.oplus.framework.network.drs.sdk.track,
            // com.oplus.statistics.provider and com.oplus.statistics.support.provider in one
            // element, com.oplus.dcc.provider.TrackContentProvider in the other), and 4 telemetry
            // packages (pantanal.ums, utrace.agent, htms, DRS framework). Visibility alone moves
            // no data, but with the hand-offs cut the clone has no reason to resolve these at all.
            // Other queries (account/cloud/synergy/linker/oshare packages) stay: feature-visibility
            // declarations for dead features; removing them would not block explicit intents.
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
            if (removedAuthorities != 4) {
                throw PatchException("expected 4 telemetry query authorities, removed $removedAuthorities")
            }
            if (removedQueryPackages != 4) {
                throw PatchException("expected 4 telemetry query packages, removed $removedQueryPackages")
            }
        }
        log.info(
            "Privacy: $removedPermissions permissions removed, $disabledComponents components disabled, " +
                "$deletedProviders providers deleted, INTERNET was present: $internetWasPresent, " +
                "MANAGE_EXTERNAL_STORAGE kept: $manageExternalKept",
        )
        // ⚠ The pair is the design: all-files access is retained ONLY with INTERNET gone. If either
        // half does not hold on this manifest, fail loudly rather than ship the dangerous half.
        if (!internetWasPresent) {
            throw PatchException("INTERNET permission not found — unexpected File Manager build, re-audit first")
        }
        if (!manageExternalKept) {
            throw PatchException("MANAGE_EXTERNAL_STORAGE not found — unexpected File Manager build, re-audit first")
        }
        if (!queryAllPackagesRemoved) throw PatchException("QUERY_ALL_PACKAGES was not removed")
        // Measured exact counts for 17.14.0 [CN]: 62 uses-permission entries, 48 removed, 14 kept;
        // 21 components disabled (22 marker hits minus the kept SuperAppActivity local
        // source-folder host, BOS 1.0.40 Bluetooth-tile crash fix), 15 providers deleted.
        if (removedPermissions != 47) throw PatchException("expected 47 permissions removed, removed $removedPermissions")
        if (disabledComponents != 21) throw PatchException("expected 21 components disabled, disabled $disabledComponents")
        if (deletedProviders != 15) throw PatchException("expected 15 providers deleted, deleted $deletedProviders")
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
 * Device-proven background crash (BOS diagnostics, bundle 1.0.36, File Manager 17.14.0
 * on PLG110): AppSwitch init (appswitch/c.c -> h -> g -> j) opens the ColorOS scene
 * service provider com.oplus.sceneservice.lightprovider, which is gated by the signature
 * vendor permission oppo.permission.OPPO_COMPONENT_SAFE. The re-signed clone cannot hold
 * that permission, so acquireUnstableContentProviderClient throws SecurityException on a
 * background dispatcher and kills the process. Redeclaring the vendor permission cannot
 * help without OPPO's signature.
 *
 * Two measured LightProvider opens exist in this build and both are unguarded at the
 * acquire call (only the later provider call is try/caught):
 * 1. appswitch/c.j(Context, List, List) — updateNewConfigToSceneService, the exact
 *    crashing method. It only pushes the third-app AppSwitch package/activity lists to
 *    the scene service; local browsing/copy/move/archive/delete/search do not use it.
 * 2. Lh63;->s(Context)Z — checkSmartSceneSupportSwitchKeyOn, called by InitHelper
 *    checkNeedInit (Lro3;->a) and the unsupported-reason telemetry helper (Lgq7;->N0).
 *    Cutting only c.j would move the same SecurityException to this call during DMP/AppSwitch
 *    init, so it returns false ("scene-service switch off"), which is also the truthful
 *    state for a clone that may not talk to the scene service.
 * The neighbouring paths are already guarded and stay untouched: OplusAppSwitchManager
 * register/unregisterAppSwitchObserver in c.g are try/caught, the Settings.System write in
 * c.i catches SecurityException, h63.r only reads scene-service package meta-data and catches
 * NameNotFoundException, and ThirdAppPackageChangeHelper.registerReceiver merely names
 * OPPO_COMPONENT_SAFE as the broadcast permission senders must hold (the registering app
 * does not need to hold it).
 */
private fun BytecodePatchContext.dropAppSwitchSceneService() {
    val appSwitchClass = "Lcom/coloros/filemanager/appswitch/c;"
    val updateMatches = mutableClassDefByOrNull(appSwitchClass)?.methods?.filter {
        it.name == "j" && it.returnType == "V" &&
            it.parameterTypes.joinToString("") ==
            "Landroid/content/Context;Ljava/util/List;Ljava/util/List;"
    } ?: throw PatchException("$appSwitchClass not found for AppSwitch scene-service cut")
    if (updateMatches.size != 1) {
        throw PatchException(
            "expected 1 AppSwitch c.j(Context,List,List)V, found ${updateMatches.size}",
        )
    }
    val updateMethod = updateMatches.single()
    if (updateMethod.implementation == null) {
        throw PatchException("AppSwitch c.j has no implementation")
    }
    updateMethod.addInstructions(0, "return-void")
    log.info("Privacy: AppSwitch c.j returns at once (scene-service LightProvider update disabled)")

    val utilClass = "Lh63;"
    val checkMatches = mutableClassDefByOrNull(utilClass)?.methods?.filter {
        it.name == "s" && it.returnType == "Z" &&
            it.parameterTypes.joinToString("") == "Landroid/content/Context;"
    } ?: throw PatchException("$utilClass not found for AppSwitch scene-service cut")
    if (checkMatches.size != 1) {
        throw PatchException(
            "expected 1 h63.s(Context)Z, found ${checkMatches.size}",
        )
    }
    val checkMethod = checkMatches.single()
    if (checkMethod.implementation == null) {
        throw PatchException("h63.s has no implementation")
    }
    checkMethod.addInstructions(
        0,
        """
            const/4 v0, 0x0
            return v0
        """,
    )
    log.info("Privacy: h63.s returns false (scene-service LightProvider check disabled)")
}


/**
 * Saved-route guard (BOS 1.0.40, Bluetooth crash loop): MainCombineFragment.onCreate
 * restores key_category_type from the retained task's saved state. Super-app source
 * types (64 Download, 256 Bluetooth, 257 RemotePC, 512 third-party, 1004 Share,
 * 1005 PCConnect, 2050 OWork) are not in the fragment router map — on phone they live
 * in SuperAppActivity — so a task saved on one of them restores into an empty/broken
 * fragment route and the clone appears to never open. Rewrite those saved values to
 * 2051 (MainCategory home) before the original onCreate reads them, so an already
 * poisoned install lands on home after update instead of looping. Local categories
 * and every other saved value are untouched.
 */
private fun BytecodePatchContext.guardSavedSuperAppRoute() {
    val className = "Lcom/oplus/filemanager/parentchild/ui/MainCombineFragment;"
    val matches = mutableClassDefByOrNull(className)?.methods?.filter {
        it.name == "onCreate" && it.returnType == "V" &&
            it.parameterTypes.joinToString("") == "Landroid/os/Bundle;"
    } ?: throw PatchException("$className not found for saved-route guard")
    if (matches.size != 1) {
        throw PatchException("expected 1 MainCombineFragment.onCreate(Bundle)V, found ${matches.size}")
    }
    val method = matches.single()
    if (method.implementation == null) {
        throw PatchException("MainCombineFragment.onCreate has no implementation")
    }
    method.addInstructions(
        0,
        """
            if-eqz p1, :bos_route_done
            const-string v0, "key_category_type"
            const/16 v1, 0x3eb
            invoke-virtual {p1, v0, v1}, Landroid/os/Bundle;->getInt(Ljava/lang/String;I)I
            move-result v1
            const/16 v2, 0x40
            if-eq v1, v2, :bos_route_reset
            const/16 v2, 0x100
            if-eq v1, v2, :bos_route_reset
            const/16 v2, 0x101
            if-eq v1, v2, :bos_route_reset
            const/16 v2, 0x200
            if-eq v1, v2, :bos_route_reset
            const/16 v2, 0x3ec
            if-eq v1, v2, :bos_route_reset
            const/16 v2, 0x3ed
            if-eq v1, v2, :bos_route_reset
            const/16 v2, 0x802
            if-eq v1, v2, :bos_route_reset
            goto :bos_route_done
            :bos_route_reset
            const/16 v1, 0x803
            invoke-virtual {p1, v0, v1}, Landroid/os/Bundle;->putInt(Ljava/lang/String;I)V
            :bos_route_done
        """,
    )
    log.info("Privacy: MainCombineFragment saved super-app category resets to home")
}

/**
 * DRS OplusTrack (com.oplus.drs.statistics.*), measured in this build: 41 defined classes under
 * com/oplus/drs/, addTrackEvent references on SimplerRouter (13 invoke sites), IRecorder
 * (1 dispatch invoke), ContentProviderRecorder, and one obfuscated class (Les6;) — presumably
 * the service recorder under an R8 name. Every DRS agent funnels into
 * SimplerRouter.addTrackEvent, which dispatches to IRecorder implementations:
 * ContentProviderRecorder inserts into content://com.oplus.statistics.provider (that authority
 * and content://com.oplus.framework.network.drs.sdk.track both appear as dex strings and in
 * <queries>). Cutting SimplerRouter stops the funnel before any recorder — obfuscated or not —
 * runs; cutting ContentProviderRecorder as well closes the provider hand-off even if called
 * directly. The older com.oplus.statistics.record.ProxyRecorder that the prepared code cut via
 * dropOplusTrackEvents() does NOT exist here: no ProxyRecorder appears among the measured
 * addTrackEvent references, so that cut would fail on device — the same failure the Calendar
 * patch hit before its measured rewrite. Parameter types are the DRS SDK signature proven on
 * the Calendar build (same record classes); dropHandOff fails loudly if this build's signature
 * differs.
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
 * pantanal/seedling SDK (135 defined classes under com/oplus/pantanal/, seedling Logger invokes,
 * oplus.seedling.provider meta-data), the seedling card providers and file-share provider (all
 * deleted in the manifest patch), the pantanal.ums queries package (removed above), and dex
 * strings naming com.oplus.pantanal.ums.* content authorities (IntentProvider/statictis/
 * decision). If seedling code inserts into those authorities through generic ContentResolver
 * calls, that channel is NOT cut by anything measured here — flagged as a residual risk in the
 * REPORT, not papered over with an invented fingerprint. This matters more here than in
 * Gallery: this clone keeps all-files access, so a live binder hand-off would have file names/
 * metadata to hand over even without INTERNET. Device testing must watch for it.
 */

/**
 * com.heytap.statistics.NearMeStatistics is not in the APK — it is ColorOS framework code the app
 * calls directly, so there is no SDK method to cut. Measured on 17.14.0 [CN]: exactly 4 invoke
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
 * No INTERNET, no cloud drives, no LAN/SMB/neighbour/PC-connect, no ads surface, no account, no
 * trackers. Kept, as a conscious exception pair: MANAGE_EXTERNAL_STORAGE for real local file
 * management, made defensible ONLY by INTERNET (and ACCESS_LOCAL_NETWORK) being gone in the same
 * patch — see the loud warning at KEPT_PERMISSIONS and in the patch description. Browse/copy/
 * move/delete/archive/search/open-with and the SAF picker activity stay local. QUERY_ALL_PACKAGES
 * is removed. Dies by design: every remote-storage entry, super-app, WeChat entry, HeyTap
 * account features, questionnaire/feedback. The clone's private safe starts EMPTY — stock's safe
 * contents live in stock's app-private storage and do not migrate. Risk kept visible: SDK init
 * paths that assume a deleted provider exists may throw on first launch — first device test
 * checks exactly that.
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET, cloud drives, LAN/neighbour/PC-connect, ads or account. " +
        "⚠ Local file management kept incl. MANAGE_EXTERNAL_STORAGE (all-files access) ONLY because INTERNET " +
        "is removed in this same patch — never re-add INTERNET to this clone. ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it). " +
        "AppSwitch scene-service (LightProvider) access is disabled: it needs a signature vendor permission the clone cannot hold and crashed launch. " +
        "Local source-folder tiles (Download/Bluetooth received files/Share) keep their host activity, exported=false, and a saved super-app route resets to home instead of crash-looping.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_FILE_MANAGER_CN)
    dependsOn(manifestPrivacyPatch)

    execute {
        guardSavedSuperAppRoute()
        dropAppSwitchSceneService()
        dropDrsTrackEvents()
        dropNearMeStatisticsCalls()
    }
}
