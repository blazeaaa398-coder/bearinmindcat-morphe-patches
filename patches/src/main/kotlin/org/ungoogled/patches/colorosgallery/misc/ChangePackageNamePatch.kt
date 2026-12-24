package org.ungoogled.patches.colorosgallery.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosgallery.ColorOsGalleryCnConstants.COMPATIBILITY_COLOROS_GALLERY_CN
import org.ungoogled.patches.samsung.rewriteStringLiterals
import org.w3c.dom.Document
import org.w3c.dom.Element

private const val STOCK_PACKAGE = "com.coloros.gallery3d"

private val log = java.util.logging.Logger.getLogger("ColorOSGalleryCn")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

/** The authorities and permission names the manifest moves; the code's literals of them follow. */
private val renamed = mutableMapOf<String, String>()

/**
 * A name of the app's own moved under [new]: one under the package keeps its suffix, any other gets the new
 * package in front. Measured on 17.31.8 [CN]: the 39 declared authorities span com.coloros.gallery3d.* (19),
 * com.oplus.gallery.* (15), com.oppo.gallery3d.* (4) and
 * com.open.gallery.smart.provider (1) — the outside-the-package ones must move too, or install beside stock
 * dies on a conflicting provider and the clone would answer for stock.
 */
private fun moved(value: String, new: String): String = when {
    value == STOCK_PACKAGE -> new
    value.startsWith("$STOCK_PACKAGE.") -> new + value.substring(STOCK_PACKAGE.length)
    else -> "$new.$value"
}

private val PERMISSION_ATTRIBUTES = listOf("android:permission", "android:readPermission", "android:writePermission")
private val DECLARATIONS = setOf("permission", "permission-group", "permission-tree")

/**
 * Installs ColorOS Gallery (CN) beside the stock system app under its own package name
 * (org.ungoogled.colorosgallery). Same-package install over stock is impossible (different signer,
 * system app), so everything Android requires to be unique moves: the package, every declared
 * provider authority, every declared permission and their uses/guards, launcher shortcut target
 * packages, and in code the literals of those names plus content:// URIs built on them.
 * Component class names stay: classes do not move.
 *
 * Measured on the audited 17.31.8 [CN] build (17031008) and asserted below: 39 application
 * providers carrying 39 authority entries, 39 unique; 8 declared permissions (4 of them also
 * requested via uses-permission, 5 used as component guards); no android:sharedUserId;
 * 3 <queries> provider elements naming other apps' authorities, which are NOT renamed (they
 * are visibility declarations for stock/system providers — PrivacyPatch removes the telemetry
 * ones). android:taskAffinity never equals the stock package in this build (values are
 * class-like affinities) and every android:process is a private ":name" suffix, so the
 * taskAffinity/process handling below is measured-zero clone hardening, kept in case a
 * same-version variant differs — the exact counts would fail loudly first anyway.
 * A dex literal that is exactly the stock package name is rewritten to the clone package
 * (measured: 1 such string-pool occurrence): an exact-match literal is a package reference
 * (own-package checks, setPackage), never a class name. Prefixed literals that are not declared
 * authorities/permissions (account types, intent actions) deliberately stay: duplicate actions
 * are legal, and PrivacyPatch disables the cloud/account components instead of renaming them.
 * The system MediaStore authority (content://media/...) is not this app's to rename and is
 * untouched: only authorities this manifest declares move, so the clone reads the same shared
 * photo library as stock through READ_MEDIA_* and MediaStore consent flows.
 *
 * Data consequence, by design: the clone is a different UID with empty private storage. The
 * shared MediaStore library (photos/videos, buckets, trash) is visible once media permission
 * is granted, but stock's private/safe album (encrypted vault tied to the stock UID and privacy
 * password), face/people clusters and favourite/custom-album metadata in stock's private
 * database do NOT carry over. The clone's private album starts EMPTY and cannot open stock's.
 * Never delete stock or its private album expecting the clone to inherit it.
 */
@Suppress("unused")
val changePackageNamePatch = bytecodePatch(
    name = "Change package name",
    description = "Installs next to the stock ColorOS Gallery (CN) under its own package name.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_GALLERY_CN)

    val packageName = stringOption(
        key = "packageName",
        default = "org.ungoogled.colorosgallery",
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
                    if (root.getAttribute("package") != old) throw PatchException("not ColorOS Gallery (CN)'s manifest")
                    // Measured: this build declares no sharedUserId. A shared UID with stock would be
                    // impossible for a re-signed clone, so its presence means a different build — fail
                    // loudly instead of silently dropping it.
                    if (root.hasAttribute("android:sharedUserId")) {
                        throw PatchException("unexpected android:sharedUserId — not the audited 17.31.8 CN build")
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
                    // Both FileProvider authorities must be among the moved names, or share/open-with
                    // would hand out stock URIs: GalleryFileProvider and the pay SDK's file provider.
                    for (expected in listOf("com.oplus.gallery.FileProvider", "com.coloros.gallery3d.fileProvider")) {
                        if (expected !in renamed) throw PatchException("expected authority $expected not declared")
                    }

                    // <queries> providers are other apps' authorities (statistics/DCC telemetry, OCar,
                    // calculator currency): visibility declarations, never renamed here.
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
                // Measured against 17.31.8 [CN] (17031008): 39 application providers, 39 authority
                // entries, 39 unique, 8 declared permissions, 3 <queries> provider elements.
                // Compatibility is pinned to this build, so exact counts are the wrong-build guard.
                if (authorities != 39 || uniqueAuthorities != 39) {
                    throw PatchException(
                        "package rename found $authorities authority entries ($uniqueAuthorities unique), expected 39 (39 unique)",
                    )
                }
                if (permissions != 8) throw PatchException("package rename found $permissions declared permissions, expected 8")
                if (queriesProviders != 3) {
                    throw PatchException("package rename found $queriesProviders queries providers, expected 3")
                }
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
        if (literals == 0) throw PatchException("no package or authority literals found to move")
    }
}
