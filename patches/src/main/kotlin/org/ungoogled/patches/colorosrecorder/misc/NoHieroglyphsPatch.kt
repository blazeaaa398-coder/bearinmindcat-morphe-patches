package org.ungoogled.patches.colorosrecorder.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosrecorder.ColorOsRecorderCnConstants.COMPATIBILITY_COLOROS_RECORDER_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSRecorderCn")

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

/** True when the element carries child markup (xliff:g etc.) that textContent would flatten away. */
private fun Element.hasChildElements(): Boolean =
    (0 until childNodes.length).any { childNodes.item(it).nodeType == org.w3c.dom.Node.ELEMENT_NODE }

/**
 * Layout view ids that are entry points to the removed cloud-AI features, verified against the measured
 * 17.10.2 resource table (1,712 id names): the cloud-plus upgrade button and the AI-summary start
 * buttons. Hidden, not deleted: code that looks them up still finds them, so no NullPointerException
 * from findViewById. This replaces the pre-audit plan of leaving dead buttons visible; the ids are exact
 * names, not tokens — a token sweep would also catch summary-screen internals (summary_root,
 * summary_text…) and generic ids (checkbox_summary, text_permission_summary, the AndroidX-internal
 * view_tree_view_model_store_owner via "store"). Cloud sync settings rows (tv_cloud_title, iv_cloud_star)
 * are deliberately left: they sit inside a settings screen whose sync service is disabled, and hiding a
 * title does not remove the row. Limitation, stated plainly: if code sets visibility=VISIBLE at runtime
 * (e.g. after a cloud-state check), it overrides the layout value and the button reappears — dead,
 * because INTERNET and its components are gone, but visible. First device test checks exactly this.
 */
private val CN_UI_VIEW_IDS = setOf(
    "btn_upgrade_cloud_plus",
    "btn_detail_summary",
    "btn_simple_summary",
    "tv_start_summary",
)

/**
 * Why hieroglyphs appear at all, measured on 17.10.2: stock ships ru/nl/de/fr/zh and 40 locales but no
 * uk, so a Ukrainian-locale phone falls back to the default (values) strings. The default is mostly
 * English (2,000 strings), not Chinese as the pre-audit design assumed; exactly 224 default strings
 * contain Han — CN-only cloud/AI/speech strings. values-ru holds 1,483 strings; values-en holds only 6
 * (en-rUS 15), so for the en option the translation source is the non-Han default English itself, merged
 * under any values-en overrides, exactly as the Calendar patch does. Fix at the source: overwrite every
 * default string/array-entry/plural-entry that contains Han with the same-named values-ru (or English)
 * text where one exists, and blank the rest rather than leave Chinese. Format specifiers are preserved
 * because replacements are the vendor's own translation of the same resource. Strings carrying child
 * markup are skipped and counted, not flattened.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs, hide CN-service UI",
    description = "Default strings become Russian/English instead of Chinese; cloud/AI entry buttons hidden.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_RECORDER_CN)

    val language = stringOption(
        key = "fallbackLanguage",
        default = "ru",
        title = "Fallback language",
        description = "Language used where stock has no translation for your locale: ru or en.",
        required = true,
    ) {
        it == "ru" || it == "en"
    }

    execute {
        decode("res/values", "res/values-ru", "res/values-en", "res/layout", "res/layout-*")
        val res = this["res"]

        val translations = mutableMapOf<String, String>()
        val arrayTranslations = mutableMapOf<String, List<String>>()
        val pluralTranslations = mutableMapOf<String, Map<String, String>>()
        if (language.value == "en") {
            // English is the default language of this build: values-en holds only 6 strings, so the
            // non-Han default strings are the English source and values-en merely overrides them.
            File(res, "values").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                parse(file).elements("string").forEach { element ->
                    if (!element.hasChildElements() && !HAN.containsMatchIn(element.textContent)) {
                        translations[element.getAttribute("name")] = element.textContent
                    }
                }
            }
        }
        val sourceDir = File(res, "values-${language.value}")
        sourceDir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            val document = parse(file)
            document.elements("string").forEach { element ->
                if (element.hasChildElements()) return@forEach
                val name = element.getAttribute("name")
                val text = element.textContent
                // A Han-bearing override (values-en has 1) must not replace a good English default.
                if (HAN.containsMatchIn(text) && translations[name]?.let { !HAN.containsMatchIn(it) } == true) {
                    return@forEach
                }
                translations[name] = text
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
        // Measured: values-ru 1,483 strings; en path starts from ~1,776 non-Han defaults. Either way a
        // decoded source under 1,000 means the wrong build or a failed decode, not a small locale.
        if (translations.size < 1000) {
            throw PatchException("only ${translations.size} ${language.value} strings decoded")
        }

        var replaced = 0
        var blanked = 0
        var skippedMarkup = 0
        File(res, "values").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            val document = parse(file)
            var touched = false
            fun fix(element: Element, translation: String?) {
                if (!HAN.containsMatchIn(element.textContent)) return
                if (element.hasChildElements()) {
                    skippedMarkup++
                    return
                }
                if (translation != null && !HAN.containsMatchIn(translation)) {
                    element.textContent = translation
                    replaced++
                } else {
                    element.textContent = ""
                    blanked++
                }
                touched = true
            }
            for (element in document.elements("string")) {
                fix(element, translations[element.getAttribute("name")])
            }
            for (array in document.elements("string-array")) {
                val items = array.elements("item")
                val translated = arrayTranslations[array.getAttribute("name")]
                items.forEachIndexed { index, item ->
                    fix(item, translated?.takeIf { it.size == items.size }?.get(index))
                }
            }
            for (plurals in document.elements("plurals")) {
                val translated = pluralTranslations[plurals.getAttribute("name")]
                for (item in plurals.elements("item")) {
                    fix(item, translated?.get(item.getAttribute("quantity")))
                }
            }
            if (touched) save(document, file)
        }
        log.info(
            "Hieroglyphs: $replaced default strings replaced from values-${language.value}, " +
                "$blanked blanked, $skippedMarkup with markup skipped",
        )
        // Measured on 17.10.2: 224 default strings contain Han (plus any Han array/plural entries, which
        // the audit's string count does not include). Assert the handled total with margin for markup
        // skips and decode differences; a wrong build finds ~0 and still fails loudly.
        if (replaced + blanked < 150) {
            throw PatchException("only ${replaced + blanked} Chinese default strings replaced or blanked")
        }

        var hidden = 0
        res.listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }
            ?.forEach { dir ->
                dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                    val text = file.readText()
                    if (CN_UI_VIEW_IDS.none { "@+id/$it\"" in text || "@id/$it\"" in text }) return@forEach
                    val document = parse(file)
                    var touched = false
                    for (element in document.elements("*")) {
                        val id = element.getAttribute("android:id")
                            .removePrefix("@+id/").removePrefix("@id/")
                        if (id in CN_UI_VIEW_IDS) {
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
        // The ids exist in the measured resource table; if none of them is used in a layout (menu XML
        // or code-built UI instead), that is a finding to report, not a silent pass.
        if (hidden == 0) throw PatchException("no CN-service views found to hide — ids may be menu/code-only")
    }
}
