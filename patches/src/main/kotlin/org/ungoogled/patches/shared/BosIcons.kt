package org.ungoogled.patches.shared

import java.io.File

/**
 * Generated Calendar weekday/date adaptive icons (BOS 1.0.41 candidate1).
 *
 * Only the Calendar date variants are generated, by explicit user request, to match
 * the original international ColorOS launcher look from the user's screenshot (blue
 * Russian weekday over a large real date, light tile by day, black tile at night).
 * Notes/File Manager/Documents glyphs are NOT redrawn here; they reuse the original
 * CN APK icon resources at patch time (see OriginalIcons.kt). No OPPO artwork is
 * copied into this repository or the bundle; the international original is a visual
 * reference for proportions/typography only. Full-bleed background, glyph inside the
 * 66dp safe zone, no baked corner shape — the launcher mask applies.
 */

private fun vector(paths: String): String =
    """
    <?xml version="1.0" encoding="utf-8"?>
    <vector xmlns:android="http://schemas.android.com/apk/res/android"
        android:width="108dp" android:height="108dp"
        android:viewportWidth="108" android:viewportHeight="108">
    $paths
    </vector>
    """.trimIndent() + "\n"

private fun fillPath(data: String, color: String): String =
    """    <path android:pathData="$data" android:fillColor="$color" />"""

private fun strokePath(data: String, color: String, width: Float): String =
    """    <path android:pathData="$data" android:fillColor="#00000000" android:strokeColor="$color" android:strokeWidth="$width" android:strokeLineCap="round" android:strokeLineJoin="round" />"""

private fun background(color: String): String =
    """
    <?xml version="1.0" encoding="utf-8"?>
    <shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
        <solid android:color="$color" />
    </shape>
    """.trimIndent() + "\n"

/**
 * Writes one adaptive icon: [iconName] in mipmap-anydpi, foreground vector [fgName]
 * (light + drawable-night variants), background drawable (light + night). The same
 * foreground doubles as the monochrome layer.
 */
fun writeBosAdaptiveIcon(
    res: File,
    iconName: String,
    fgName: String,
    fgLightPaths: String,
    fgNightPaths: String,
    bgLight: String,
    bgNight: String,
) {
    File(res, "drawable").mkdirs()
    File(res, "drawable-night").mkdirs()
    File(res, "mipmap-anydpi").mkdirs()
    File(res, "drawable/$fgName.xml").writeText(vector(fgLightPaths))
    File(res, "drawable-night/$fgName.xml").writeText(vector(fgNightPaths))
    File(res, "drawable/${iconName}_bg.xml").writeText(background(bgLight))
    File(res, "drawable-night/${iconName}_bg.xml").writeText(background(bgNight))
    File(res, "mipmap-anydpi/$iconName.xml").writeText(
        """
        <?xml version="1.0" encoding="utf-8"?>
        <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
            <background android:drawable="@drawable/${iconName}_bg" />
            <foreground android:drawable="@drawable/$fgName" />
            <monochrome android:drawable="@drawable/$fgName" />
        </adaptive-icon>
        """.trimIndent() + "\n",
    )
}

