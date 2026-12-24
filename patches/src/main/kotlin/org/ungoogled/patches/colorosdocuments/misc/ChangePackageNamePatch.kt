package org.ungoogled.patches.colorosdocuments.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosdocuments.ColorOsDocumentsCnConstants.COMPATIBILITY_COLOROS_DOCUMENTS_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "andes.oplus.documentsreader"

private val log = java.util.logging.Logger.getLogger("ColorOSDocumentsCN")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other gets the new
 * package in front. Measured on 17.2.4: 19 provider authorities, all unique — 17 under
 * andes.oplus.documentsreader (incl. the bare package name itself, the FileProvider authority) and 2
 * outside it (com.yozo.convert.html_to_word_provider, com.yozo.data.exposedataprovider), which move
 * in front of the clone package. The 2 declared permissions (documentsreader.permission.*) likewise
 * sit outside the package name and move the same way.
 */
private fun moved(value: String, new: String): String = when {
    value == STOCK_PACKAGE -> new
    value.startsWith("$STOCK_PACKAGE.") -> new + value.substring(STOCK_PACKAGE.length)
    else -> "$new.$value"
}

private val PERMISSION_ATTRIBUTES = listOf("android:permission", "android:readPermission", "android:writePermission")
private val DECLARATIONS = setOf("permission", "permission-group", "permission-tree")

/**
 * Installs ColorOS Documents beside the stock system app under its own package name
 * (org.ungoogled.colorosdocuments). Same-package install over stock is impossible (different signer,
 * system app), so everything Android requires to be unique moves: the package, every declared
 * provider authority, every declared permission and their uses/guards, launcher shortcut target
 * packages, and in code the literals of those names plus content:// URIs built on them.
 * Component class names stay: classes do not move.
 *
 * Generic clone hardening (measured shapes on 17.2.4: taskAffinity values are
 * andes.oplus.documentsreader.sidebar_doc_preview and com.yozo.multiprocess.minipad.*,
 * process names are :doc_preview / :yozo.Office.* — none equals or starts with the stock
 * package, so these rules are guards that move nothing on this build):
 * - android:taskAffinity equal to the stock package moves, so clone tasks do not merge with stock in Recents.
 * - android:process names starting with the stock package move; a global process name owned by the
 *   stock UID would otherwise be refused for the clone.
 * - android:sharedUserId: measured absent on 17.2.4; if present the patch fails loudly (a shared
 *   UID with stock is impossible for a re-signed clone, and its presence means a different build).
 * - A dex literal that is exactly the stock package name is rewritten to the clone package: an exact-match
 *   literal is a package reference (own-package checks, setPackage, FileProvider authority prefix built
 *   from APPLICATION_ID), never a class name, and leaving it would point the clone back at stock.
 *   Prefixed literals that are not declared authorities/permissions (e.g. an accountType or an intent
 *   action) deliberately stay.
 *
 * NOT renamed: any cloud-drive/HeyTap account authenticator/sync adapter accountType (measured:
 * no authenticator/sync service is declared on 17.2.4; the HeyTap account SDK receiver/provider
 * are disabled/deleted by PrivacyPatch).
 * Intent action strings containing the stock package also stay: duplicate actions are legal, and
 * rewriting them would break any system component that broadcasts to the clone by the stock action
 * name. Consequence to know: VIEW intents for PDF/Office MIME types will offer BOTH stock and clone
 * in the chooser until Бос sets the clone as default — that is the intended side-by-side state.
 *
 * Editor location, measured on 17.2.4: the Office/PDF editor is inside this APK
 * (com.yozo.office/com.yozo.multiprocess/com.yozo.pdf* activities, com.yozo.DispatchActivity
 * handling VIEW/EDIT for Office/PDF MIME types), so editing a picked document does not intent
 * out to a stock editor package. Residual external hand-offs are the cloud/AI/OCR surfaces
 * (com.coloros.ocrservice, com.oplus.aiunit authorities in dex strings), cut/starved by the
 * Privacy patch — see REPORT.md. <queries> is not renamed, including the entry naming
 * andes.oplus.documentsreader itself.
 *
 * Data consequence, by design: the clone is a different UID with empty private storage. Recent-files
 * list, favourites, bookmarks, reading positions and app-side annotations do NOT appear in it.
 * The documents themselves live in shared storage / wherever the picker found them and are untouched;
 * annotations embedded in the PDF file itself survive. Stock stays as fallback.
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS Documents under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_DOCUMENTS_CN)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.colorosdocuments",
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
                var permissions = 0

                document("AndroidManifest.xml").use { manifest ->
                    val root = manifest.documentElement
                    if (root.getAttribute("package") != old) throw PatchException("not ColorOS Documents' manifest")
                    root.setAttribute("package", new)
                    manifest.elements("original-package").forEach { it.parentNode.removeChild(it) }
                    if (root.hasAttribute("android:sharedUserId")) {
                        throw PatchException("unexpected android:sharedUserId; re-audit before renaming")
                    }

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
                        list.forEach { renamed[it] = moved(it, new); authorities++ }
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

                log.info("Package rename: $authorities authorities, $permissions permissions, $shortcuts shortcut targets")
                // Measured on 17.2.4 (audit/documents-audit.json): 19 provider authority
                // entries, all unique, and exactly 2 declared permissions
                // (documentsreader.permission.FLOATING_REFRESH_DATA / .KILL_ACTIVITY).
                if (authorities != 19) throw PatchException("expected 19 provider authorities, found $authorities")
                if (permissions != 2) throw PatchException("expected 2 declared permissions, found $permissions")
            }
        },
    )

    execute {
        fun rename(s: String): String? {
            if (s == STOCK_PACKAGE) return packageName.value!!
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
        log.info("Package rename: $literals package/authority/permission literals moved")
        // Measured: the bare stock package string occurs in the dex string table and
        // content://andes.oplus.documentsreader authority strings exist, so zero rewrites
        // means this is not the audited build.
        if (literals == 0) throw PatchException("no package or authority literals found to move")
    }
}
