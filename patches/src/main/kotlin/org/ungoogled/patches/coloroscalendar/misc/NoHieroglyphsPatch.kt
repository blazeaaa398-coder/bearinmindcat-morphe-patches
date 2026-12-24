package org.ungoogled.patches.coloroscalendar.misc

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.resourcePatch
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference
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
 *  sub-label is drawn by the custom month view in code, not by a layout — that path is cut in
 *  bytecode below (lunarBytecodePatch), together with the bundled CN special-holiday engine. */
private val LUNAR_VIEW_IDS = setOf(
    "day_lunar_date", "lunar", "lunar_date", "top_lunar", "tv_today_lunar_date",
    "tv_today_lunar_date_except", "sub_title_lunar_first_day", "sub_title_lunar_year",
    "almanac_content", "almanac_webview", "constellation_info_layout", "layout_recommend_constellation",
    "layout_sub_constellation", "tv_constellation", "lunar_switch_rl",
)


/**
 * Code-drawn Chinese UI that string blanking cannot reach, measured on 17.9.0 and confirmed on
 * device (clone opens, every month cell carries a lunar sub-label, agenda shows bundled CN
 * holidays). Two single-method cuts, both assert-or-fail on the pinned build:
 *
 * 1. Month-cell lunar/festival sub-labels, first-lunar-day underline and the rest/work badge are
 *    drawn only inside the month view's Chinese-mode gate. mIsExport is never set in the CN
 *    build and mIsChinese is set true at exactly three hardcoded call sites, all through
 *    OplusMonthView.setIsChinese(Z). No-op that setter (non-obfuscated class/method) and the
 *    gate stays false: no lunar label, no festival label, no badge, and the export layout path
 *    recentres the date number. Date numbers, today/selected circle and event dots are drawn
 *    outside the gate. Covers month, week strip and day strip. The lunar text computation still
 *    runs (harmless; nulling it would NPE in draw code that dereferences it unchecked).
 *
 * 2. Agenda CN holidays are app-internal synthetic events from the bundled
 *    assets/calendar_special_holiday.xml (250 entries), not CalendarContract and not the
 *    network, so INTERNET removal never stopped them. Both synthesis paths are gated by the
 *    preferences_special_holiday_key pref getter (default true, no empty-locale branch: uk-UA
 *    gets the CN set by design). Force that getter to Boolean.FALSE, anchored on its unique
 *    string constant: synthetic holidays are deleted/skipped, cached asset content becomes
 *    irrelevant, no clear-data needed. Real events (Google/NL Holiday via CalendarContract) use
 *    a different code path and are untouched. Side effect, accepted: the in-app special-holiday
 *    switch becomes decorative; re-enabling CN holidays is a bundle change, not a toggle.
 *    The holiday asset itself is deliberately not replaced (the ROM-update provider can
 *    re-seed it; the bytecode gate is immune).
 */
private val lunarBytecodePatch = bytecodePatch {
    compatibleWith(COMPATIBILITY_COLOROS_CALENDAR)

    execute {
        val monthView = "Lcom/coloros/calendar/foundation/uikitlib/monthview/OplusMonthView;"
        val setters = mutableClassDefByOrNull(monthView)?.methods?.filter {
            it.name == "setIsChinese" && it.returnType == "V" &&
                it.parameterTypes.joinToString("") == "Z"
        } ?: throw PatchException("OplusMonthView not found — unexpected Calendar build, re-audit first")
        if (setters.size != 1) {
            throw PatchException("expected exactly 1 OplusMonthView.setIsChinese(Z)V, found ${setters.size}")
        }
        setters.single().addInstructions(0, "return-void")
        log.info("Lunar UI: OplusMonthView.setIsChinese is a no-op (no lunar/festival cell labels)")

        // Obfuscated class/method (defpackage.ev6.c on 17.9.0): anchor on the unique pref-key
        // string constant instead of the name, and assert the match is unique.
        val holidayGetters = mutableListOf<Pair<String, String>>()
        classDefForEach { classDef ->
            for (method in classDef.methods) {
                if (method.returnType != "Ljava/lang/Boolean;" || method.parameterTypes.isNotEmpty()) {
                    continue
                }
                val anchored = method.implementation?.instructions?.any { insn ->
                    ((insn as? ReferenceInstruction)?.reference as? StringReference)?.string ==
                        "preferences_special_holiday_key"
                } == true
                if (anchored) holidayGetters += classDef.type to method.name
            }
        }
        if (holidayGetters.size != 1) {
            throw PatchException(
                "expected exactly 1 preferences_special_holiday_key getter, found ${holidayGetters.size}",
            )
        }
        val (getterClass, getterName) = holidayGetters.single()
        val getter = mutableClassDefBy(getterClass).methods.firstOrNull {
            it.name == getterName && it.returnType == "Ljava/lang/Boolean;" &&
                it.parameterTypes.isEmpty()
        } ?: throw PatchException("$getterClass.$getterName()Ljava/lang/Boolean; not found")
        getter.addInstructions(
            0,
            """
                sget-object v0, Ljava/lang/Boolean;->FALSE:Ljava/lang/Boolean;
                return-object v0
            """.trimIndent(),
        )
        log.info("Lunar UI: special-holiday pref forced off ($getterClass.$getterName), CN holidays removed")
    }
}

/**
 * Why hieroglyphs appear at all: stock ships ru/nl/de/fr/zh but no uk, so a Ukrainian-locale phone
 * falls back to the default (values) strings. Measured on 17.9.0, the default strings are mostly
 * English (2,714 strings); exactly 416 contain Han — CN-only almanac/assistant/cloud strings with no
 * ru or en counterpart. Fix at the source: overwrite every default string that contains Han
 * characters with the same-named string from values-ru where one exists, and blank the rest rather
 * than leave Chinese. For the en option the translation source is the default English itself
 * (values-en holds only 4 strings), merged under any values-en overrides. Format specifiers are
 * preserved because replacements are the vendor's own translation of the same string resource.
 */
@Suppress("unused")
val noHieroglyphsPatch = resourcePatch(
    name = "No hieroglyphs, hide lunar UI",
    description = "Default strings become Russian/English instead of Chinese; lunar/almanac/horoscope views hidden; code-drawn lunar month-cell labels and bundled CN special holidays removed (Google/NL events untouched).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_COLOROS_CALENDAR)
    dependsOn(lunarBytecodePatch)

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
        if (language.value == "en") {
            // English is the default language of this build: values-en holds only 4 strings, so the
            // non-Han default strings are the English source and values-en merely overrides them.
            File(res, "values").listFiles { f -> f.name.endsWith(".xml") }?.forEach { file ->
                parse(file).elements("string").forEach { element ->
                    if (!HAN.containsMatchIn(element.textContent)) {
                        translations[element.getAttribute("name")] = element.textContent
                    }
                }
            }
        }
        val sourceDir = File(res, "values-${language.value}")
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
        // Measured on 17.9.0: 416 default strings contain Han and none has a ru counterpart, so nearly
        // all are blanked, not replaced (plus Han string-array entries). Assert the total handled,
        // with margin for decode differences; a wrong build finds ~0 and still fails loudly.
        if (replaced + blanked < 300) {
            throw PatchException("only ${replaced + blanked} Chinese default strings replaced or blanked")
        }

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
