package org.ungoogled.patches.colorosfilemanager.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosfilemanager.ColorOsFileManagerCnConstants.COMPATIBILITY_COLOROS_FILE_MANAGER_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSFileManagerCn")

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
 * Layout view-id tokens for cloud/remote/ad UI, measured against the resources dump of
 * 17.14.0 [CN] (1,884 unique id names). The prepared patch hid no views; these tokens are a
 * measured addition so dead cloud/LAN/ad entry points do not linger after PrivacyPatch disables
 * their components. Kept tokens and id counts: "cloud" (14 — cloud_disk/cloud_drive entry
 * points, side_cloud), "remote" (33 — remote_device, side_remote_device, remote download/
 * upload), "neighbor" (5 — action_to_network_neighbor and the LAN neighbour rows), "ad" (11 —
 * ad_container_top, ad_max_*, main_ad_vsub), "account" (1 — account_input_box_container, the
 * cloud-drive login), "ai" (1 — ai_payment). Matched as whole underscore-separated tokens,
 * never substrings. Zero-hit candidates measured and not used: "lan", "smb", "cleaner", "junk",
 * "ads", "promotion", "vip", "transfer" (0 ids each — cleaner/upsell UI, if any, is not in
 * layouts under those names). "network" was not used: its hits beyond the neighbour rows are
 * iv_no_network and sau_dialog_network_prompt, which are not entry points to hide.
 * Hidden, not deleted: code that looks them up still finds them. Limitation: runtime
 * visibility=VISIBLE overrides the layout value and the entry point reappears — dead, because
 * INTERNET/ACCESS_LOCAL_NETWORK and its components are gone, but visible. First device test
 * checks this. Id counts are resource definitions, not layout occurrences, so the hidden-view
 * count is logged, not asserted exact; zero hidden is a loud warning.
 */
private val CN_UI_ID_TOKENS = setOf("cloud", "remote", "neighbor", "ad", "account", "ai")

private fun isCnServiceView(id: String): Boolean =
    id.split('_').any { it in CN_UI_ID_TOKENS }

/**
 * Why hieroglyphs appear at all, measured on 17.14.0 [CN]: stock ships ar/bn/de/en/es/fr/hi/in/
 * it/ja/kk/km/ko/lo/ms/my/ne/nl/pt/ru/th/tl/vi/zh and more, but no uk — so a Ukrainian-locale
 * phone falls back to the default (values) strings. The default is mostly English (1,272
 * string/plural resources), not Chinese as the prepared design assumed: exactly 65 default
 * strings contain Han — CN-only cloud/account/super-app strings. values-ru is a real
 * translation (991 strings); values-en holds only 4 strings (en-rUS 7), because English is
 * the default. Fix at the source: overwrite every Han-containing default string/array/plural
 * with the vendor's own values-ru counterpart where one exists, blank the rest rather than
 * leave Chinese. For the en option the translation source is the non-Han default English
 * itself, merged under any values-en overrides (Calendar precedent) — Han strings then have
 * no English counterpart by construction and are blanked. Format specifiers are preserved
 * because replacements are the vendor's own translation of the same resource. Strings
 * carrying child markup are skipped and counted, not flattened.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs, hide cloud/remote/ad UI",
    description = "Default strings become Russian/English instead of Chinese; cloud-drive/remote-device/LAN/ad entry points hidden.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_FILE_MANAGER_CN)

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
        decode(
            "res/values", "res/values-ru", "res/values-ru-*", "res/values-en", "res/values-en-*",
            "res/layout", "res/layout-*",
        )
        val res = this["res"]
        val lang = language.value!!

        val translations = mutableMapOf<String, String>()
        val arrayTranslations = mutableMapOf<String, List<String>>()
        val pluralTranslations = mutableMapOf<String, Map<String, String>>()
        if (lang == "en") {
            // English is the default language of this build: values-en holds only 4 strings, so the
            // non-Han default strings are the English source and values-en merely overrides them.
            File(res, "values").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                parse(file).elements("string").forEach { element ->
                    if (!HAN.containsMatchIn(element.textContent) && !element.hasChildElements()) {
                        translations[element.getAttribute("name")] = element.textContent
                    }
                }
            }
        }
        val sourceDirs = res.listFiles { f ->
            f.isDirectory && (f.name == "values-$lang" || f.name.startsWith("values-$lang-"))
        }?.toList().orEmpty()
        if (sourceDirs.isEmpty()) {
            throw PatchException("this build ships no values-$lang resources — not the audited 17.14.0 CN build")
        }
        sourceDirs.forEach { dir ->
            dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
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
        }
        // Measured magnitude: values-ru 991 string/plural resources, default English ~1,207
        // non-Han. Decoded-XML string counts differ from arsc counts, so assert a floor with
        // margin; a missing fallback locale still fails loudly.
        if (translations.size < 500) {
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
                    fix(item, translated?.getOrNull(index))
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
        // Measured on 17.14.0 [CN]: 65 default string/plural resources contain Han. The patch
        // counts string + array-item + plural-item elements in decoded XML, so the total differs
        // from 65; assert the magnitude with margin. A wrong build finds ~0 and fails loudly
        // instead of silently leaving Chinese UI.
        if (handled < 35) {
            throw PatchException("only $handled Chinese default strings handled, expected ~65")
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
