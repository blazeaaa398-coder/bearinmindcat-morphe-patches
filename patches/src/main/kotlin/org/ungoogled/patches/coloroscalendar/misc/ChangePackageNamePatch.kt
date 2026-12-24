package org.ungoogled.patches.coloroscalendar.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.coloroscalendar.ColorOsCalendarConstants.COMPATIBILITY_COLOROS_CALENDAR
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "com.coloros.calendar"

private val log = java.util.logging.Logger.getLogger("ColorOSCalendar")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other gets the new
 * package in front. Measured on 17.9.0: 37 application providers carrying 37 authority entries
 * (36 unique; CloudAcrossProcDataProvider is declared twice with the same authority), authorities
 * also outside the package (com.coloros.providers.calendar, com.coloros.task,
 * com.android.calendar.* card/search authorities). The manifest's 5 further <provider> elements
 * sit inside <queries> — visibility declarations for other apps' authorities
 * (com.heytap.htms.BinderProvider, com.oplus.statistics.provider, DCC track) — and are not renamed:
 * they name other packages, and the audit's original "42 providers" count conflated the two.
 * NOTE: com.android.calendar.* authorities are this app's own card/search providers, not the system
 * CalendarProvider authority (com.android.calendar itself, which no provider here claims) — they move too,
 * otherwise install beside stock dies on conflicting provider. Google sync is unaffected: it lives in the
 * separate system CalendarProvider and Google's sync adapter.
 */
private fun moved(value: String, new: String): String = when {
    value == STOCK_PACKAGE -> new
    value.startsWith("$STOCK_PACKAGE.") -> new + value.substring(STOCK_PACKAGE.length)
    else -> "$new.$value"
}

private val PERMISSION_ATTRIBUTES = listOf("android:permission", "android:readPermission", "android:writePermission")
private val DECLARATIONS = setOf("permission", "permission-group", "permission-tree")

/**
 * Installs ColorOS Calendar beside the stock system app under its own package name. Same-package install over
 * stock is impossible (different signer, system app), so everything Android requires to be unique moves:
 * the package, all 37 provider authority entries, the 2 declared permissions
 * (calendar.permission.COMPONENT_SAFE_PROTECT, com.coloros.calendar.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION)
 * and their uses/guards, launcher shortcut target packages, and in code the literals of those names
 * (dex: com.coloros.calendar x464 raw, content://com.coloros... x43 hardcoded URIs).
 * Component class names (com.android.calendar.* x3450) stay: classes do not move.
 * The account authenticator/sync adapter (accountType com.coloros.calendar.subscription) is NOT renamed here:
 * renaming the account type orphans existing subscription accounts; leaving it duplicates stock's authenticator.
 * PrivacyPatch disables that authenticator service instead (subscriptions are a removed CN feature).
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS Calendar under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALENDAR)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.coloroscalendar",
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
                    if (root.getAttribute("package") != old) throw PatchException("not ColorOS Calendar's manifest")
                    root.setAttribute("package", new)
                    manifest.elements("original-package").forEach { it.parentNode.removeChild(it) }

                    val own = manifest.elements("*").filter { it.tagName in DECLARATIONS }
                        .map { it.getAttribute("android:name") }.toSet()
                    if (own.isEmpty()) throw PatchException("no permission of its own in the manifest")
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
                // Measured against 17.9.0 (and confirmed on device, Morphe Manager 2.12.0): 37 application
                // providers, 37 authority entries, 36 unique, 2 declared permissions. The 5 <queries>
                // provider declarations are other apps' authorities and stay. Compatibility is pinned to
                // 17.9.0, so exact counts are the wrong-build guard.
                if (authorities != 37 || uniqueAuthorities != 36) {
                    throw PatchException(
                        "package rename found $authorities authority entries ($uniqueAuthorities unique), expected 37 (36 unique)",
                    )
                }
                if (permissions != 2) throw PatchException("package rename found $permissions permissions, expected 2")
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
