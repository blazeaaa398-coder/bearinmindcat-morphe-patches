package org.ungoogled.patches.colorosfilemanager

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * Named with the same Cn suffix as the Gallery target for consistency. There is no upstream
 * collision in this directory: upstream My Files lives under colorosmyfiles
 * (ColorOsMyFilesConstants / COMPATIBILITY_COLOROS_MY_FILES, com.oneplus.filemanager
 * 16.12.4, verified in the fork via the GitHub API), and no colorosfilemanager directory
 * exists upstream.
 */
object ColorOsFileManagerCnConstants {
    /**
     * ColorOS File Manager ("My Files") 17.14.0 [CN], com.coloros.filemanager, versionCode
     * 17014000, single arm64-v8a APK, minSdk 29, targetSdk 37 — measured from the audited
     * APK (aapt2 badging/xmltree/resources + dex audit, audit/filemanager-audit.json). The
     * same version name also exists as an [IN] build; this target is the CN build only.
     * Pinned to the single audited version: the patches assert exact manifest/dex counts
     * measured on this build (41 provider authorities, 3 declared permissions, 4
     * NearMeStatistics call sites, …), so a different build fails loudly instead of being
     * half-patched. appIconColor is cosmetic and was not sampled from the stock icon.
     */
    val COMPATIBILITY_COLOROS_FILE_MANAGER_CN = Compatibility(
        name = "ColorOS File Manager (CN)",
        packageName = "com.coloros.filemanager",
        apkFileType = ApkFileType.APK,
        appIconColor = 0xF5A623,
        targets = listOf(
            AppTarget(version = "17.14.0", minSdk = 29, description = "CN build, audited 17014000"),
        ),
    )
}
