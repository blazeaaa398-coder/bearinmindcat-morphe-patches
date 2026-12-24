package org.ungoogled.patches.colorosdocuments.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.ungoogled.patches.colorosdocuments.ColorOsDocumentsCnConstants.COMPATIBILITY_COLOROS_DOCUMENTS_CN
import org.w3c.dom.Document
import org.w3c.dom.Element

private val log = java.util.logging.Logger.getLogger("ColorOSDocumentsCN")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/**
 * Permissions a local document viewer/editor does not need, trimmed to what 17.2.4
 * actually declares (49 uses-permission entries). Removing INTERNET is the load-bearing
 * change: viewing/editing PDF/Office/text, annotations, in-document search and
 * share/export are local work (the Yozo editor is inside this APK — com.yozo.office /
 * com.yozo.multiprocess / com.yozo.pdf*), and without INTERNET no bundled SDK (HeyTap
 * account, AI summarize/translate, cloud fonts, DRS statistics, ads) can exfiltrate a
 * document or fetch anything itself, whatever its code tries. The binder channels
 * INTERNET removal does not close are cut in bytecode below.
 *
 * File access, device-proven 2026-12-24: the clone opens, but with
 * MANAGE_EXTERNAL_STORAGE removed it cannot be granted All-files access at all, so the
 * stock-style "all documents on this phone" scan/search/recent list cannot find the
 * user's documents; picker/SAF per-file grants are not a substitute for that core flow.
 * So the conscious exception is now taken, exactly as pre-agreed: the stock
 * MANAGE_EXTERNAL_STORAGE declaration is KEPT, ONLY paired with NO INTERNET (the File
 * Manager pairing) — neither half is acceptable without the other, INTERNET must never
 * come back, and the manifest patch asserts the pair and fails loudly otherwise. The
 * user still grants "All files access" manually in system settings; Android does not
 * grant it silently. android:requestLegacyExternalStorage (measured: true on stock) is
 * set false: broad access on modern Android comes from the All-files grant
 * (Environment.isExternalStorageManager, which the scan/permission code checks), not
 * from the legacy flag. READ_MEDIA_* / legacy READ/WRITE_EXTERNAL_STORAGE are measured
 * ABSENT — nothing to remove, and they are not listed as dead entries. The only
 * ACCESS_MEDIA_LOCATION reference in the APK is Glide's optional EXIF-location check
 * (not declared on stock either); it is not a scan gate and stays undeclared.
 *
 * Also removed (measured declared): network-state/Wi-Fi, CHANGE_NETWORK_STATE,
 * QUERY_ALL_PACKAGES, RECORD_AUDIO (voice annotation / cloud STT surface),
 * REQUEST_INSTALL_PACKAGES (self-update downloads), SYSTEM_ALERT_WINDOW,
 * INTERACT_ACROSS_USERS + _FULL, MOUNT_UNMOUNT_FILESYSTEMS, and every OPPO/HeyTap
 * vendor permission (sidebar, dmp, interconnect, ipemanager, metis, safe-*, cloud
 * ACCESS_CLOUD, component-safe — 26 entries). Measured total removed: 36 entries
 * (MANAGE_EXTERNAL_STORAGE kept, see above).
 * CAMERA, location, contacts, accounts, media and Bluetooth permissions from the
 * prepared list are measured ABSENT on this build (doc-scan goes through external
 * OCR/camera surfaces) and are not listed.
 * Kept, deliberately: POST_NOTIFICATIONS (export/conversion progress),
 * FOREGROUND_SERVICE + FOREGROUND_SERVICE_DATA_SYNC (long export/convert jobs),
 * WAKE_LOCK, VIBRATE, MODIFY_AUDIO_SETTINGS, REORDER_TASKS,
 * ACTION_WIRELESS_SETTINGS / BIND_LOCALE_CHANGED_RECEIVER (signature-level, inert for a
 * re-signed clone), plus the clone's own renamed declared permissions.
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
    "android.permission.CHANGE_NETWORK_STATE",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.RECORD_AUDIO",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.INTERACT_ACROSS_USERS",
    "android.permission.INTERACT_ACROSS_USERS_FULL",
    "android.permission.MOUNT_UNMOUNT_FILESYSTEMS",
    // MANAGE_EXTERNAL_STORAGE is deliberately NOT listed: kept only because INTERNET
    // is removed in this same patch — see the file-access note above. The manifest
    // patch asserts INTERNET was present-and-removed AND All-files stayed declared.
)

/**
 * Component class-name fragments measured against the 17.2.4 manifest (331 activities,
 * 12 activity-aliases, 94 services, 2 receivers, 19 providers). Exact expected match
 * count: 43 (4 activities, 32 services, 1 receiver, 6 providers deleted). The prepared
 * marker list matched only 3 components on this build (its "Aigc" was case-sensitive
 * against com.yozo.aigc.*, "AiSummary" against AiSummarizeShareActivity, and the
 * HeyTap/NearX/DCC families declare no components here at all) — this list is the
 * measured replacement:
 * - "com.yozo.aigc." — AI summarize activity + service + provider (3).
 * - "TranslateHistory" — cloud-translate entry activity (exported).
 * - "customer.feedback", "oplus.questionnaire" — feedback SDK, questionnaire H5.
 * - "cloudfonts" — cloud-font download services (31: base + WP/PG/SS × 10). Bundled
 *   fonts stay; downloading more dies with INTERNET anyway, disabling stops the retries.
 * - "heytap.usercenter" — HeyTap account SDK receiver + init provider (2).
 * - "AiChatDocument" (emo.utils provider), "aiwriter" (com.oplus.aiwriter KitSdk
 *   provider) — AI chat / AI writing hand-off providers.
 * - "epona", "tingle" — ads/IPC providers (2).
 * Deliberately NOT marked: office/PDF engine and conversion (com.yozo.*, com.oppo.convert
 * — local conversion is a keep feature; the measured cloud-convert hosts
 * tcs-convert-cn.heytapmobi.com etc. die with INTERNET), thumbnail services,
 * backup/restore plugin, doc-scan WordExport (local), and
 * com.oplus.filemanager.simulateclick SimulateClickService (accessibility service —
 * left enabled, flagged in REPORT.md; disabling it is a separate decision).
 * Cloud OCR / AI-unit / speech-assist are NOT in this APK as components: dex strings
 * name external authorities (com.coloros.ocrservice.authority.open,
 * com.oplus.aiunit.authority.open, com.heytap.speechassist.provider.aichatDocument).
 * No INTERNET stops this app uploading, but an explicit binder hand-off could still pass
 * a document to those stock services if the user invokes OCR/AI features — residual
 * channel, stated in REPORT.md, not hidden by a marker.
 */
