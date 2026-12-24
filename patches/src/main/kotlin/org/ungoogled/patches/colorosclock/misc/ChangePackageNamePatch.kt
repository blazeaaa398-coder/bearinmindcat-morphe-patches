package org.ungoogled.patches.colorosclock.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosclock.ColorOsClockCnConstants.COMPATIBILITY_COLOROS_CLOCK_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "com.coloros.alarmclock"

private val log = java.util.logging.Logger.getLogger("ColorOSClockCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other gets the new
 * package in front. Measured on CN 17.9.2: 25 application providers carrying 25 authority entries, all
 * unique, authorities also outside the package (com.oplus.alarmclock.*, com.oplus.alarm.provider.widget,
 * com.coloros.alarmclock.fileprovider, androidx-startup, epona/tingle). Declared permissions include
 * com.oplus.alarmclock.permission.* twins of the com.coloros.* ones — both move, so no other ColorOS app
 * can claim or be granted the clone's guards.
 * The 1 further <provider> element sits inside <queries> — a visibility declaration for other apps'
 * telemetry authorities (com.oplus.framework.network.drs.sdk.track, com.oplus.statistics.provider,
 * com.oplus.statistics.support.provider) — and is NOT renamed: it names other packages, and
 * PrivacyPatch removes it. Only providers whose parent is <application> move.
 */
private fun moved(value: String, new: String): String = when {
    value == STOCK_PACKAGE -> new
    value.startsWith("$STOCK_PACKAGE.") -> new + value.substring(STOCK_PACKAGE.length)
    else -> "$new.$value"
}

private val PERMISSION_ATTRIBUTES = listOf("android:permission", "android:readPermission", "android:writePermission")
private val DECLARATIONS = setOf("permission", "permission-group", "permission-tree")

/**
 * Installs ColorOS Clock (CN) beside the stock system app under its own package name. Same-package
 * install over stock is impossible (different signer, system app), so everything Android requires to be
 * unique moves: the package, all 25 provider authorities, the 10 declared permissions
 * (ACCESS_PROVIDER / ACCESS_ADD_CITY / ACCESS_CLOCK_PLATFORM / ACCESS_CLOCK_RECEIVER_PLATFORM /
 * DATA_BACKUP_SAFE in com.coloros.* and com.oplus.* spellings, plus
 * DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION) and their uses/guards, launcher shortcut target packages,
 * and in code the literals of those names (dex measured on CN 17.9.2:
 * content://com.coloros.alarmclock.alarmclock x15, content://com.oplus.alarmclock.alarmclock x3,
 * content://com.coloros.alarmclock.ai and …dial_clock_cities x1 each).
 * The single original-package element (com.oplus.alarmclock) is dropped, and there is no
 * android:sharedUserId to move (measured absent; asserted, because a shared user id would need
 * different handling).
 * Component class names (com.oplus.alarmclock.*, activity-alias com.coloros.alarmclock.AlarmClock) stay:
 * class names are unique per package, and the clone is a different package. Intent action strings
 * (com.coloros.alarmclock.SET_ALARM etc.) also stay — renaming them in dex but not in manifest intent
 * filters would break internal matching; vendor senders are kept out by the renamed signature guards
 * and by PrivacyPatch disabling the vendor entry points instead.
 * Alarm data does NOT migrate: the clone starts with no alarms/timers/world-clock cities. Stock keeps
 * ringing until its alarms are switched off by hand — do that only after the clone is proven.
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS Clock (CN) under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CLOCK_CN)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.colorosclock",
        title = "Package name",
        description = "Must be a valid Android package name.",
        required = true,
    ) {
        it != null && it != STOCK_PACKAGE && it.matches(Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$"))
    }

    dependsOn(
        resourcePatch(description = "Moves the manifest to the new package name.") {
            execute {
                val old = STOCK_PACKAGE
                val new = packageName.value!!
                renamed.clear()
                var authorities = 0
                val authorityNames = mutableListOf<String>()
                var permissions = 0

                document("AndroidManifest.xml").use { manifest ->
                    val root = manifest.documentElement
                    if (root.getAttribute("package") != old) throw PatchException("not ColorOS Clock's manifest")
                    if (root.hasAttribute("android:sharedUserId")) {
                        throw PatchException("manifest declares android:sharedUserId, which this rename does not handle")
                    }
                    root.setAttribute("package", new)
                    val originalPackages = manifest.elements("original-package")
                    if (originalPackages.size != 1 ||
                        originalPackages.single().getAttribute("android:name") != "com.oplus.alarmclock"
                    ) {
                        throw PatchException(
                            "expected 1 original-package com.oplus.alarmclock, found " +
                                originalPackages.map { it.getAttribute("android:name") },
                        )
                    }
                    originalPackages.forEach { it.parentNode.removeChild(it) }

                    val own = manifest.elements("*").filter { it.tagName in DECLARATIONS }
                        .map { it.getAttribute("android:name") }.toSet()
                    own.forEach { renamed[it] = moved(it, new) }
                    permissions = own.size
                    for (element in manifest.elements("*")) {
                        val attributes = when (element.tagName) {
                            in DECLARATIONS, "uses-permission", "uses-permission-sdk-23" ->
                                listOf("android:name", "android:permissionGroup")
                            else -> PERMISSION_ATTRIBUTES
                        }
                        for (attribute in attributes) {
                            val value = element.getAttribute(attribute)
                            if (value in own) element.setAttribute(attribute, renamed.getValue(value))
                        }
                    }

                    val application = manifest.elements("application").single()
                    for (provider in manifest.elements("provider").filter { it.parentNode == application }) {
                        val list = provider.getAttribute("android:authorities").split(';').filter { it.isNotBlank() }
                        list.forEach { renamed[it] = moved(it, new); authorities++; authorityNames += it }
                        provider.setAttribute("android:authorities", list.joinToString(";") { renamed.getValue(it) })
                    }
                    // The <queries> provider names other apps' telemetry authorities; it must still be
                    // there, unrenamed, for PrivacyPatch to remove (exact measured set).
                    val queryAuthorities = manifest.elements("provider")
                        .filter { (it.parentNode as? Element)?.tagName == "queries" }
                        .flatMap { it.getAttribute("android:authorities").split(';') }
                        .map { it.trim() }.filter { it.isNotEmpty() }
                    val expectedQueryAuthorities = setOf(
                        "com.oplus.framework.network.drs.sdk.track",
                        "com.oplus.statistics.provider",
                        "com.oplus.statistics.support.provider",
                    )
                    if (queryAuthorities.toSet() != expectedQueryAuthorities || queryAuthorities.size != 3) {
                        throw PatchException("unexpected <queries> provider authorities: $queryAuthorities")
                    }
                    if (renamed.values.any { it == old }) throw PatchException("a declared name did not move")

                    // Meta-data / categories that are exactly the stock package name name the app itself.
                    for (element in manifest.elements("meta-data") + manifest.elements("category")) {
                        for (attribute in listOf("android:value", "android:name")) {
                            if (element.getAttribute(attribute) == old) element.setAttribute(attribute, new)
                        }
                    }
                }

                var shortcuts = 0
                decode("res/xml", "res/xml-*")
                val res = this["res"]
                for (dir in res.listFiles()!!.filter { it.isDirectory && (it.name == "xml" || it.name.startsWith("xml-")) }) {
                    for (file in dir.listFiles()!!.filter { it.name.endsWith(".xml") }) {
                        if ("\"$old\"" !in file.readText()) continue
                        document("res/${dir.name}/${file.name}").use { xml ->
                            for (element in xml.elements("*")) {
                                if (element.getAttribute("android:targetPackage") == old) {
                                    element.setAttribute("android:targetPackage", new)
                                    shortcuts++
                                }
                            }
                        }
                    }
                }

                val uniqueAuthorities = authorityNames.toSet().size
                log.info(
                    "Package rename: $authorities authority entries ($uniqueAuthorities unique) " +
                        "${authorityNames.sorted()}, $permissions permissions, $shortcuts shortcut targets",
                )
                // Measured on CN 17.9.2: 25 application providers, 25 authority entries, 25 unique,
                // 10 declared permissions, no sharedUserId. Compatibility is pinned to 17.9.2, so
                // exact counts are the wrong-build guard.
                if (authorities != 25 || uniqueAuthorities != 25) {
                    throw PatchException(
                        "package rename found $authorities authority entries ($uniqueAuthorities unique), " +
                            "expected 25 (25 unique)",
                    )
                }
                if (permissions != 10) throw PatchException("package rename found $permissions permissions, expected 10")
            }
        },
    )

    execute {
        fun rename(s: String): String? {
            renamed[s]?.let { return it }
            if (s.startsWith("content://")) {
                val rest = s.removePrefix("content://")
                val hit = renamed.keys.filter { rest == it || rest.startsWith("$it/") }.maxByOrNull { it.length }
                    ?: return null
                return "content://" + renamed.getValue(hit) + rest.substring(hit.length)
            }
            return null
        }
        val literals = rewriteStringLiterals(::rename)
        log.info("Package rename: $literals authority and permission literals moved")
        if (literals == 0) throw PatchException("no authority literals found to move")
    }
}
