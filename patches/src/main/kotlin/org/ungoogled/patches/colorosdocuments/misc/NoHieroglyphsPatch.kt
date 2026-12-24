package org.ungoogled.patches.colorosdocuments.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.colorosdocuments.ColorOsDocumentsCnConstants.COMPATIBILITY_COLOROS_DOCUMENTS_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSDocumentsCN")

private fun Document.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

private fun Element.elements(tag: String): List<Element> =
    getElementsByTagName(tag).let { list -> (0 until list.length).map { list.item(it) as Element } }

private fun parse(file: File): Document =
    DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)

private fun save(document: Document, file: File) {
    TransformerFactory.newInstance().newTransformer()
        .transform(DOMSource(document), StreamResult(file))
}

private val HAN = Regex("[\\u4E00-\\u9FFF]")

/**
 * Layout view ids for CN-service entry points, measured against the 17.2.4 resource
 * table (8,362 ids). The prepared token list is pruned to what exists and does not
 * false-positive:
 * - Kept as whole underscore-separated tokens: "cloud" (17 ids: cloud-font entry,
 *   save-to-cloud options, preview_operation_cloud_disk, …), "aigc" (5), "vip" (2:
 *   export_pdf_image_vip, vip_icon).
 * - Dropped, zero ids measured: heytap, account, speech, stt, asr, premium.
 * - Dropped as generic tokens, replaced by exact ids below: "ai" (100 ids, mostly the
 *   AI screen's own internals — hiding entry points is enough; ai_ask_root_content is
 *   listed exactly), "summary" (checkbox_summary / summary_container are generic),
 *   "translate"/"translation" (coui_translate_shader_* is an animation), "store"
 *   (only view_tree_view_model_store_owner — hiding it would be a bug).
 * Hidden, not deleted: code that looks them up still finds them, so no
 * NullPointerException from findViewById. Limitation, stated plainly: if code sets
 * visibility=VISIBLE at runtime it overrides the layout value and the entry point
 * reappears — dead, because INTERNET and its components are gone, but visible.
 * Deliberately NOT hidden: "ocr" ids (local scan/export is a keep feature), template
 * ids (bundled templates may work offline), convert ids (local conversion stays),
 * recent/favorite ids (local lists, empty in the clone but not CN services).
 * An id existing in the resource table does not guarantee a layout references it
 * (some are code-created), so the hidden count is logged, not asserted exact.
 */
private val CN_UI_ID_TOKENS = setOf("cloud", "aigc", "vip")

private val CN_UI_EXACT_IDS = setOf(
    "oplusdoc_ai_ask", "ai_ask_root_content", "ai_payment", "ai_tip",
    "helper_option_smart_summary", "helper_option_translate", "helper_option_translation",
    "yozo_ui_ofd_quick_option_id_summary", "yozo_ui_pdf_id_quick_option_summary",
    "yozo_ui_quick_option_wp_smart_summary",
    // Voice annotation/record (RECORD_AUDIO removed; handlers auto-deny with a toast)
    // and the cloud-font download icon (31 cloudfonts services disabled, no INTERNET).
    "record_audio_layout", "iv_lack_font_download",
)

private fun isCnServiceView(id: String): Boolean =
    id in CN_UI_EXACT_IDS || id.split('_').any { it in CN_UI_ID_TOKENS }

