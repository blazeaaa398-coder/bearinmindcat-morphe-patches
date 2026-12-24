package org.ungoogled.patches.colorosrecorder.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosrecorder.ColorOsRecorderCnConstants.COMPATIBILITY_COLOROS_RECORDER_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "com.coloros.soundrecorder"

private val log = java.util.logging.Logger.getLogger("ColorOSRecorderCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other gets the new
 * package in front. Measured on 17.10.2: 26 application providers carrying 26 authority entries (26 unique,
 * no ';'-joined entries), several of them outside the package (com.multimedia.record.state.provider,
 * com.oplus.soundrecorder.*, com.soundrecorder.common.provider.*, the dragonfly/sellmode card providers).
 * Those move too, otherwise install beside stock dies on conflicting provider, and a shared authority would
 * let the clone answer for stock. The manifest's further <provider> elements sit inside <queries> —
 * visibility declarations for other apps' authorities (statistics/DCC/DRS track providers) — and are NOT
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
 * Installs ColorOS Recorder (CN) beside the stock system app under its own package name
 * (org.ungoogled.colorosrecorder). Same-package install over stock is impossible (different signer, system
 * app), so everything Android requires to be unique moves: the package, all 26 provider authorities
 * (FileProvider included, so share intents hand out clone URIs, not stock ones), the 1 declared permission
 * (com.coloros.soundrecorder.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION, signature) and its uses/guards,
 * launcher shortcut target packages (no xml/shortcuts resource exists in this build; the sweep is a guard),
 * and in code the literals of those names (exact, authority/path and content://authority/path forms).
 * Deliberately NOT moved: component class names (classes do not move), bare stock-package string literals
 * (measured: the exact string occurs in the dex; it may be a deliberate stock-presence or call-recording
 * partner check, and renaming it blind can break more than it fixes — first device test decides; this is
 * the opposite choice from Notes, where the literal is treated as an own-package reference), account types
 * (PrivacyPatch disables the cloud/account components instead of orphaning accounts), and <queries>
 * visibility of other packages. Measured absences, asserted below rather than handled: no
 * android:sharedUserId, no permission-group/permission-tree, no stock-package android:process (only
 * :hlog). taskAffinity values com.coloros.soundrecorder.task.aicommand / .OtherDisplay are not the stock
 * package itself, so the generic taskAffinity guard matches nothing on the audited build; the clone's
 * tasks can therefore share an affinity string with stock — affinity alone does not merge tasks across
 * UIDs, but Recents grouping is a device-test check (see REPORT.md).
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS Recorder (CN) under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_RECORDER_CN)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.colorosrecorder",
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
                    if (root.getAttribute("package") != old) {
                        throw PatchException("not ColorOS Recorder (CN)'s manifest")
                    }
                    if (root.hasAttribute("android:sharedUserId")) {
                        throw PatchException("android:sharedUserId present — not the audited 17.10.2 manifest")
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

                    // Meta-data / categories that name the app itself or one of its moved
                    // authorities/permissions follow. Class names in meta-data are not in the
                    // renamed map, so they are untouched.
                    for (element in manifest.elements("meta-data") + manifest.elements("category")) {
                        for (attribute in listOf("android:value", "android:name")) {
                            val value = element.getAttribute(attribute)
                            when {
                                value == old -> element.setAttribute(attribute, new)
                                value in renamed -> element.setAttribute(attribute, renamed.getValue(value))
                            }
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
                        "(${authorityEntries.toSet().size} unique, ${authorityTokens.size} tokens), " +
                        "$permissions permissions, $shortcuts shortcut targets",
                )
                // Measured against 17.10.2 (audit/recorder-audit.json): 26 application providers, 26
                // authority entries, 26 unique, 26 tokens, 1 declared permission, no sharedUserId.
                // Compatibility is pinned to 17.10.2, so exact counts are the wrong-build guard. This
                // assumes PrivacyPatch has not run first (it deletes 16 providers); PrivacyPatch
                // dependsOn this patch, which enforces the order.
                if (providers != 26 || authorityEntries.size != 26 || authorityEntries.toSet().size != 26 ||
                    authorityTokens.size != 26 || authorityTokens.toSet().size != 26
                ) {
                    throw PatchException(
                        "package rename found $providers providers, ${authorityEntries.size} authority " +
                            "entries (${authorityEntries.toSet().size} unique, ${authorityTokens.size} " +
                            "tokens), expected 26 providers / 26 entries (26 unique, 26 tokens)",
                    )
                }
                if (permissions != 1) throw PatchException("package rename found $permissions permissions, expected 1")
            }
        },
    )

    execute {
        fun rename(s: String): String? {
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
        log.info("Package rename: $literals authority and permission literals moved")
        // Measured: exact authority strings for the summary/small-card/dragonfly providers occur in the
        // dex, so zero rewrites means the rename map never reached the code. Authorities the code builds
        // from APPLICATION_ID follow the manifest rename by construction and need no literal.
        if (literals == 0) throw PatchException("no authority literals found to move")
    }
}
