package org.ungoogled.patches.colorosweather2.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosweather2.ColorOsWeatherCnConstants.COMPATIBILITY_COLOROS_WEATHER_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "com.coloros.weather2"

/**
 * The companion Weather Services app. References to it (package literals, its permissions,
 * bind intents, and the <queries> entries for it) are deliberately NOT renamed: it stays stock,
 * keeps feeding AOD/launcher/calendar, and the clone must not pretend to be it. Measured on
 * 17.15.200: dex strings name its provider authority com.coloros.weather.service.provider.data
 * 12 times (plus com.oplusos./com.oplus. variants), so forecast data may be read from the
 * companion over binder rather than fetched directly — whether it answers a re-signed clone
 * is a device-test question (see REPORT.md). <queries> is not renamed at all, including the
 * entry naming com.coloros.weather2 itself: the clone stays able to see stock/companion.
 */
private const val COMPANION_PACKAGE = "com.coloros.weather.service"

private val log = java.util.logging.Logger.getLogger("ColorOSWeatherCN")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other
 * gets the new package in front. Same rule as the ColorOS Calendar clone. Authorities outside
 * the package (statistics/file providers, widget authorities) move too, otherwise install
 * beside stock dies on conflicting provider. The companion's own authorities are not declared
 * by this app, so they never enter [renamed] and are never rewritten.
 */
private fun moved(value: String, new: String): String = when {
    value == STOCK_PACKAGE -> new
    value.startsWith("$STOCK_PACKAGE.") -> new + value.substring(STOCK_PACKAGE.length)
    else -> "$new.$value"
}

private val PERMISSION_ATTRIBUTES = listOf("android:permission", "android:readPermission", "android:writePermission")
private val DECLARATIONS = setOf("permission", "permission-group", "permission-tree")

/**
 * Installs ColorOS Weather (CN) beside the stock system app under its own package name.
 * Same-package install over stock is impossible (different signer, system app; ColorOS also
 * rejects non-OPPO-signed com.coloros.* packages — proven with OPPO Calendar), so everything
 * Android requires to be unique moves: the package, all provider authorities (incl. widget
 * providers), declared permissions and their uses/guards, launcher shortcut target packages,
 * and in code the literals of those names plus content:// URIs built on them.
 * Component class names (com.oplus.weather.*) stay: classes do not move.
 * Bare "com.coloros.weather2" literals in code are left alone (Calendar parity): measured
 * exactly 1 such string in the dex string table. It may be a self-reference, a check against
 * stock, or a request-signing input (the APK ships libcomm-sign-lib.so); which is unmeasured.
 * Do not "fix" it blind — if the API signs with the package name, leaving it is what keeps
 * the forecast working, and if it is a self-check, the clone sees stock instead of itself.
 * Widgets: the clone's AppWidget providers are new widgets; stock widgets stay stock and
 * must be replaced by hand. AOD/lockscreen/launcher weather cards bind stock +
 * com.coloros.weather.service, not the clone — see REPORT.md.
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS Weather under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_WEATHER_CN)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.colorosweather",
        title = "Package name",
        description = "Must be a valid Android package name.",
        required = true,
    ) {
        it != null && it != STOCK_PACKAGE && it != COMPANION_PACKAGE &&
            it.matches(Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$"))
    }

    dependsOn(
        resourcePatch(description = "Moves the manifest to the new package name.") {
            execute {
                val old = STOCK_PACKAGE
                val new = packageName.value!!
                renamed.clear()
                var authorities = 0
                var permissions = 0

                document("AndroidManifest.xml").use { manifest ->
                    val root = manifest.documentElement
                    if (root.getAttribute("package") != old) throw PatchException("not ColorOS Weather's manifest")
                    // Measured on 17.15.200: no android:sharedUserId. A clone cannot share the
                    // stock UID, so its presence means a different build than audited.
                    if (root.hasAttribute("android:sharedUserId")) {
                        throw PatchException("unexpected android:sharedUserId; re-audit before renaming")
                    }
                    root.setAttribute("package", new)
                    manifest.elements("original-package").forEach { it.parentNode.removeChild(it) }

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
                        list.forEach { renamed[it] = moved(it, new); authorities++ }
                        provider.setAttribute("android:authorities", list.joinToString(";") { renamed.getValue(it) })
                    }
                    if (renamed.values.any { it == old }) throw PatchException("a declared name did not move")
                    if (renamed.keys.any { it == COMPANION_PACKAGE }) {
                        throw PatchException("companion authority declared by Weather itself; re-audit before renaming")
                    }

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

                log.info("Package rename: $authorities authorities, $permissions permissions, $shortcuts shortcut targets")
                // Measured on 17.15.200 (audit/weather-audit.json): 20 provider authority
                // entries, all unique (15 under com.coloros.weather2.*, 5 under
                // com.oplus.weather*), and exactly 1 declared permission
                // (com.coloros.weather2.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION).
                // Exact counts, so a wrong APK fails loudly instead of half-renaming.
                if (authorities != 20) throw PatchException("expected 20 provider authorities, found $authorities")
                if (permissions != 1) throw PatchException("expected 1 declared permission, found $permissions")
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