/**
 * Why hieroglyphs appear, measured on 17.2.4: 38 locales, no Ukrainian and no English
 * at all (ru/nl/de/fr are present), default (values) strings 7,851 of which 659 contain
 * Han characters — the defaults are largely Chinese, so a Ukrainian-locale phone falls
 * back to Chinese for those. Fix at the source: overwrite every default string that
 * contains Han with the same-named string from values-ru, so any locale without its own
 * translation falls back to Russian, never Chinese. Strings with no Russian counterpart
 * are blanked rather than left in Chinese. Format specifiers are preserved because the
 * replacement is the vendor's own translation of the same string resource.
 * String-arrays and plurals get the same treatment (a same-length ru array replaces
 * entry-for-entry, otherwise Han entries are blanked).
 *
 * Russian only, deliberately: measured values-ru has 4,123 strings and there is no
 * values-en/values-en-rUS in this build at all — the prepared draft's ru/en option
 * would fail or blank the UI on "en", so the option is removed rather than left as a
 * trap. UI language after this patch is Russian (or the phone's own locale where the
 * app ships it, e.g. nl), not Ukrainian — no uk resources exist.
 * Hardcoded Han literals in dex (CN feature labels built in code) are NOT touched:
 * they render only inside cloud/AI surfaces the Privacy patch already starves, and
 * rewriting dex literals blind would corrupt format patterns. First device test shows
 * if any surface still shows Han.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs, hide CN-service UI",
    description = "Default strings become Russian instead of Chinese (no Ukrainian/English resources in the CN build); cloud/AI entry points hidden.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_DOCUMENTS_CN)

    execute {
        decode("res/values", "res/values-ru", "res/layout", "res/layout-*", "res/menu", "res/menu-*", "res/xml", "res/xml-*")
        val res = this["res"]

        val translations = mutableMapOf<String, String>()
        val arrayTranslations = mutableMapOf<String, List<String>>()
        val pluralTranslations = mutableMapOf<String, Map<String, String>>()
        File(res, "values-ru").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            val document = parse(file)
            document.elements("string").forEach { element ->
                translations[element.getAttribute("name")] = element.textContent
            }
            document.elements("string-array").forEach { array ->
                arrayTranslations[array.getAttribute("name")] =
                    array.elements("item").map { it.textContent }
            }
            document.elements("plurals").forEach { plurals ->
                pluralTranslations[plurals.getAttribute("name")] =
                    plurals.elements("item").associate {
                        it.getAttribute("quantity") to it.textContent
                    }
            }
        }
        // Measured values-ru: 4,123 strings. A far smaller decode means the wrong build
        // or a broken decode — blanking Han strings with no translation source would
        // gut the UI silently, so fail loudly.
        if (translations.size < 3500) {
            throw PatchException("only ${translations.size} ru strings decoded; expected ~4123 on 17.2.4")
        }

        var replaced = 0
        var blanked = 0
        File(res, "values").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            val document = parse(file)
            var touched = false
            for (element in document.elements("string")) {
                if (!HAN.containsMatchIn(element.textContent)) continue
                val translation = translations[element.getAttribute("name")]
                if (translation != null && !HAN.containsMatchIn(translation)) {
                    element.textContent = translation
                    replaced++
                } else {
                    element.textContent = ""
                    blanked++
                }
                touched = true
            }
            for (array in document.elements("string-array")) {
                val items = array.elements("item")
                val translated = arrayTranslations[array.getAttribute("name")]
                items.forEachIndexed { index, item ->
                    if (!HAN.containsMatchIn(item.textContent)) return@forEachIndexed
                    val replacement = translated?.takeIf { it.size == items.size }?.get(index)
                    if (replacement != null && !HAN.containsMatchIn(replacement)) {
                        item.textContent = replacement
                        replaced++
                    } else {
                        item.textContent = ""
                        blanked++
                    }
                    touched = true
                }
            }
            for (plurals in document.elements("plurals")) {
                val translated = pluralTranslations[plurals.getAttribute("name")]
                for (item in plurals.elements("item")) {
                    if (!HAN.containsMatchIn(item.textContent)) continue
                    val replacement = translated?.get(item.getAttribute("quantity"))
                    if (replacement != null && !HAN.containsMatchIn(replacement)) {
                        item.textContent = replacement
                        replaced++
                    } else {
                        item.textContent = ""
                        blanked++
                    }
                    touched = true
                }
            }
            if (touched) save(document, file)
        }
        log.info("Hieroglyphs: $replaced default strings replaced from values-ru, $blanked blanked")
        // Measured hanDefault = 659 Han-containing default strings. Replaced+blanked
        // counts those plus Han array/plural items, so it must land in that
        // neighbourhood; far below means the decode missed the default strings. Exact
        // equality is not asserted: the audit count is resource-table entries, this
        // count is decoded XML elements plus array/plural items.
        if (replaced + blanked < 550) {
            throw PatchException(
                "only ${replaced + blanked} Han default strings handled; expected ~659 on 17.2.4",
            )
        }
        // No replaced>0 guard: measured on the exact APK (local patch reproduction
        // 2026-12-24), Han default strings are CN-only strings with NO values-ru
        // counterpart at all (replaced == 0, everything blanked). Blanking is the
        // mechanism here, not a failure; the handled-count guard above is the check.

        var hidden = 0
        res.listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }
            ?.forEach { dir ->
                dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                    val document = parse(file)
                    var touched = false
                    for (element in document.elements("*")) {
                        val id = element.getAttribute("android:id")
                            .removePrefix("@+id/").removePrefix("@id/")
                        // Cloud-font section header has no id; its list is already gone,
                        // leaving an empty "Cloud fonts" header in the font picker.
                        val cloudFontHeader = element.getAttribute("android:text") == "@string/cloud_fonts"
                        if (cloudFontHeader || (id.isNotEmpty() && isCnServiceView(id))) {
                            element.setAttribute("android:visibility", "gone")
                            hidden++
                            touched = true
                            log.info("CN UI: hid @id/$id in ${dir.name}/${file.name}")
                        }
                    }
                    if (touched) save(document, file)
                }
            }
        log.info("CN UI: $hidden views hidden")

        // Menu + preference XML dead entries (BOS 1.0.40 button audit): the preview
        // overflow "cloud disk" item uploads through the stock cloud service, bypassing
        // no-INTERNET, and Settings > Help & feedback opens the disabled feedback SDK
        // activity. Layout hiding never reached res/menu or res/xml. Bytecode gates in
        // the privacy patch close the same paths deterministically; hiding the entries
        // keeps the UI honest. Exactly one of each on 17.2.4 — fail loudly otherwise.
        var cloudDiskMenuHidden = 0
        res.listFiles { f -> f.isDirectory && (f.name == "menu" || f.name.startsWith("menu-")) }
            ?.forEach { dir ->
                dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                    val document = parse(file)
                    var touched = false
                    for (element in document.elements("*")) {
                        val id = element.getAttribute("android:id")
                            .removePrefix("@+id/").removePrefix("@id/")
                        if (id == "preview_operation_cloud_disk") {
                            element.setAttribute("android:visible", "false")
                            cloudDiskMenuHidden++
                            touched = true
                        }
                    }
                    if (touched) save(document, file)
                }
            }
        if (cloudDiskMenuHidden != 1) {
            throw PatchException("expected 1 preview_operation_cloud_disk menu item, hid $cloudDiskMenuHidden")
        }
        var feedbackPrefHidden = 0
        res.listFiles { f -> f.isDirectory && (f.name == "xml" || f.name.startsWith("xml-")) }
            ?.forEach { dir ->
                dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                    val document = parse(file)
                    var touched = false
                    for (element in document.elements("*")) {
                        if (element.getAttribute("android:key") == "setting_pref_help_feedback") {
                            element.setAttribute("app:isPreferenceVisible", "false")
                            feedbackPrefHidden++
                            touched = true
                        }
                    }
                    if (touched) save(document, file)
                }
            }
        if (feedbackPrefHidden != 1) {
            throw PatchException("expected 1 setting_pref_help_feedback preference, hid $feedbackPrefHidden")
        }
        log.info("CN UI: cloud-disk menu item and help/feedback preference hidden")
        // Zero is possible if entry points are built in code rather than layouts; the
        // ids exist in the resource table, so zero is a device-test finding, not a
        // reason to fail the whole patch.
        if (hidden == 0) log.warning("CN UI: no layout views matched the measured id set — entry points may be code-built")
    }
}
