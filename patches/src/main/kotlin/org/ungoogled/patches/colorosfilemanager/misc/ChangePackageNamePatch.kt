package org.ungoogled.patches.colorosfilemanager.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosfilemanager.ColorOsFileManagerCnConstants.COMPATIBILITY_COLOROS_FILE_MANAGER_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "com.coloros.filemanager"

private val log = java.util.logging.Logger.getLogger("ColorOSFileManagerCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other gets the new
 * package in front. Measured on 17.14.0 [CN]: the 41 declared authorities are mostly
 * com.coloros.filemanager.* / com.oplus.filemanager.*, plus com.oplus.dfs.fileprovider (the
 * androidx FileProvider) and filemanager.thumbnail.provider — the outside-the-package ones must
 * move too, or install beside stock dies on a conflicting provider. One authority is exactly the
 * stock package name itself (FilePathProvider: com.coloros.filemanager); it moves to exactly the
 * clone package name, which also means bare stock-package string literals are renamed through
 * the authority map below — own-package checks then see the clone, as they should.
 */
private fun moved(value: String, new: String): String = when {
    value == STOCK_PACKAGE -> new
    value.startsWith("$STOCK_PACKAGE.") -> new + value.substring(STOCK_PACKAGE.length)
    else -> "$new.$value"
}

private val PERMISSION_ATTRIBUTES = listOf("android:permission", "android:readPermission", "android:writePermission")
private val DECLARATIONS = setOf("permission", "permission-group", "permission-tree")

/**
 * Installs ColorOS File Manager (CN) beside the stock system app under its own package name
 * (org.ungoogled.colorosfilemanager). Same-package install over stock is impossible (different
 * signer, system app), so everything Android requires to be unique moves: the package, every
 * declared provider authority, every declared permission and their uses/guards, launcher
 * shortcut target packages, and in code the literals of those names (exact, authority/path and
 * content://authority/path forms). Component class names stay: classes do not move.
 *
 * Measured on the audited 17.14.0 [CN] build (17014000) and asserted below: 41 application
 * providers carrying 41 authority entries, 41 unique; 3 declared permissions (2 also requested
 * via uses-permission, 2 used as provider guards); no android:sharedUserId; 2 <queries>
 * provider elements naming other apps' telemetry authorities, which are NOT renamed here
 * (PrivacyPatch removes them). One android:taskAffinity equals the stock package and moves;
 * every android:process is a private ":name" suffix, so the process handling is measured-zero
 * hardening.
 *
 * Documents/SAF, measured — this contradicts the prepared design's assumption: this build
 * declares NO android.content.action.DOCUMENTS_PROVIDER provider and no provider guarded by
 * android.permission.MANAGE_DOCUMENTS (that permission appears only as a uses-permission,
 * which PrivacyPatch removes). The SAF entry point is PickerActivity handling
 * OPEN_DOCUMENT / CREATE_DOCUMENT / OPEN_DOCUMENT_TREE intents, which needs no authority.
 * What does exist and is asserted renamed: androidx.core.content.FileProvider at
 * com.oplus.dfs.fileprovider and MyFileProvider at com.coloros.filemanager.fileprovider, so
 * open-with/share hands out clone URIs, not stock ones. VIEW/GET_CONTENT-style intent filters
 * stay: the clone becomes another handler candidate; nothing silently replaces stock.
 *
 * Data consequence, by design: the clone is a different UID with empty private storage. The
 * private safe/vault, tags, favourites, recent lists and any app-private trash live in stock's
 * private storage under stock's keys and do NOT migrate — the clone's safe starts EMPTY and
 * asks for a new password. Never delete stock or its data expecting the clone to inherit it;
 * move anything needed out of stock's safe into a normal folder first.
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS File Manager (CN) under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_FILE_MANAGER_CN)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.colorosfilemanager",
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
                var queriesProviders = 0

                document("AndroidManifest.xml").use { manifest ->
                    val root = manifest.documentElement
                    if (root.getAttribute("package") != old) throw PatchException("not ColorOS File Manager (CN)'s manifest")
                    // Measured: this build declares no sharedUserId. A shared UID with stock would be
                    // impossible for a re-signed clone, so its presence means a different build — fail
                    // loudly instead of silently dropping it.
                    if (root.hasAttribute("android:sharedUserId")) {
                        throw PatchException("unexpected android:sharedUserId — not the audited 17.14.0 CN build")
                    }
                    root.setAttribute("package", new)
                    manifest.elements("original-package").forEach { it.parentNode.removeChild(it) }

                    val own = manifest.elements("*").filter { it.tagName in DECLARATIONS }
                        .map { it.getAttribute("android:name") }.filter { it.isNotBlank() }.toSet()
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
                        val list = provider.getAttribute("android:authorities").split(';').filter { it.isNotBlank() }
                        list.forEach { renamed[it] = moved(it, new); authorities++; authorityNames += it }
                        provider.setAttribute("android:authorities", list.joinToString(";") { renamed.getValue(it) })
                    }
                    if (renamed.values.any { it == old }) throw PatchException("a declared name did not move")
                    // The FileProvider authorities and the bare-package FilePathProvider authority must
                    // be among the moved names, or share/open-with would hand out stock URIs. There is
                    // no DocumentsProvider authority in this build to rename (see class doc).
                    for (expected in listOf(
                        "com.oplus.dfs.fileprovider",
                        "com.coloros.filemanager.fileprovider",
                        "com.coloros.filemanager",
                    )) {
                        if (expected !in renamed) throw PatchException("expected authority $expected not declared")
                    }

                    // <queries> providers are other apps' telemetry authorities (DRS/statistics/DCC):
                    // visibility declarations, never renamed here; PrivacyPatch removes them.
                    queriesProviders = manifest.elements("provider").count {
                        (it.parentNode as? Element)?.tagName == "queries"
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

                val uniqueAuthorities = authorityNames.toSet().size
                log.info(
                    "Package rename: $authorities authority entries ($uniqueAuthorities unique), " +
                        "$permissions declared permissions, $queriesProviders queries providers left alone, " +
                        "$shortcuts shortcut targets",
                )
                // Measured against 17.14.0 [CN] (17014000): 41 application providers, 41 authority
                // entries, 41 unique, 3 declared permissions, 2 <queries> provider elements.
                // Compatibility is pinned to this build, so exact counts are the wrong-build guard.
                if (authorities != 41 || uniqueAuthorities != 41) {
                    throw PatchException(
                        "package rename found $authorities authority entries ($uniqueAuthorities unique), expected 41 (41 unique)",
                    )
                }
                if (permissions != 3) throw PatchException("package rename found $permissions declared permissions, expected 3")
                if (queriesProviders != 2) {
                    throw PatchException("package rename found $queriesProviders queries providers, expected 2")
                }
            }
        },
    )

    execute {
        fun rename(s: String): String? {
            // Exact hits include the bare stock package name, which is itself a declared
            // authority (FilePathProvider) in this build, so it moves to the clone package.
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
        // Measured: own authorities appear as dex string literals (e.g. label_files, recent_files,
        // newfiles.rpk, the bare package authority), so zero means a different build.
        if (literals == 0) throw PatchException("no package or authority literals found to move")
    }
}
