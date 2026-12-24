package org.ungoogled.patches.colorosweather2

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object ColorOsWeatherCnConstants {
    /**
     * ColorOS Weather CN 17.15.200 (com.coloros.weather2), measured on the exact APK
     * (audit/weather-audit.json): versionCode 17015200, minSdk 28, targetSdk 37, arm64-v8a,
     * 55,055,984 bytes, sha256 1cb13799e31e1aa174b16fd87744417923c458e9545809ee73a51592d393e669,
     * signer cert sha256 64aafaf1d5bc9155a9e417a849e4f8eda1d0d1341667c28ed7c443c76f820b9a.
     * NOT the OnePlus build net.oneplus.weather 17.6.30 the colorosweather patches target —
     * same com.oplus.weather codebase, different package, region and endpoints (the OnePlus
     * build's weather-server.allawnos.com does not appear in this APK's dex strings at all).
     * The directory is colorosweather2 (the stock package's last segment) because
     * colorosweather is taken by the OnePlus patches; the object is ColorOsWeatherCnConstants
     * so the two never collide by simple name either. Single pinned target: every count the
     * patches assert (20 authorities, 26 tracker components, 2 NearMeStatistics call sites,
     * 399 Han default strings) was measured on this build only.
     */
    val COMPATIBILITY_COLOROS_WEATHER_CN = Compatibility(
        name = "ColorOS Weather (CN)",
        packageName = "com.coloros.weather2",
        apkFileType = ApkFileType.APK,
        appIconColor = 0x3998FB,
        targets = listOf(
            AppTarget(version = "17.15.200", minSdk = 28, description = "CN build, measured APK (versionCode 17015200)"),
        ),
    )
}