// Minimal stroke glyphs on a 4x6 grid; only the characters the calendar icon needs.
private val GLYPHS: Map<Char, List<List<Pair<Float, Float>>>> = mapOf(
    '0' to listOf(listOf(1f to 0f, 3f to 0f, 4f to 1f, 4f to 5f, 3f to 6f, 1f to 6f, 0f to 5f, 0f to 1f, 1f to 0f)),
    '1' to listOf(listOf(1.2f to 1f, 2.6f to 0f, 2.6f to 6f)),
    '2' to listOf(listOf(0.5f to 1f, 1f to 0f, 3f to 0f, 4f to 1f, 4f to 2.5f, 0f to 6f, 4f to 6f)),
    '3' to listOf(
        listOf(0.5f to 0.8f, 1f to 0f, 3f to 0f, 4f to 1f, 3.2f to 2.8f, 1.8f to 3f),
        listOf(1.8f to 3f, 3.2f to 3.2f, 4f to 4.5f, 3f to 6f, 1f to 6f, 0.5f to 5.2f),
    ),
    '4' to listOf(listOf(2.8f to 6f, 2.8f to 0f, 0f to 4f, 4f to 4f)),
    '5' to listOf(listOf(4f to 0f, 0.5f to 0f, 0.5f to 2.8f, 3f to 2.8f, 4f to 3.8f, 3.5f to 5.5f, 1f to 6f, 0.3f to 5f)),
    '6' to listOf(listOf(3.8f to 1f, 2f to 0f, 0.5f to 1.5f, 0.3f to 4.5f, 1.2f to 6f, 3f to 6f, 4f to 4.8f, 3.2f to 3.2f, 0.5f to 3.4f)),
    '7' to listOf(listOf(0f to 0f, 4f to 0f, 2f to 6f)),
    '8' to listOf(
        listOf(1f to 0f, 3f to 0f, 4f to 1f, 3f to 3f, 1f to 3f, 0f to 1f, 1f to 0f),
        listOf(1f to 3f, 3f to 3f, 4f to 4.5f, 3f to 6f, 1f to 6f, 0f to 4.5f, 1f to 3f),
    ),
    '9' to listOf(listOf(0.2f to 5f, 2f to 6f, 3.5f to 4.5f, 3.7f to 1.5f, 2.8f to 0f, 1f to 0f, 0f to 1.2f, 0.8f to 2.8f, 3.5f to 2.6f)),
    'A' to listOf(listOf(0f to 6f, 2f to 0f, 4f to 6f), listOf(0.9f to 4f, 3.1f to 4f)),
    'E' to listOf(listOf(4f to 0f, 0f to 0f, 0f to 6f, 4f to 6f), listOf(0f to 3f, 3f to 3f)),
    'F' to listOf(listOf(4f to 0f, 0f to 0f, 0f to 6f), listOf(0f to 3f, 3f to 3f)),
    'H' to listOf(listOf(0f to 0f, 0f to 6f), listOf(4f to 0f, 4f to 6f), listOf(0f to 3f, 4f to 3f)),
    'I' to listOf(listOf(2f to 0f, 2f to 6f), listOf(0.8f to 0f, 3.2f to 0f), listOf(0.8f to 6f, 3.2f to 6f)),
    'M' to listOf(listOf(0f to 6f, 0f to 0f, 2f to 3f, 4f to 0f, 4f to 6f)),
    'N' to listOf(listOf(0f to 6f, 0f to 0f, 4f to 6f, 4f to 0f)),
    'O' to listOf(listOf(1f to 0f, 3f to 0f, 4f to 1f, 4f to 5f, 3f to 6f, 1f to 6f, 0f to 5f, 0f to 1f, 1f to 0f)),
    'R' to listOf(listOf(0f to 6f, 0f to 0f, 3f to 0f, 4f to 1f, 3f to 3f, 0f to 3f), listOf(2.2f to 3f, 4f to 6f)),
    'S' to listOf(listOf(4f to 1f, 3f to 0f, 1f to 0f, 0f to 1.2f, 0.8f to 2.8f, 3.2f to 3.2f, 4f to 4.5f, 3f to 6f, 1f to 6f, 0f to 5f)),
    'T' to listOf(listOf(0f to 0f, 4f to 0f), listOf(2f to 0f, 2f to 6f)),
    'U' to listOf(listOf(0f to 0f, 0f to 4.5f, 1f to 6f, 3f to 6f, 4f to 4.5f, 4f to 0f)),
    'W' to listOf(listOf(0f to 0f, 0.8f to 6f, 2f to 2.5f, 3.2f to 6f, 4f to 0f)),
    // Cyrillic weekday letters: ПН ВТ СР ЧТ ПТ СБ ВС.
    'П' to listOf(listOf(0f to 6f, 0f to 0f, 4f to 0f, 4f to 6f)),
    'Н' to listOf(listOf(0f to 0f, 0f to 6f), listOf(4f to 0f, 4f to 6f), listOf(0f to 3f, 4f to 3f)),
    'В' to listOf(listOf(0f to 0f, 0f to 6f), listOf(0f to 0f, 2.8f to 0f, 4f to 1f, 3.2f to 2.8f, 0f to 3f), listOf(0f to 3f, 3.2f to 3.2f, 4f to 4.6f, 2.8f to 6f, 0f to 6f)),
    'Т' to listOf(listOf(0f to 0f, 4f to 0f), listOf(2f to 0f, 2f to 6f)),
    'С' to listOf(listOf(4f to 1f, 3f to 0f, 1f to 0f, 0f to 1.5f, 0f to 4.5f, 1f to 6f, 3f to 6f, 4f to 5f)),
    'Р' to listOf(listOf(0f to 6f, 0f to 0f, 3f to 0f, 4f to 1.2f, 3f to 3f, 0f to 3f)),
    'Ч' to listOf(listOf(0f to 0f, 0.6f to 2.8f, 4f to 2.8f), listOf(4f to 0f, 4f to 6f)),
    'Б' to listOf(listOf(4f to 0f, 0.4f to 0f, 0f to 2.6f, 2.8f to 2.6f, 4f to 4f, 3f to 6f, 0.8f to 6f, 0f to 4.8f)),
)

private fun strokeText(
    text: String,
    centerX: Float,
    top: Float,
    charWidth: Float,
    charHeight: Float,
    spacing: Float,
    color: String,
    strokeWidth: Float,
): String {
    val total = text.length * charWidth + (text.length - 1) * spacing
    var x = centerX - total / 2
    val out = StringBuilder()
    for (ch in text) {
        val glyph = GLYPHS[ch] ?: continue
        for (line in glyph) {
            val data = line.mapIndexed { i, (gx, gy) ->
                val px = x + gx / 4f * charWidth
                val py = top + gy / 6f * charHeight
                (if (i == 0) "M" else "L") + "%.1f,%.1f".format(px, py)
            }.joinToString(" ")
            out.append(strokePath(data, color, strokeWidth)).append('\n')
        }
        x += charWidth + spacing
    }
    return out.toString().trimEnd()
}

/**
 * Calendar foreground for one weekday/date, original international ColorOS look
 * (user screenshot target: small blue ЧТ over large 24): blue Russian weekday
 * abbreviation (ПН ВТ СР ЧТ ПТ СБ ВС, #1A73E8 as on the stock launcher tile)
 * over a large date number. [dateColor] is black on the light tile, white on the
 * black night tile.
 */
fun bosCalendarForeground(weekday: String, day: Int, dateColor: String): String {
    val weekdayText = strokeText(weekday.uppercase(), 54f, 28f, 7.2f, 10.8f, 2.4f, "#1A73E8", 2.5f)
    val dayText = day.toString()
    val dateText = if (dayText.length == 1) {
        strokeText(dayText, 54f, 45f, 21f, 33f, 0f, dateColor, 5.4f)
    } else {
        strokeText(dayText, 54f, 45f, 19f, 33f, 5f, dateColor, 5.4f)
    }
    return weekdayText + "\n" + dateText
}
