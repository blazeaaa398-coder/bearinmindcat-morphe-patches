package org.ungoogled.patches.colorosclock.misc

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.colorosclock.ColorOsClockCnConstants.COMPATIBILITY_COLOROS_CLOCK_CN
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

private val log = java.util.logging.Logger.getLogger("ColorOSClockCn")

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
 * The Han default strings of CN 17.9.2, measured exactly: 45 of the 906 default strings contain
 * Han (lunar names, date patterns, alarm-not-set card, coui chip/window strings, time-picker
 * labels, the clock_statement3 consent text). Only 5 have a usable vendor translation —
 * questionnaire_ignore_btn in values-ru (694 strings) and coui_chip_collapse/expand/count/tab_unit
 * in values-en (6 strings; the values-en copy of coui_chip_tab_position_in_group is itself
 * Chinese and is rejected by the Han check below, so that one falls through to this map).
 * The other 40 are rendered here. Blanking all of them would break date-format patterns (ymdw &
 * friends are SimpleDateFormat patterns, not prose) and accessibility labels. Lunar month names
 * and clock_statement3 are blanked on purpose: the clone has no lunar UI worth naming, and the
 * consent text promises network/location/Morning-broadcast behaviour the privacy patch removes —
 * an empty statement beats a false one. Pair is (ru, en); format specifiers are preserved
 * exactly. Every entry below exists as a string resource in CN 17.9.2 (measured); the 4 coui
 * entries with a vendor en translation simply never fire while that translation is present.
 */
private val KNOWN_FALLBACKS = mapOf(
    "ymdw" to ("yyyy-MM-dd EEEE" to "yyyy-MM-dd EEEE"),
    "ymdwhm" to ("yyyy-MM-dd EEEE HH:mm" to "yyyy-MM-dd EEEE HH:mm"),
    "ymdwshm" to ("yyyy-MM-dd EEE HH:mm" to "yyyy-MM-dd EEE HH:mm"),
    "abbrev_chinese_date" to ("d MMM" to "MMM d"),
    "card_string_month_and_day" to ("%2\$s.%1\$s" to "%1\$s/%2\$s"),
    "coui_chip_count_format" to ("Всего %s" to "Total %s"),
    "coui_chip_tab_position_in_group" to ("%1\$d из %2\$d" to "%1\$d of %2\$d"),
    "coui_chip_tab_unit" to ("стр." to "pages"),
    "coui_chip_collapse_button_content_description" to ("Свернуть" to "Collapse"),
    "coui_chip_expand_button_content_description" to ("Развернуть" to "Expand"),
    "coui_large_window_name" to ("Большое окно" to "Large window"),
    "coui_middle_window_name" to ("Среднее окно" to "Medium window"),
    "coui_normal_window_name" to ("Обычное окно" to "Normal window"),
    "coui_small_window_name" to ("Маленькое окно" to "Small window"),
    "coui_lunar_leap_string" to ("" to ""),
    "android_time_picker_decrement_hour_button" to ("Уменьшить часы" to "Decrease hour"),
    "android_time_picker_decrement_minute_button" to ("Уменьшить минуты" to "Decrease minute"),
    "android_time_picker_increment_hour_button" to ("Увеличить часы" to "Increase hour"),
    "android_time_picker_increment_minute_button" to ("Увеличить минуты" to "Increase minute"),
    "alarm_not_setup_card_title" to ("Напоминание" to "Reminder"),
    "alarm_not_setup_card_title1" to ("Системное напоминание" to "System reminder"),
    "alarm_not_setup_card_content" to ("Будильник не установлен" to "No alarm is set"),
    "alarm_not_setup_card_click" to ("Нажмите, чтобы посмотреть" to "Tap to view"),
    "alarm_not_setup_click" to ("Нажмите, чтобы посмотреть>>" to "Tap to view>>"),
    "alarm_not_setup_click1" to ("Установить сейчас>>" to "Set now>>"),
    "bottom_recommended_header_title" to ("Ищете другие настройки?" to "Looking for other settings?"),
    "fliud_snooze_back_text" to ("Напомнить позже" to "Remind later"),
    "garb_alarm_to_open" to ("Открыть" to "Open"),
    "garb_alarm_floating_window_authorization_description" to
        ("Включите разрешение на всплывающие окна для быстрого перехода между приложениями" to
            "Allow display over other apps for quick cross-app jumps"),
    "test_weather" to ("Погода" to "Weather"),
    "not_japanse_first_letter" to ("#" to "#"),
    "clock_statement3" to ("" to ""),
    "lunar_january" to ("" to ""), "lunar_februry" to ("" to ""), "lunar_march" to ("" to ""),
    "lunar_april" to ("" to ""), "lunar_may" to ("" to ""), "lunar_june" to ("" to ""),
    "lunar_july" to ("" to ""), "lunar_august" to ("" to ""), "lunar_september" to ("" to ""),
    "lunar_october" to ("" to ""), "lunar_november" to ("" to ""), "lunar_december" to ("" to ""),
)

