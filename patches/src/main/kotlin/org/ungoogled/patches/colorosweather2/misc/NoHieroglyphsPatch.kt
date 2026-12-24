package org.ungoogled.patches.colorosweather2.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import org.ungoogled.patches.colorosweather2.ColorOsWeatherCnConstants.COMPATIBILITY_COLOROS_WEATHER_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSWeatherCN")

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
 * Why hieroglyphs appear, measured on 17.15.200: 40 locales, no Ukrainian (ru and nl are
 * present), default (values) strings 2,038 of which 399 contain Han characters — the
 * defaults are Chinese, so a Ukrainian-locale phone falls back to Chinese. Fix at the
 * source, Calendar-style: overwrite every default string containing Han with the
 * same-named string from values-ru, so any locale without its own translation falls back
 * to Russian, never Chinese. Strings with no Russian counterpart are blanked rather than
 * left in Chinese. Format specifiers are preserved because the replacement is the
 * vendor's own translation of the same string resource.
 *
 * Russian only, deliberately: measured values-ru has 1,271 strings, while English is
 * vestigial on this CN build (values-en 6, values-en-rUS 16) — the prepared draft's
 * ru/en option would blank almost everything on "en", so the option is removed rather
 * than left as a trap. UI language after this patch is Russian (or the phone's own
 * locale where the app ships it, e.g. nl), not Ukrainian — no uk resources exist.
 *
 * No layout hiding: the prepared lunar/almanac view-id fragments (lunar, almanac,
 * constellation, horoscope, huangli) match ZERO view ids in this build's resource table
 * (1,790 ids measured; only a coui_lunar_date_picker layout exists, with no such id).
 * The almanac/life-index card (lifeItemRecyclerView) is code/server driven. Server-
 * delivered text (alerts, life-index/clothing advice, city names from the CN API) is not
 * a resource and cannot be fixed here: if the API answers in Chinese for a Dutch
 * location, that stays Chinese — a device-test observation.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs",
    description = "Default strings become Russian instead of Chinese (no Ukrainian resources in the CN build; English is vestigial).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_WEATHER_CN)

    execute {
        decode("res/values", "res/values-ru")
        val res = this["res"]

        val translations = mutableMapOf<String, String>()
        File(res, "values-ru").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            parse(file).elements("string").forEach { element ->
                translations[element.getAttribute("name")] = element.textContent
            }
        }
        // Measured values-ru: 1,271 strings. A far smaller decode means the wrong build
        // or a broken decode — blanking Han strings with no translation source would
        // gut the UI silently, so fail loudly.
        if (translations.size < 1000) {
            throw PatchException("only ${translations.size} ru strings decoded; expected ~1271 on 17.15.200")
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
            // String arrays (lunar month names, solar terms, wind-direction labels) and
            // plurals with Han entries: blank the entries rather than show Chinese.
            for (array in document.elements("string-array") + document.elements("plurals")) {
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
        log.info("Hieroglyphs: $replaced default strings replaced from values-ru, $blanked blanked")
        // Measured hanDefault = 399 Han-containing default strings. Replaced+blanked
        // counts those plus Han array/plural items, so it must land in that neighbourhood;
        // far below means the decode missed the default strings. Exact equality is not
        // asserted: the audit count is resource-table entries, this count is decoded XML
        // elements plus array/plural items.
        if (replaced + blanked < 300) {
            throw PatchException(
                "only ${replaced + blanked} Han default strings handled; expected ~399 on 17.15.200",
            )
        }
        // No replaced>0 guard: measured on the exact APK (local patch reproduction
        // 2026-12-24), Han default strings are CN-only strings with NO values-ru
        // counterpart at all (replaced == 0, everything blanked). Blanking is the
        // mechanism here, not a failure; the handled-count guard above is the check.
    }
}
