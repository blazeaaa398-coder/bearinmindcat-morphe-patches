package org.ungoogled.patches.coloroscalendar

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object ColorOsCalendarConstants {
    /**
     * ColorOS Calendar 17.9.0 (com.coloros.calendar, versionCode 17009000) is a single arm64 APK,
     * minSdk 29, targetSdk 37. Pinned to the audited build: R8 renames classes every build, and the
     * manifest counts asserted by the patches below were measured against this exact APK
     * (sha256 a0e2afd3…a51).
     */
    val COMPATIBILITY_COLOROS_CALENDAR = Compatibility(
        name = "ColorOS Calendar",
        packageName = "com.coloros.calendar",
        apkFileType = ApkFileType.APK,
        appIconColor = 0xEA3447,
        targets = listOf(
            AppTarget(version = "17.9.0", minSdk = 29, description = "audited build 17009000"),
        ),
    )
}
