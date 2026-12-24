package org.ungoogled.patches.colorosgallery

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * CN ColorOS Gallery lives in its own constants file/object because this directory already
 * carries the upstream OnePlus Photos target: ColorOsGalleryConstants /
 * COMPATIBILITY_COLOROS_GALLERY (com.oneplus.gallery 16.45.2 / 15.33.40, verified in the
 * fork via the GitHub API). Reusing that object or file name would collide; the patch
 * classes under misc/ (changePackageNamePatch / privacyPatch / noHieroglyphsPatch) do not
 * collide with upstream's enableNonColorOsPatch / removeTelemetryPatch in the same package.
 */
object ColorOsGalleryCnConstants {
    /**
     * ColorOS Gallery ("Photos") 17.31.8 [CN], com.coloros.gallery3d, versionCode 17031008,
     * single arm64-v8a APK, minSdk 34, targetSdk 36 — measured from the audited APK
     * (aapt2 badging/xmltree/resources + dex audit, audit/gallery-audit.json), not carried
     * over from any other build. The same version name also exists as an [IN] build; this
     * target is the CN build only. Pinned to the single audited version: the patches assert
     * exact manifest/dex counts measured on this build (39 provider authorities, 8 declared
     * permissions, 4 NearMeStatistics call sites, …), so a different build fails loudly
     * instead of being half-patched. appIconColor is cosmetic and was not sampled from the
     * stock icon.
     */
    val COMPATIBILITY_COLOROS_GALLERY_CN = Compatibility(
        name = "ColorOS Gallery (CN)",
        packageName = "com.coloros.gallery3d",
        apkFileType = ApkFileType.APK,
        appIconColor = 0xF5533D,
        targets = listOf(
            AppTarget(version = "17.31.8", minSdk = 34, description = "CN build, audited 17031008"),
        ),
    )
}
