package org.ungoogled.patches.colorosgallery.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosgallery.ColorOsGalleryCnConstants.COMPATIBILITY_COLOROS_GALLERY_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSGalleryCn")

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
 * Layout view-id tokens for CN-service / AI UI, measured against the resources dump of
 * 17.31.8 [CN] (4,701 unique id names). Kept tokens and their id counts: "cloud" (27 ids —
 * cloud_plus/cloud_album/cloud_sync entry points), "account" (3), "ai" (459 — ai_retouch,
 * ai_picgenie, action_ai_eliminate/composition/repair/…, the in-editor AI surface that has no
 * separate components to disable), "enhance" (11 — image_quality_enhance entry points).
 * Matched as whole underscore-separated tokens, never substrings — "main_container" must not
 * match "ai". Two people-album actions are hidden by exact id because the "face" token's other
 * hits are false positives (material_clock_face, beauty_face_lift).
 * Dropped from the prepared token list after measuring: "heytap", "aigc", "people", "magazine",
 * "pictorial", "vip", "premium" (0 ids each — there is no lockscreen-magazine or VIP surface in
 * this build's resources), "store" (only hit is the AndroidX view_tree_view_model_store_owner
 * id — hiding it would be a bug, not a feature cut), "erase" (only hits are
 * all/standard/stroke_erase_container — the local markup eraser, which must stay), "face"
 * (see above). Deliberately absent: "search" (local search is core), "filter"/"template"/
 * "collage" (bundled local editor assets may work offline), "private"/"locked" (the private
 * album is local, empty in the clone by design).
 * Hidden, not deleted: code that looks them up still finds them, so no NullPointerException
 * from findViewById. Limitation, stated plainly: if code sets visibility=VISIBLE at runtime,
 * it overrides the layout value and the entry point reappears — dead, because INTERNET and its
 * components are gone, but visible. First device test checks exactly this. Id counts above are
 * resource definitions, not layout occurrences, so the hidden-view count is logged, not
 * asserted exact; zero hidden would mean entry points are code-built and is a loud warning.
 */
private val CN_UI_ID_TOKENS = setOf("cloud", "account", "ai", "enhance")

private val CN_UI_EXACT_IDS = setOf("action_free_face_from_group", "action_setas_face_cover")

private fun isCnServiceView(id: String): Boolean =
    id in CN_UI_EXACT_IDS || id.split('_').any { it in CN_UI_ID_TOKENS }

/**
 * Why hieroglyphs appear at all, measured on 17.31.8 [CN]: stock ships ar/bn/de/en/es/fr/hi/in/
 * it/ja/kk/km/ko/lo/ms/my/ne/nl/pt/ru/th/tl/vi/zh and more, but no uk — so a Ukrainian-locale
 * phone falls back to the default (values) strings. The default is mostly English (9,665
 * string/plural resources), not Chinese as the prepared design assumed: exactly 147 default
 * strings contain Han — CN-only cloud/AI/account strings. values-ru is a real translation
 * (8,198 strings); values-en holds only 6 strings (en-rUS 16), because English is the default.
 * Fix at the source: overwrite every Han-containing default string/array/plural with the
 * vendor's own values-ru counterpart where one exists, blank the rest rather than leave
 * Chinese. For the en option the translation source is the non-Han default English itself,
 * merged under any values-en overrides (Calendar precedent) — Han strings then have no English
 * counterpart by construction and are blanked, giving an all-English UI with CN-only labels
 * empty instead of Russian. Format specifiers are preserved because replacements are the
 * vendor's own translation of the same resource. Strings carrying child markup are skipped
 * and counted, not flattened.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs, hide CN-service UI",
    description = "Default strings become Russian/English instead of Chinese; cloud/account/AI/enhance entry points hidden.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_GALLERY_CN)

    val language = stringOption(
        key = "fallbackLanguage",
        default = "ru",
        title = "Fallback language",
        description = "Language used where stock has no translation for your locale: ru (vendor translation) " +
            "or en (default English, CN-only strings blanked).",
        required = true,
    ) {
        it == "ru" || it == "en"
    }

    execute {
        decode("res/values", "res/values-ru", "res/values-en", "res/layout", "res/layout-*")
        val res = this["res"]
        val lang = language.value!!

        val translations = mutableMapOf<String, String>()
        val arrayTranslations = mutableMapOf<String, List<String>>()
        val pluralTranslations = mutableMapOf<String, Map<String, String>>()
        if (lang == "en") {
            // English is the default language of this build: values-en holds only 6 strings, so the
            // non-Han default strings are the English source and values-en merely overrides them.
            File(res, "values").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                parse(file).elements("string").forEach { element ->
                    if (!HAN.containsMatchIn(element.textContent) && !element.hasChildElements()) {
                        translations[element.getAttribute("name")] = element.textContent
                    }
                }
            }
        }
        val sourceDir = File(res, "values-$lang")
        sourceDir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            val document = parse(file)
            document.elements("string").forEach { element ->
                if (!element.hasChildElements()) {
                    translations[element.getAttribute("name")] = element.textContent
                }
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
        // Measured magnitude: values-ru 8,198 string/plural resources, default English ~9,518
        // non-Han. Decoded-XML string counts differ from arsc counts, so assert a floor with
        // margin; a missing fallback locale still fails loudly.
        if (translations.size < 1000) {
            throw PatchException("only ${translations.size} $lang strings decoded — fallback locale missing?")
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
                    val replacement = translated?.takeIf { it.size == items.size }?.get(index)
                    fix(item, replacement)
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
        val handled = replaced + blanked + skippedMarkup
        log.info(
            "Hieroglyphs: $replaced default strings replaced from $lang, $blanked blanked, " +
                "$skippedMarkup with markup skipped",
        )
        // Measured on 17.31.8 [CN]: 147 default string/plural resources contain Han. The patch
        // counts string + array-item + plural-item elements in decoded XML, so the total differs
        // from 147; assert the magnitude with margin. A wrong build finds ~0 and fails loudly
        // instead of silently leaving Chinese UI.
        if (handled < 80) {
            throw PatchException("only $handled Chinese default strings handled, expected ~147")
        }

        var hidden = 0
        res.listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }
            ?.forEach { dir ->
                dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                    val document = parse(file)
                    var touched = false
                    for (element in document.elements("*")) {
                        val id = element.getAttribute("android:id")
                            .removePrefix("@+id/").removePrefix("@id/")
                        if (id.isNotEmpty() && isCnServiceView(id)) {
                            element.setAttribute("android:visibility", "gone")
                            hidden++
                            touched = true
                        }
                    }
                    if (touched) save(document, file)
                }
            }
        log.info("CN UI: $hidden views hidden")
        if (hidden == 0) {
            log.warning("CN UI: no layout views matched the measured token list — entry points may be code-built")
        }
    }
}
