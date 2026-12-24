package org.ungoogled.patches.colorosrecorder

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * CN ColorOS Recorder, kept apart from the upstream OnePlus Recorder target in this same package
 * (ColorOsRecorderConstants / COMPATIBILITY_COLOROS_RECORDER = com.oneplus.soundrecorder 16.17.6):
 * the CN build is a different package (com.coloros.soundrecorder), a different feature set (HeyTap
 * cloud sync, cloud transcription/AI summary, DRS OplusTrack) and a clone-beside-stock patch model,
 * not an enable-on-non-ColorOS port. Hence the Cn names and this separate file; nothing here may
 * reuse the upstream object or val name.
 */
object ColorOsRecorderCnConstants {
    /**
     * ColorOS Recorder 17.10.2 [CN] (com.coloros.soundrecorder, versionCode 17010002) is a single
     * arm64 APK, 56,707,858 bytes, minSdk 29, targetSdk 37, OPPO-signed (CN=AndroidTeam, O=OPPO),
     * sha256 9ba7c2cbb73f2659c6002c89fbc0f099ec40881282d11288b94c8c647f2fb561.
     * Pinned to the audited build only: the manifest counts, component markers, tracker call-site
     * counts and string counts asserted by the patches in misc/ were measured against this exact APK
     * (audit/recorder-audit.json). Any other version (including the same-version [IN] build) must be
     * re-audited before this pin moves.
     */
    val COMPATIBILITY_COLOROS_RECORDER_CN = Compatibility(
        name = "ColorOS Recorder (CN)",
        packageName = "com.coloros.soundrecorder",
        apkFileType = ApkFileType.APK,
        // Cosmetic only; not sampled from the stock launcher icon.
        appIconColor = 0xE5484D,
        targets = listOf(
            AppTarget(version = "17.10.2", minSdk = 29, description = "audited CN build 17010002"),
        ),
    )
}
