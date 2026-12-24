package org.ungoogled.patches.colorosclock

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * CN ColorOS Clock, kept apart from the upstream OnePlus Clock patches that already live in this
 * directory (ColorOsClockConstants, com.oneplus.deskclock): same directory and package, different
 * object/val names, so both patch sets compile side by side and Morphe only offers each set for its
 * own package.
 */
object ColorOsClockCnConstants {
    /**
     * ColorOS Clock CN 17.9.2 (com.coloros.alarmclock, versionCode 17009002), single arm64 APK,
     * minSdk 28, targetSdk 37. Pinned to the audited CN build only (45,567,739 bytes,
     * sha256 b3cf3a35…ceef): the manifest counts, component markers, tracker call-site count and
     * string counts asserted by the patches below were measured against this exact APK, so no other
     * version (and no Global proxy) is an accepted target.
     */
    val COMPATIBILITY_COLOROS_CLOCK_CN = Compatibility(
        name = "ColorOS Clock (CN)",
        packageName = "com.coloros.alarmclock",
        apkFileType = ApkFileType.APK,
        appIconColor = 0x202124,
        targets = listOf(
            AppTarget(version = "17.9.2", minSdk = 28, description = "audited CN build 17009002"),
        ),
    )
}
