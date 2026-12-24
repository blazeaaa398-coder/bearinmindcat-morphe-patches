package org.ungoogled.patches.coloroscalculator

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * CN ColorOS Calculator, kept apart from the upstream OnePlus Calculator patches that already live in
 * this directory (ColorOsCalculatorConstants, com.oneplus.calculator 17.0.0): same directory and
 * package, different object/val names, so both patch sets compile side by side and Morphe only offers
 * each set for its own package.
 */
object ColorOsCalculatorCnConstants {
    /**
     * ColorOS Calculator CN 17.4.4 (com.coloros.calculator, versionCode 17004004), single noarch APK,
     * minSdk 30, targetSdk 37. Pinned to the audited CN build only (20,319,238 bytes,
     * sha256 4b0735f9…83f4): the manifest counts, component markers and string counts asserted by the
     * patches below were measured against this exact APK, so no other version (and no Global proxy)
     * is an accepted target.
     */
    val COMPATIBILITY_COLOROS_CALCULATOR_CN = Compatibility(
        name = "ColorOS Calculator (CN)",
        packageName = "com.coloros.calculator",
        apkFileType = ApkFileType.APK,
        appIconColor = 0xF57C00,
        targets = listOf(
            AppTarget(version = "17.4.4", minSdk = 30, description = "audited CN build 17004004"),
        ),
    )
}