/**
 * Why hieroglyphs appear at all: stock ships many locales but no uk, so a Ukrainian-locale phone
 * falls back to the default strings — mostly English in this build, with the 45 Han residue above
 * surfacing in lunar names, date patterns and card strings.
 * Fix at the source: overwrite every default string containing Han with the vendor's own
 * translation of the same resource — chosen language first (values-ru / values-en), the other as
 * second chance, values-en-rUS merged into en (16 strings, no overlap with values-en's 6) — then
 * the measured KNOWN_FALLBACKS, then blank. Any locale without its own translation now falls back
 * to Russian/English, never Chinese. Format specifiers survive because replacements are the
 * vendor's own translation of the same string, or specifier-identical renderings above.
 * Hardcoded Han literals in dex (lunar calendar code, CN holiday names) are NOT touched: they
 * render only inside lunar/holiday surfaces the Privacy patch already starves, and rewriting dex
 * literals blind would corrupt format patterns. First device test shows if any surface still
 * shows Han.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs",
    description = "Default strings become Russian/English instead of Chinese where stock has no Ukrainian.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CLOCK_CN)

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
        decode("res/values", "res/values-ru", "res/values-en", "res/values-en-rUS")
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
        val en = load("values-en-rUS") + load("values-en")
        val preferred = if (language.value == "ru") ru else en
        val secondary = if (language.value == "ru") en else ru
        // Measured CN 17.9.2 string counts: values-ru 694, values-en 6 + values-en-rUS 16 with
        // no overlapping names, so the merged en map is 22. Exact counts are the wrong-build
        // guard; the actual sizes are in the message if the decoder ever splits/merges
        // differently than the resource table counts.
        if (ru.size != 694 || en.size != 22) {
            throw PatchException("decoded ${ru.size} ru and ${en.size} en/en-rUS strings, expected 694 and 22")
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
            // entries. Arrays of @string references carry no Han text here; their targets are
            // handled as strings above. Counted apart from the exact string assertions because
            // the audit does not expand array contents.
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
        // Measured CN 17.9.2: exactly 45 Han defaults; 5 with a usable vendor translation
        // (questionnaire_ignore_btn ru; coui_chip collapse/expand/count/tab_unit en — the en
        // copy of coui_chip_tab_position_in_group is itself Han and rejected), 40 from
        // KNOWN_FALLBACKS, 0 blanked. Either language option gives the same counts, because
        // the other language is always the second chance.
        if (hanStrings != 45 || replaced != 5 || known != 40 || blanked != 0) {
            throw PatchException(
                "expected 45 Han defaults (5 vendor, 40 known, 0 blanked), " +
                    "found $hanStrings ($replaced vendor, $known known, $blanked blanked)",
            )
        }
    }
}
