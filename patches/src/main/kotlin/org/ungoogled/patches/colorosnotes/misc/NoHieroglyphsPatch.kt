package org.ungoogled.patches.colorosnotes.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosnotes.ColorOsNotesCnConstants.COMPATIBILITY_COLOROS_NOTES_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSNotesCn")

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
 * Layout view ids that exist only for CN AI-service UI, verified against the measured 17.1.0 resource
 * table (2,424 id names): the AIGC text menu, the create-by-AI entry and the AI-ask screen root. Hidden,
 * not deleted: code that looks them up still finds them, so no NullPointerException from findViewById.
 * The pre-audit whole-token list (cloud/heytap/account/ai/aigc/translate/summary/speech/stt/asr/store/
 * vip/premium) was measured and mostly discarded: cloud, heytap, account, translate, translation, stt,
 * vip and premium match no id at all in this build; store matches only the AndroidX-internal
 * view_tree_view_model_store_owner; summary matches generic note-preview ids (summary, summary_container,
 * tv_summary, checkbox_summary…) that must stay visible; ai matches 100+ ids inside the AI-ask screen
 * itself, where hiding the root is the honest cut. Cloud/account entry points therefore have no layout
 * id to hide — they are dead via PrivacyPatch (components disabled, no INTERNET) and may still show as
 * inert settings rows; first device test reports which. Limitation, stated plainly: if code sets
 * visibility=VISIBLE at runtime, it overrides the layout value and the entry point reappears — dead,
 * but visible. "locked"/"private" are deliberately NOT hidden: locked notes are a local feature whose
 * dependency audit is in REPORT.md, not a CN service.
 */
private val CN_UI_VIEW_IDS = setOf(
    "aigc_text_menu_container",
    "panel_aigc_text_menu_container",
    "menu_text_aigc",
    "create_by_ai_ll",
    "note_ai_create",
    "ai_ask_root_content",
)

/**
 * Why hieroglyphs appear at all, measured on 17.1.0: stock ships ru/nl/de/fr/zh and 41 locales but no uk,
 * so a Ukrainian-locale phone falls back to the default (values) strings. The default is mostly English
 * (2,619 strings), not Chinese as the pre-audit design assumed; exactly 132 default strings contain Han —
 * CN-only cloud/AI/speech strings. values-ru holds 2,077 strings; values-en holds only 6 (en-rUS 16), so
 * for the en option the translation source is the non-Han default English itself, merged under any
 * values-en overrides, exactly as the Calendar patch does. Fix at the source: overwrite every default
 * string/array-entry/plural-entry that contains Han with the same-named values-ru (or English) text where
 * one exists, and blank the rest rather than leave Chinese. Format specifiers are preserved because
 * replacements are the vendor's own translation of the same resource. Strings carrying child markup are
 * skipped and counted, not flattened.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs, hide CN-service UI",
    description = "Default strings become Russian/English instead of Chinese; AI entry points hidden.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_NOTES_CN)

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
        // Measured: values-ru 2,077 strings; en path starts from ~2,487 non-Han defaults. Either way a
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
        // Measured on 17.1.0: 132 default strings contain Han (plus any Han array/plural entries, which
        // the audit's string count does not include). Assert the handled total with margin for markup
        // skips and decode differences; a wrong build finds ~0 and still fails loudly.
        if (replaced + blanked < 100) {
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
