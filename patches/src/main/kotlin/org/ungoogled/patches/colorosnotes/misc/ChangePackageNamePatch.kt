package org.ungoogled.patches.colorosnotes.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosnotes.ColorOsNotesCnConstants.COMPATIBILITY_COLOROS_NOTES_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "com.coloros.note"

private val log = java.util.logging.Logger.getLogger("ColorOSNotesCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other gets the new
 * package in front. Measured on 17.1.0: 29 application providers carrying 29 authority entries (29 unique
 * attribute strings, 34 authority tokens once the ';'-joined ones are split — notesprovider also claims
 * com.nearme.note, sync also com.nearme.note.sync, the file provider claims four). Authorities outside the
 * package (com.nearme.note*, com.oplus.note.draganddrop) move too, otherwise install beside stock dies on
 * conflicting provider. The manifest's further <provider> elements sit inside <queries> — visibility
 * declarations for other apps' authorities (statistics/DCC/DRS track providers among them) — and are NOT
 * renamed: they name other packages. PrivacyPatch removes the telemetry ones from <queries> instead.
 */
private fun moved(value: String, new: String): String = when {
    value == STOCK_PACKAGE -> new
    value.startsWith("$STOCK_PACKAGE.") -> new + value.substring(STOCK_PACKAGE.length)
    else -> "$new.$value"
}

private val PERMISSION_ATTRIBUTES = listOf("android:permission", "android:readPermission", "android:writePermission")
private val DECLARATIONS = setOf("permission", "permission-group", "permission-tree")

/**
 * Installs ColorOS Notes (CN) beside the stock system app under its own package name
 * (org.ungoogled.colorosnotes). Same-package install over stock is impossible (different signer, system
 * app), so everything Android requires to be unique moves: the package, all 29 provider authority entries
 * (34 tokens), the 1 declared permission (com.coloros.note.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION,
 * signature) and its uses/guards, launcher shortcut target packages (xml/shortcuts exists in this build),
 * and in code the literals of those names (exact, authority/path and content://authority/path forms, plus
 * a literal that is exactly the stock package name — measured: that string occurs in the dex, and an
 * exact-match literal is a package reference, never a class name; leaving it would point the clone back
 * at stock). Component class names stay: classes do not move. Prefixed literals that are not declared
 * authorities/permissions (intent actions, account types) deliberately stay: duplicate actions are legal,
 * and PrivacyPatch disables the cloud/account components instead of renaming their account type.
 * Measured absences, asserted below rather than handled: no android:sharedUserId (a shared UID with stock
 * would be impossible for a re-signed clone, so its presence means a different build), no
 * permission-group/permission-tree, no stock-package android:process (only :exportpdf and :hlog) and no
 * taskAffinity equal to the stock package (theirs are com.oplus.note.*). The generic taskAffinity/process
 * moves are kept as guards; on the audited build they match nothing.
 * Data consequence, by design: the clone is a different UID with empty private storage. Stock notes,
 * folders, attachments and locked notes do NOT appear in it and cannot be read by it (private dir +
 * per-UID keystore). Export from stock / import into the clone is the migration path; see REPORT.md.
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS Notes (CN) under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_NOTES_CN)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.colorosnotes",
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
                var providers = 0
                val authorityEntries = mutableListOf<String>()
                val authorityTokens = mutableListOf<String>()
                var permissions = 0

                document("AndroidManifest.xml").use { manifest ->
                    val root = manifest.documentElement
                    if (root.getAttribute("package") != old) throw PatchException("not ColorOS Notes (CN)'s manifest")
                    if (root.hasAttribute("android:sharedUserId")) {
                        throw PatchException("android:sharedUserId present — not the audited 17.1.0 manifest")
                    }
                    root.setAttribute("package", new)
                    manifest.elements("original-package").forEach { it.parentNode.removeChild(it) }

                    // <queries> names other apps; snapshot it and prove the rename leaves it untouched.
                    fun queriesSnapshot(): List<String> =
                        manifest.elements("queries").flatMap { queries ->
                            (0 until queries.childNodes.length)
                                .map { queries.childNodes.item(it) }
                                .filterIsInstance<Element>()
                                .map {
                                    it.tagName + ":" + it.getAttribute("android:name") +
                                        ":" + it.getAttribute("android:authorities")
                                }
                        }
                    val queriesBefore = queriesSnapshot()

                    val own = manifest.elements("*").filter { it.tagName in DECLARATIONS }
                        .map { it.getAttribute("android:name") }.toSet()
                    if (own != setOf("$old.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")) {
                        throw PatchException("declared permissions $own, expected only the dynamic-receiver one")
                    }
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
                        if (element.getAttribute("android:taskAffinity") == old) {
                            element.setAttribute("android:taskAffinity", new)
                        }
                        val process = element.getAttribute("android:process")
                        if (process == old || process.startsWith("$old:")) {
                            element.setAttribute("android:process", new + process.substring(old.length))
                        }
                    }

                    val application = manifest.elements("application").single()
                    for (provider in manifest.elements("provider").filter { it.parentNode == application }) {
                        providers++
                        val entry = provider.getAttribute("android:authorities")
                        authorityEntries += entry
                        val list = entry.split(';').filter { it.isNotBlank() }
                        list.forEach { renamed[it] = moved(it, new); authorityTokens += it }
                        provider.setAttribute("android:authorities", list.joinToString(";") { renamed.getValue(it) })
                    }
                    if (renamed.values.any { it == old }) throw PatchException("a declared name did not move")
                    if (queriesSnapshot() != queriesBefore) {
                        throw PatchException("<queries> changed during package rename — it names other apps")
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

                log.info(
                    "Package rename: $providers providers, ${authorityEntries.size} authority entries " +
                        "(${authorityEntries.toSet().size} unique, ${authorityTokens.size} tokens, " +
                        "${authorityTokens.toSet().size} unique), $permissions permissions, " +
                        "$shortcuts shortcut targets",
                )
                // Measured against 17.1.0 (audit/notes-audit.json): 29 application providers, 29 authority
                // entries, 29 unique, 34 tokens, 34 unique, 1 declared permission, no sharedUserId.
                // Compatibility is pinned to 17.1.0, so exact counts are the wrong-build guard. This
                // assumes PrivacyPatch has not run first (it deletes 18 providers); PrivacyPatch
                // dependsOn this patch, which enforces the order.
                if (providers != 29 || authorityEntries.size != 29 || authorityEntries.toSet().size != 29 ||
                    authorityTokens.size != 34 || authorityTokens.toSet().size != 34
                ) {
                    throw PatchException(
                        "package rename found $providers providers, ${authorityEntries.size} authority " +
                            "entries (${authorityEntries.toSet().size} unique, ${authorityTokens.size} " +
                            "tokens), expected 29 providers / 29 entries (29 unique, 34 tokens)",
                    )
                }
                if (permissions != 1) throw PatchException("package rename found $permissions permissions, expected 1")
            }
        },
    )

    execute {
        fun rename(s: String): String? {
            if (s == STOCK_PACKAGE) return packageName.value!!
            renamed[s]?.let { return it }
            val authorityHit = renamed.keys
                .filter { s.startsWith("$it/") }
                .maxByOrNull { it.length }
            if (authorityHit != null) return renamed.getValue(authorityHit) + s.substring(authorityHit.length)
            if (s.startsWith("content://")) {
                val rest = s.removePrefix("content://")
                val hit = renamed.keys.filter { rest == it || rest.startsWith("$it/") }.maxByOrNull { it.length }
                    ?: return null
                return "content://" + renamed.getValue(hit) + rest.substring(hit.length)
            }
            return null
        }
        val literals = rewriteStringLiterals(::rename)
        log.info("Package rename: $literals package/authority/permission literals moved")
        // Measured: content:// literals for the notes/sync/file authorities and the exact stock package
        // string all occur in the dex, so zero rewrites means the rename map never reached the code.
        if (literals == 0) throw PatchException("no package or authority literals found to move")
    }
}
