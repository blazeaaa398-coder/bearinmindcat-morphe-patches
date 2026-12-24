package org.ungoogled.patches.coloroscalculator.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.coloroscalculator.ColorOsCalculatorCnConstants.COMPATIBILITY_COLOROS_CALCULATOR_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSCalculatorCn")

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
 * The Han default strings of CN 17.4.4, measured exactly: 20 of the 731 default strings contain Han
 * (mode labels 基础/科学/换算, lunar month names, date patterns, coui_lunar_leap_string,
 * bottom_recommended_header_title), and none of the 20 has a values-ru (409 strings) or
 * values-en-rUS (16 strings; this build ships no values-en at all) counterpart. So on this build
 * the vendor-translation path below replaces 0 and this map does all the work — the opposite of
 * the prepared code's expectation that a CN build would replace hundreds. The default strings are
 * mostly English already; only this residue is Chinese.
 * Blanking all of them would break date-format patterns (ymdw & friends are SimpleDateFormat
 * patterns, not prose) and the mode labels, so each gets a plain ru/en rendering. Lunar month
 * names are blanked on purpose: the clone has no lunar UI worth naming, and an empty sub-label
 * beats 腊月. Pair is (ru, en); format specifiers are preserved exactly.
 * The 12 further entries the prepared map carried (abbrev_chinese_date, card_string_month_and_day,
 * coui_chip_*, coui_*_window_name, not_japanse_first_letter) do not exist as string resources in
 * CN 17.4.4 — they were Global-proxy residue and are removed, so every entry below is measured.
 */
private val KNOWN_FALLBACKS = mapOf(
    "ymdw" to ("yyyy-MM-dd EEEE" to "yyyy-MM-dd EEEE"),
    "ymdwhm" to ("yyyy-MM-dd EEEE HH:mm" to "yyyy-MM-dd EEEE HH:mm"),
    "ymdwshm" to ("yyyy-MM-dd EEE HH:mm" to "yyyy-MM-dd EEE HH:mm"),
    "coui_lunar_leap_string" to ("" to ""),
    "calculator_mode_basic" to ("Обычный" to "Basic"),
    "calculator_mode_science" to ("Научный" to "Scientific"),
    "calculator_mode_convert" to ("Конвертер" to "Converter"),
    "bottom_recommended_header_title" to ("Ищете другие настройки?" to "Looking for other settings?"),
    "lunar_january" to ("" to ""), "lunar_februry" to ("" to ""), "lunar_march" to ("" to ""),
    "lunar_april" to ("" to ""), "lunar_may" to ("" to ""), "lunar_june" to ("" to ""),
    "lunar_july" to ("" to ""), "lunar_august" to ("" to ""), "lunar_september" to ("" to ""),
    "lunar_october" to ("" to ""), "lunar_november" to ("" to ""), "lunar_december" to ("" to ""),
)

/**
 * Why hieroglyphs appear at all: stock ships many locales but no uk, so a Ukrainian-locale phone
 * falls back to the default strings — mostly English in this build, with the 20 Han residue above
 * surfacing in mode labels, date patterns and lunar names.
 * Fix at the source: overwrite every default string containing Han with the vendor's own
 * translation of the same resource — chosen language first (values-ru / values-en-rUS; there is
 * no values-en to decode), the other as second chance — then the measured KNOWN_FALLBACKS, then
 * blank. Any locale without its own translation now falls back to Russian/English, never Chinese.
 * Format specifiers survive because replacements are the vendor's own translation of the same
 * string, or specifier-identical renderings above.
 * Hardcoded Han literals in dex (lunar calendar code) are NOT touched: they render only inside
 * lunar surfaces, and rewriting dex literals blind would corrupt format patterns. First device
 * test shows if any surface still shows Han.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs",
    description = "Default strings become Russian/English instead of Chinese where stock has no Ukrainian.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALCULATOR_CN)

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
        decode("res/values", "res/values-ru", "res/values-en-rUS")
        val res = this["res"]

        fun load(dirName: String): Map<String, String> {
            val dir = File(res, dirName)
            if (!dir.isDirectory) return emptyMap()
            val out = mutableMapOf<String, String>()
            dir.listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                parse(file).elements("string").forEach { element ->
                    out[element.getAttribute("name")] = element.textContent
                }
            }
            return out
        }

        val ru = load("values-ru")
        val en = load("values-en-rUS")
        val preferred = if (language.value == "ru") ru else en
        val secondary = if (language.value == "ru") en else ru
        // Measured CN 17.4.4: resource table values-ru 409, values-en-rUS 16, no values-en;
        // the Morphe decoder yields 415 ru entries (duplicates across decoded files collapse
        // differently than resource-table entries). Threshold guard, verified by local patch
        // reproduction against the exact APK on 2026-12-24.
        if (ru.size < 380 || en.size != 16) {
            throw PatchException("decoded ${ru.size} ru and ${en.size} en-rUS strings, expected ~415 and 16")
        }

        var hanStrings = 0
        var replaced = 0
        var known = 0
        var blanked = 0
        var arrayBlanked = 0
        File(res, "values").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
            val document = parse(file)
            var touched = false
            for (element in document.elements("string")) {
                if (!HAN.containsMatchIn(element.textContent)) continue
                hanStrings++
                val name = element.getAttribute("name")
                val translation = preferred[name]?.takeUnless { HAN.containsMatchIn(it) }
                    ?: secondary[name]?.takeUnless { HAN.containsMatchIn(it) }
                when {
                    translation != null -> {
                        element.textContent = translation
                        replaced++
                    }
                    name in KNOWN_FALLBACKS -> {
                        val pair = KNOWN_FALLBACKS.getValue(name)
                        element.textContent = if (language.value == "ru") pair.first else pair.second
                        known++
                    }
                    else -> {
                        element.textContent = ""
                        blanked++
                    }
                }
                touched = true
            }
            // String arrays (lunar months, solar terms) with literal Han entries: blank the
            // entries. Arrays of @string references (coui_lunar_month) carry no Han text here;
            // their targets are handled as strings above. Counted apart from the exact string
            // assertions because the audit does not expand array contents.
            for (array in document.elements("string-array")) {
                for (item in array.elements("item")) {
                    if (HAN.containsMatchIn(item.textContent)) {
                        item.textContent = ""
                        arrayBlanked++
                        touched = true
                    }
                }
            }
            if (touched) save(document, file)
        }
        log.info(
            "Hieroglyphs: $hanStrings Han default strings, $replaced replaced from vendor " +
                "${language.value}/other, $known from known fallbacks, $blanked blanked, " +
                "$arrayBlanked array entries blanked",
        )
        // Measured CN 17.4.4: exactly 20 Han defaults, none with a vendor ru/en-rUS translation,
        // all 20 in KNOWN_FALLBACKS. Either language option gives the same counts.
        if (hanStrings != 20 || replaced != 0 || known != 20 || blanked != 0) {
            throw PatchException(
                "expected 20 Han defaults (0 vendor, 20 known, 0 blanked), " +
                    "found $hanStrings ($replaced vendor, $known known, $blanked blanked)",
            )
        }
    }
}