private val DISABLED_COMPONENT_MARKERS = listOf(
    "com.yozo.aigc.", "TranslateHistory", "customer.feedback", "oplus.questionnaire",
    "cloudfonts", "heytap.usercenter", "AiChatDocument", "aiwriter", "epona", "tingle",
)

private val manifestPrivacyPatch = resourcePatch(
    description = "Removes INTERNET and unneeded permissions; disables telemetry/cloud/AI components. " +
        "⚠ Keeps MANAGE_EXTERNAL_STORAGE (all-files access) ONLY because INTERNET is removed in this same patch — " +
        "never re-add INTERNET to this clone.",
) {
    execute {
        var removedPermissions = 0
        var disabledComponents = 0
        var internetWasPresent = false
        var manageExternalKept = false
        document("AndroidManifest.xml").use { manifest ->
            for (element in manifest.elements("uses-permission") + manifest.elements("uses-permission-sdk-23")) {
                val name = element.getAttribute("android:name")
                if (name == "android.permission.INTERNET") internetWasPresent = true
                if (name == "android.permission.MANAGE_EXTERNAL_STORAGE") manageExternalKept = true
                // Every OPPO/HeyTap/Andes safe/cloud permission is signature-level trust
                // the re-signed clone cannot hold anyway; requesting them only documents
                // intent. Drop them all. The clone's own declared permissions were
                // renamed by ChangePackageNamePatch first
                // (org.ungoogled.colorosdocuments.documentsreader.permission.*) and no
                // longer match these prefixes, so they survive: they guard its own
                // components. Order matters — apply Change package name first, as bundle
                // defaults do. The stock-prefix exclusion keeps an unrenamed own
                // permission from being swept if patch order ever flips.
                val vendor = !name.startsWith("andes.oplus.documentsreader.") &&
                    (name.startsWith("com.oplus.") || name.startsWith("com.oppo.") ||
                    name.startsWith("com.heytap.") || name.startsWith("com.coloros.") ||
                    name.startsWith("oplus.") || name.startsWith("oppo.") ||
                    name.startsWith("heytap.") || name.startsWith("andes."))
                if (name in REMOVED_PERMISSIONS || vendor) {
                    element.parentNode.removeChild(element)
                    removedPermissions++
                }
            }

            val application = manifest.elements("application").single()
            // Measured stock values: usesCleartextTraffic=false, allowBackup=false —
            // set both explicitly so the clone's posture does not depend on defaults.
            // Documents must not ride Google/cloud auto-backup out of the clone
            // (recent list, annotations DB, settings).
            application.setAttribute("android:usesCleartextTraffic", "false")
            application.setAttribute("android:allowBackup", "false")
            // Measured true on stock. Broad access comes from the manually granted
            // All-files permission (isExternalStorageManager), not the legacy flag,
            // so the clone does not request legacy external-storage behaviour.
            application.setAttribute("android:requestLegacyExternalStorage", "false")
            if (application.hasAttribute("android:networkSecurityConfig")) {
                application.removeAttribute("android:networkSecurityConfig")
            }

            // Disable, do not delete: code that resolves these components gets a disabled
            // component (refused/absent) instead of a missing-class crash. Providers are
            // the exception — a disabled provider makes ContentResolver throw
            // IllegalArgumentException on query, so cloud/AI providers are deleted
            // outright and their SDK hand-offs are cut/starved below.
            for (tag in listOf("service", "receiver", "activity")) {
                for (element in manifest.elements(tag)) {
                    val name = element.getAttribute("android:name")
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
                    disabledComponents++
                    log.info("Privacy: deleted provider $name")
                }
            }

            // A cloud-drive/HeyTap authenticator/sync adapter duplicates stock's
            // accountType and cloud sync is a removed feature (no INTERNET). Measured:
            // no authenticator/sync service is declared on 17.2.4, so this loop is a
            // guard, not a counted cut — it disables any that appears rather than
            // asserting a count this build does not have.
            for (service in manifest.elements("service")) {
                val actions = service.getElementsByTagName("action")
                val isAuthOrSync = (0 until actions.length).any {
                    (actions.item(it) as Element).getAttribute("android:name") in
                        setOf("android.accounts.AccountAuthenticator", "android.content.SyncAdapter")
                }
                if (isAuthOrSync) {
                    service.setAttribute("android:enabled", "false")
                    log.info("Privacy: disabled authenticator/sync service ${service.getAttribute("android:name")}")
                }
            }

            // <queries> visibility for the telemetry providers/packages cut in bytecode
            // below. Measured on 17.2.4: 2 provider elements (statistics provider, DRS
            // track) and 6 telemetry package entries (DRS, metis, pantanal.ums, utrace
            // agent, htms, mcs). Every other <queries> entry (file manager, OCR, AI unit,
            // account packages, documents UI, stock package itself) is left as declared —
            // queries are not renamed and only the telemetry visibility is removed.
            val telemetryAuthorities = setOf(
                "com.oplus.statistics.provider",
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
                "com.oplus.framework.network.drs", "com.oplus.metis",
                "com.oplus.pantanal.ums", "com.oplus.utrace.agent",
                "com.heytap.htms", "com.heytap.mcs",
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
                throw PatchException("expected 2 telemetry query authorities, found $removedAuthorities")
            }
            if (removedQueryPackages != 6) {
                throw PatchException("expected 6 telemetry query packages, found $removedQueryPackages")
            }
        }
        log.info(
            "Privacy: $removedPermissions permissions removed, $disabledComponents components disabled/removed, " +
                "INTERNET was present: $internetWasPresent, MANAGE_EXTERNAL_STORAGE kept: $manageExternalKept",
        )
        // ⚠ The pair is the design: all-files access is retained ONLY with INTERNET gone.
        // If either half does not hold on this manifest, fail loudly rather than ship
        // the dangerous half (or a clone that cannot scan for documents).
        if (!internetWasPresent) {
            throw PatchException("INTERNET permission not found — unexpected Documents build, re-audit first")
        }
        if (!manageExternalKept) {
            throw PatchException("MANAGE_EXTERNAL_STORAGE not found — unexpected Documents build, re-audit first")
        }
        // Measured on 17.2.4: 36 uses-permission entries removed (All-files kept),
        // 43 components disabled/deleted. Exact, loud — a wrong build fails instead
        // of half-applying.
        if (removedPermissions != 36) throw PatchException("expected 36 permissions removed, found $removedPermissions")
        if (disabledComponents != 43) throw PatchException("expected 43 cloud/AI/telemetry components, found $disabledComponents")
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
 * AI/cloud entry gates (BOS 1.0.40 button audit). The AI helper/summary/translate/chart
 * entries are runtime-gated, not layout-gated: AIInterface answers through the stock
 * com.oplus.aiunit binder and the speechassist aichat provider (document hand-off out of
 * the clone), and SDK$Aigc gates the Yozo option pages. The preview overflow cloud-disk
 * item uploads through the stock cloud service (clouddrive/a + SDK$CloudDiskShareManager),
 * bypassing no-INTERNET. Forcing every gate false / upload void makes the clone
 * deterministically offline regardless of whether the stock AI unit answers the renamed
 * package. Local viewing/editing/annotations/share/print and the user-initiated system
 * camera/OCR intents are untouched. Each cut asserts exactly one method on 17.2.4
 * (descriptors verified against the decoded smali).
 */
private fun BytecodePatchContext.returnExact(
    className: String,
    methodName: String,
    parameterTypes: String,
    returnType: String,
    instructions: String,
) {
    val matches = mutableClassDefByOrNull(className)?.methods?.filter {
        it.name == methodName && it.returnType == returnType &&
            it.parameterTypes.joinToString("") == parameterTypes
    } ?: throw PatchException("$className not found for $methodName cut")
    if (matches.size != 1) {
        throw PatchException(
            "expected 1 $className.$methodName($parameterTypes)$returnType, found ${matches.size}",
        )
    }
    val method = matches.single()
    if (method.implementation == null) {
        throw PatchException("$className.$methodName has no implementation")
    }
    method.addInstructions(0, instructions)
    log.info("Privacy: $className.$methodName gated off (AI/cloud entry disabled)")
}

private fun BytecodePatchContext.dropAiAndCloudGates() {
    val ctx = "Landroid/content/Context;"
    val ctxStr = "Landroid/content/Context;Ljava/lang/String;"
    val ai = "Landes/oplus/documentsreader/aidepend/impl/AIInterface;"
    returnExact(ai, "u", ctxStr, "Ljava/lang/Boolean;",
        "sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;\nreturn-object v0")
    returnExact(ai, "o", ctxStr, "Z", "const/4 v0, 0x0\nreturn v0")
    returnExact(ai, "e", ctxStr, "Z", "const/4 v0, 0x0\nreturn v0")
    returnExact(ai, "d", ctx, "Z", "const/4 v0, 0x0\nreturn v0")
    val aigc = "Lcom/yozo/oplus/SDK\$Aigc;"
    returnExact(aigc, "getAigcEnabled", "Ljava/lang/String;", "Ljava/lang/Boolean;",
        "sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;\nreturn-object v0")
    returnExact(aigc, "isSupportTranslate", ctx, "Z", "const/4 v0, 0x0\nreturn v0")
    returnExact(aigc, "isSupportSummary", ctx, "Z", "const/4 v0, 0x0\nreturn v0")
    returnExact(aigc, "isAiKitSupport", ctx, "Z", "const/4 v0, 0x0\nreturn v0")
    returnExact(aigc, "isWisAnswerEnabled", "", "Z", "const/4 v0, 0x0\nreturn v0")
    val cloudDrive = "Landes/oplus/documentsreader/clouddrive/a;"
    returnExact(cloudDrive, "a", "", "Z", "const/4 v0, 0x0\nreturn v0")
    returnExact(cloudDrive, "b", "Landroid/content/Context;Ljava/util/ArrayList;", "V", "return-void")
    val cloudDisk = "Lcom/yozo/oplus/SDK\$CloudDiskShareManager;"
    returnExact(cloudDisk, "isSupportCloudDisk", "Landroid/app/Activity;", "Z",
        "const/4 v0, 0x0\nreturn v0")
    returnExact(cloudDisk, "uploadFiles", "Landroid/app/Activity;Ljava/util/ArrayList;", "V",
        "return-void")
}

/**
 * DRS OplusTrack (com.oplus.drs.*, 60 defined classes) is the only statistics SDK
 * generation in this build (measured): every agent funnels into
 * SimplerRouter.addTrackEvent (13 invoke sites), dispatching to ContentProviderRecorder
 * (content://com.oplus.statistics.provider) and an obfuscated service recorder; cutting
 * the funnel and the provider recorder closes both.
 * The older com.oplus.statistics.record.ProxyRecorder the prepared draft cut via the
 * shared dropOplusTrackEvents() does NOT exist here (no com/oplus/statistics/ classes,
 * no ProxyRecorder ref) — that call would have thrown and failed the whole patch.
 * Seedling likewise: no com.oplus.seedling classes, no uploadBusinessTrack/
 * uploadTechTrack refs; the pantanal code present is the seedling file-share provider,
 * kept. Absent channels get no invented cuts.
 * Office-engine signature checks: no evidence in the audit watch refs — checkSignature
 * refs are BouncyCastle only (PDF signature verification, a keep feature), and there are
 * no getSigningInfo/signingInfo refs. getPackageInfo has 92 invoke sites (flags
 * unmeasured; some could request signatures). If the Yozo engine binds its licence to
 * package+signature, editing may degrade in the clone — device test decides, and there
 * is no honest patch-side spoof for it.
 */
private fun BytecodePatchContext.dropDrsTrackEvents() {
    val params = "Landroid/content/Context;Ljava/lang/String;Lcom/oplus/drs/statistics/data/TrackEvent;"
    dropHandOff("Lcom/oplus/drs/statistics/record/SimplerRouter;", "addTrackEvent", params)
    dropHandOff("Lcom/oplus/drs/statistics/record/ContentProviderRecorder;", "addTrackEvent", params)
}

/**
 * com.heytap.statistics.NearMeStatistics is ColorOS framework code, not in the APK, so
 * there is no SDK method to cut. Morphe-visible count on 17.2.4: exactly 2 call
 * sites of onBaseEvent (static dex audit counted 1; local patch reproduction
 * 2026-12-24 found 2 — the Morphe count is the assertion). The invoke becomes a nop (void return, no move-result to fix up).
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
 * No trackers, no cloud: INTERNET and cleartext gone, all-files/legacy storage, mic,
 * install-packages, overlay and vendor permissions gone (documents open via VIEW/EDIT
 * intent grants and the system picker/SAF; the editor is in-APK), AI
 * summarize/chat/writing, cloud fonts, cloud translate, HeyTap account, feedback,
 * questionnaire and ads components disabled or deleted, auto-backup off, and every
 * measured binder hand-off to OPPO's statistics providers returns at once or is removed
 * at the call site (DRS SimplerRouter + ContentProviderRecorder, 2 NearMeStatistics
 * calls). Measured cloud/AI hosts (tcs-convert-cn.heytapmobi.com, aip-gw-cn.allawntech.com,
 * iwisdom.apps.coloros.com, fanyidoc.cdn.bcebos.com, feedback heytapmobi hosts) die
 * with INTERNET; no host-literal rewriting is needed or done.
 * What dies with it, by design: HeyTap account/cloud save, AI summarize/translate/
 * writing, cloud fonts, cloud format conversion, feedback/questionnaire, voice
 * annotation, self-update, and any broad-storage "all documents" scan (picker/SAF
 * opening remains; all-files is the flagged conscious exception if device test proves
 * it core — only ever paired with NO INTERNET).
 * Kept working by design: local PDF/Office/text viewing and editing, annotations,
 * in-document search, local conversion, share/export, password-document unlock.
 * Residual channels, stated plainly: explicit binder hand-offs to stock OCR/AI-unit/
 * speech-assist services if the user invokes those features (their components are not
 * in this APK to disable), and the accessibility SimulateClickService left enabled.
 * Risks: SDK init paths that assume their provider exists may throw on first launch;
 * Yozo licence/signature binding may degrade editing. Device testing decides
 * (rollback: uninstall clone, stock untouched).
 */
@Suppress("unused")
val privacyPatch = bytecodePatch(
    name = "Remove trackers and network access",
    description = "No INTERNET, no telemetry/cloud/AI components; local viewing/editing and document scan/search stay. " +
        "⚠ MANAGE_EXTERNAL_STORAGE (all-files access) kept ONLY because INTERNET is removed in this same patch — " +
        "grant it in Settings > Special access > All files access; never re-add INTERNET to this clone. " +
        "ACCESS_NETWORK_STATE kept (connectivity state only; bundled SDK init crashes without it). " +
        "AI helper/summary/translate and cloud-disk upload gates forced off: they hand documents to stock AI/cloud services outside the clone.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_DOCUMENTS_CN)
    dependsOn(manifestPrivacyPatch)

    execute {
        dropAiAndCloudGates()
        dropDrsTrackEvents()
        dropNearMeStatisticsCalls()
    }
}
