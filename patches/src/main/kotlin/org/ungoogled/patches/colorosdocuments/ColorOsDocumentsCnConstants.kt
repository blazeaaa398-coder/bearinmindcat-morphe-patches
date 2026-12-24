package org.ungoogled.patches.colorosdocuments

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object ColorOsDocumentsCnConstants {
    /**
     * ColorOS Documents CN 17.2.4 (andes.oplus.documentsreader), measured on the exact APK
     * (audit/documents-audit.json): versionCode 17002004, minSdk 35, targetSdk 37, arm64-v8a,
     * 125,847,755 bytes, sha256 d316ad7dcc422cf4afeaf0e4f85768a56da4027ed9230a2f7f3e9065818a671c,
     * signer cert sha256 b0a9bbfc05eee5e7d0a2c97c030586e15bb3301152078f54473bb82df6d8c818.
     *
     * This file deliberately sits beside the upstream ColorOsDocumentsConstants.kt in the same
     * colorosdocuments directory: upstream targets the same package at 17.1.26 ("OnePlus
     * Documents", international + China uploads). The CN clone patches must not overwrite or
     * extend that compatibility, so they carry their own object
     * (ColorOsDocumentsCnConstants / COMPATIBILITY_COLOROS_DOCUMENTS_CN), their own display
     * name, and a single pinned target, 17.2.4 — every count the patches assert (19
     * authorities, 43 cloud/AI/telemetry components, 1 NearMeStatistics call site, 659 Han
     * default strings) was measured on this build only. Morphe selects by package + version,
     * so 17.1.26 keeps the upstream patches and 17.2.4 gets these.
     */
    val COMPATIBILITY_COLOROS_DOCUMENTS_CN = Compatibility(
        name = "ColorOS Documents (CN)",
        packageName = "andes.oplus.documentsreader",
        apkFileType = ApkFileType.APK,
        appIconColor = 0x26B0F4,
        targets = listOf(
            AppTarget(version = "17.2.4", minSdk = 35, description = "CN build, measured APK (versionCode 17002004); needs Android 15 or newer"),
        ),
    )
}
