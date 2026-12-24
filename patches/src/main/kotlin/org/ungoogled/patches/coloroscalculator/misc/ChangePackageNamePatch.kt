package org.ungoogled.patches.coloroscalculator.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.coloroscalculator.ColorOsCalculatorCnConstants.COMPATIBILITY_COLOROS_CALCULATOR_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "com.coloros.calculator"

private val log = java.util.logging.Logger.getLogger("ColorOSCalculatorCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other gets the new
 * package in front. Measured on CN 17.4.4: 10 application providers carrying 10 authority entries
 * (9 unique; com.android.calculator2.card is declared twice, export + domestic lock-screen card),
 * authorities mostly outside the package (com.android.calculator2.calculator/.currency/.unit/.card,
 * com.coloros.calculator itself for settings search, .androidx-startup, .epona/.oplus.epona, .tingle).
 * The com.android.calculator2.* authorities MUST move even though they look like AOSP names: stock owns
 * them, and a clone claiming them fails install with INSTALL_FAILED_CONFLICTING_PROVIDER.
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
 * Installs ColorOS Calculator (CN) beside the stock system app under its own package name. Same-package
 * install over stock is impossible (different signer, system app), so everything Android requires to be
 * unique moves: the package, all 10 provider authority entries (9 unique), the 1 declared permission
 * (com.coloros.calculator.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION) and its uses/guards, launcher
 * shortcut target packages, and in code the literals of those names (dex measured on CN 17.4.4:
 * content://com.android.calculator2.unit x18, content://com.android.calculator2.currency x7).
 * The single original-package element (com.android.calculator2) is dropped, and there is no
 * android:sharedUserId to move (measured absent; asserted, because a shared user id would need
 * different handling).
 * Component class names (com.android.calculator2.*) stay: class names are unique per package, and the
 * clone is a different package. Intent action strings (coloros.intent.action.EXCHANGE_RATE, the
 * unit-convert actions) also stay — renaming them in dex but not in manifest intent filters would
 * break internal matching; vendor senders are kept out by PrivacyPatch unexporting the
 * assistant-facing activities instead.
 * History/settings do NOT migrate: the clone starts empty. Stock stays untouched as fallback.
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS Calculator (CN) under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALCULATOR_CN)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.coloroscalculator",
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
                    if (root.getAttribute("package") != old) throw PatchException("not ColorOS Calculator's manifest")
                    if (root.hasAttribute("android:sharedUserId")) {
                        throw PatchException("manifest declares android:sharedUserId, which this rename does not handle")
                    }
                    root.setAttribute("package", new)
                    val originalPackages = manifest.elements("original-package")
                    if (originalPackages.size != 1 ||
                        originalPackages.single().getAttribute("android:name") != "com.android.calculator2"
                    ) {
                        throw PatchException(
                            "expected 1 original-package com.android.calculator2, found " +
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
                // Measured on CN 17.4.4: 10 application providers, 10 authority entries, 9 unique
                // (com.android.calculator2.card twice), 1 declared permission, no sharedUserId.
                // Compatibility is pinned to 17.4.4, so exact counts are the wrong-build guard.
                if (authorities != 10 || uniqueAuthorities != 9) {
                    throw PatchException(
                        "package rename found $authorities authority entries ($uniqueAuthorities unique), " +
                            "expected 10 (9 unique)",
                    )
                }
                if (permissions != 1) throw PatchException("package rename found $permissions permissions, expected 1")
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
