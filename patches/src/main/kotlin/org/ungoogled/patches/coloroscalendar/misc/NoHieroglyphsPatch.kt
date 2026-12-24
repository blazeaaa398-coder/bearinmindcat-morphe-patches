package org.ungoogled.patches.coloroscalendar.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.coloroscalendar.ColorOsCalendarConstants.COMPATIBILITY_COLOROS_CALENDAR
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSCalendar")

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

/** Layout view ids that exist only for lunar/almanac/horoscope UI. Hidden, not deleted: code that looks
 *  them up still finds them, so no NullPointerException from findViewById. The month grid's lunar
 *  sub-label is drawn by the custom month view in code, not by a layout — hiding it needs a bytecode
 *  fingerprint on the cell draw path (fragile across builds) or the stock lunar_switch preference
 *  default; see README. This patch covers agenda/detail/settings surfaces. */
private val LUNAR_VIEW_IDS = setOf(
    "day_lunar_date", "lunar", "lunar_date", "top_lunar", "tv_today_lunar_date",
    "tv_today_lunar_date_except", "sub_title_lunar_first_day", "sub_title_lunar_year",
    "almanac_content", "almanac_webview", "constellation_info_layout", "layout_recommend_constellation",
    "layout_sub_constellation", "tv_constellation", "lunar_switch_rl",
)

/**
 * Why hieroglyphs appear at all: stock ships en/ru/nl/de/fr/zh but no uk, and the default (values)
 * strings are Chinese. A Ukrainian-locale phone falls back to default = Chinese. Fix at the source:
 * overwrite every default string that contains Han characters with the same-named string from
 * values-ru (or values-en), so any locale without its own translation falls back to Russian/English,
 * never Chinese. Strings with no ru/en counterpart are blanked rather than left in Chinese.
 * Format specifiers are preserved because the replacement is the vendor's own translation of the
 * same string resource.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs, hide lunar UI",
    description = "Default strings become Russian/English instead of Chinese; lunar/almanac/horoscope views hidden.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALENDAR)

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

        val sourceDir = File(res, "values-${language.value}")
        val translations = mutableMapOf<String, String>()
        sourceDir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            parse(file).elements("string").forEach { element ->
                translations[element.getAttribute("name")] = element.textContent
            }
        }
        if (translations.size < 1000) {
            throw PatchException("only ${translations.size} ${language.value} strings decoded")
        }

        var replaced = 0
        var blanked = 0
        File(res, "values").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            val document = parse(file)
            var touched = false
            for (element in document.elements("string")) {
                if (!HAN.containsMatchIn(element.textContent)) continue
                val name = element.getAttribute("name")
                val translation = translations[name]
                if (translation != null && !HAN.containsMatchIn(translation)) {
                    element.textContent = translation
                    replaced++
                } else {
                    element.textContent = ""
                    blanked++
                }
                touched = true
            }
            // String arrays (lunar month names, solar terms) with Han entries: blank the entries.
            for (array in document.elements("string-array")) {
                for (item in array.elements("item")) {
                    if (HAN.containsMatchIn(item.textContent)) {
                        item.textContent = ""
                        blanked++
                        touched = true
                    }
                }
            }
            if (touched) save(document, file)
        }
        log.info("Hieroglyphs: $replaced default strings replaced from values-${language.value}, $blanked blanked")
        if (replaced < 500) throw PatchException("only $replaced Chinese default strings replaced")

        var hidden = 0
        res.listFiles { f -> f.isDirectory && (f.name == "layout" || f.name.startsWith("layout-")) }
            ?.forEach { dir ->
                dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                    val text = file.readText()
                    if (LUNAR_VIEW_IDS.none { "@+id/$it\"" in text || "@id/$it\"" in text }) return@forEach
                    val document = parse(file)
                    var touched = false
                    for (element in document.elements("*")) {
                        val id = element.getAttribute("android:id")
                            .removePrefix("@+id/").removePrefix("@id/")
                        if (id in LUNAR_VIEW_IDS) {
                            element.setAttribute("android:visibility", "gone")
                            hidden++
                            touched = true
                        }
                    }
                    if (touched) save(document, file)
                }
            }
        log.info("Lunar UI: $hidden views hidden")
        if (hidden == 0) throw PatchException("no lunar/almanac views found to hide")
    }
}
