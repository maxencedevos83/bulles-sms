package app.bulles.sms.ui

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import java.util.Calendar
import java.util.Locale

/**
 * Liens, adresses e-mail, numéros de téléphone et dates (« demain à 14h », « 12/11 à 15h30 »,
 * « lundi 18h »…) rendus cliquables dans les bulles. Tout est analysé sur le téléphone.
 */
object MessageLinks {
    private val URL = Regex("""(?:https?://|www\.)[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    private val PHONE = Regex("""(?<![\d+])(?:(?:\+|00)33[\s.-]?[1-9]|0[1-9])(?:[\s.-]?\d{2}){4}(?!\d)|(?<![\d+])\+\d{1,3}(?:[\s.-]?\d){7,12}(?!\d)""")

    private const val MONTHS = "janvier|février|fevrier|mars|avril|mai|juin|juillet|août|aout|septembre|octobre|novembre|décembre|decembre|janv|févr|fevr|avr|juil|sept|oct|nov|déc|dec"
    private const val WEEKDAYS = "lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche"
    private const val DAY =
        "(?:aujourd['’]hui|ce soir|ce midi|ce matin|cet après-midi|cet apres-midi|après-demain|apres-demain|demain(?: matin| midi| soir| après-midi| apres-midi)?" +
            "|(?:$WEEKDAYS)(?: prochain)?(?: (?:1er|\\d{1,2})(?! ?h)(?: (?:$MONTHS)\\.?)?)?(?: (?:matin|midi|soir))?" +
            "|(?:le )?\\d{1,2}/\\d{1,2}(?:/\\d{2,4})?" +
            "|(?:le )?(?:1er|\\d{1,2}) (?:$MONTHS)\\.?(?: \\d{4})?)"
    private const val TIME = "(?:[01]?\\d|2[0-3]) ?(?:h|heures?)(?: ?[0-5]\\d)?|(?:[01]?\\d|2[0-3]):[0-5]\\d"
    private val DATE = Regex(
        "(?<![\\p{L}\\d])(?:$DAY(?:,? (?:(?:à|a|vers|dès|des|de) )?(?:$TIME))?|(?:$TIME))(?![\\p{L}\\d])",
        RegexOption.IGNORE_CASE,
    )

    private val TRAILING = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '»', '\'', '"', '…')

    /** Adresses web d'un message (pour l'écran « Infos » de la conversation). */
    fun urls(text: String): List<String> =
        URL.findAll(text).map { normalizeUrl(it.value.trimEnd(*TRAILING)) }.distinct().toList()

    private fun normalizeUrl(url: String) = if (url.startsWith("www.", ignoreCase = true)) "https://$url" else url

    private class Span(val start: Int, val end: Int, val link: LinkAnnotation)

    /**
     * Ajoute les liens au texte déjà mis en forme (surlignage de recherche compris).
     * [onDate] reçoit le début de l'événement et vrai s'il dure toute la journée.
     */
    fun annotate(text: AnnotatedString, onDate: (Long, Boolean) -> Unit): AnnotatedString {
        val raw = text.text
        if (raw.length < 3) return text
        val styles = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
        val dateStyles = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Medium))
        val spans = mutableListOf<Span>()
        fun overlaps(s: Int, e: Int) = spans.any { s < it.end && e > it.start }

        for (m in URL.findAll(raw)) {
            val value = m.value.trimEnd(*TRAILING)
            val end = m.range.first + value.length
            if (value.length > 4) spans += Span(m.range.first, end, LinkAnnotation.Url(normalizeUrl(value), styles))
        }
        for (m in EMAIL.findAll(raw)) {
            if (!overlaps(m.range.first, m.range.last + 1)) {
                spans += Span(m.range.first, m.range.last + 1, LinkAnnotation.Url("mailto:" + m.value, styles))
            }
        }
        for (m in PHONE.findAll(raw)) {
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val digits = m.value.filter { it.isDigit() || it == '+' }
                spans += Span(m.range.first, m.range.last + 1, LinkAnnotation.Url("tel:$digits", styles))
            }
        }
        for (m in DATE.findAll(raw)) {
            if (overlaps(m.range.first, m.range.last + 1)) continue
            val parsed = parse(m.value) ?: continue
            spans += Span(
                m.range.first,
                m.range.last + 1,
                LinkAnnotation.Clickable("date:${parsed.first}", dateStyles) { onDate(parsed.first, parsed.second) },
            )
        }
        if (spans.isEmpty()) return text
        return buildAnnotatedString {
            append(text)
            for (s in spans) {
                when (val link = s.link) {
                    is LinkAnnotation.Url -> addLink(link, s.start, s.end)
                    is LinkAnnotation.Clickable -> addLink(link, s.start, s.end)
                }
            }
        }
    }

    /** Ouvre l'agenda (n'importe quelle app installée) avec un événement pré-rempli. */
    fun addToCalendar(context: Context, begin: Long, allDay: Boolean, description: String) {
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, if (allDay) begin + 24 * 3600_000L else begin + 3600_000L)
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
            .putExtra(CalendarContract.Events.DESCRIPTION, description)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, "Aucune application d'agenda n'est installée.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private val MONTH_INDEX = listOf(
        "jan" to 0, "fév" to 1, "fev" to 1, "mar" to 2, "avr" to 3, "mai" to 4, "juin" to 5,
        "juil" to 6, "aoû" to 7, "aou" to 7, "sep" to 8, "oct" to 9, "nov" to 10, "déc" to 11, "dec" to 11,
    )
    private val WEEKDAY_LIST = WEEKDAYS.split('|')
    private val TIME_PART = Regex("""(?<!\d)([01]?\d|2[0-3]) ?(?:h|heures?)(?: ?([0-5]\d))?|(?<!\d)([01]?\d|2[0-3]):([0-5]\d)""")
    private val NUMERIC_DATE = Regex("""(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?""")
    private val DAY_MONTH = Regex("""(1er|\d{1,2}) ($MONTHS)\.?(?: (\d{4}))?""")
    private val WEEKDAY_NUMBER = Regex("""(?:$WEEKDAYS)(?: prochain)? (1er|\d{1,2})(?! ?h)""")

    /** Début de l'événement et « toute la journée », ou null si l'expression n'est pas une date valable. */
    fun parse(expression: String, now: Calendar = Calendar.getInstance()): Pair<Long, Boolean>? {
        val s = expression.lowercase(Locale.FRENCH).replace('’', '\'')
        val cal = (now.clone() as Calendar).apply {
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        var hasDay = false
        var explicitDate = false
        val time = TIME_PART.find(s.replace(NUMERIC_DATE, " "))

        when {
            s.contains("après-demain") || s.contains("apres-demain") -> { cal.add(Calendar.DAY_OF_YEAR, 2); hasDay = true }
            s.contains("demain") -> { cal.add(Calendar.DAY_OF_YEAR, 1); hasDay = true }
            s.contains("aujourd'hui") || s.startsWith("ce ") || s.startsWith("cet ") -> hasDay = true
        }
        NUMERIC_DATE.find(s)?.let { m ->
            val d = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            if (d !in 1..31 || mo !in 1..12) return null
            val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
            cal.set(Calendar.MONTH, mo - 1)
            cal.set(Calendar.DAY_OF_MONTH, d)
            if (y != null) cal.set(Calendar.YEAR, y)
            if (cal.get(Calendar.DAY_OF_MONTH) != d) return null
            if (y == null && cal.before(startOfDay(now))) cal.add(Calendar.YEAR, 1)
            hasDay = true
            explicitDate = true
        }
        if (!explicitDate) DAY_MONTH.find(s)?.let { m ->
            val d = if (m.groupValues[1] == "1er") 1 else m.groupValues[1].toInt()
            val mo = MONTH_INDEX.firstOrNull { m.groupValues[2].startsWith(it.first) }?.second ?: return null
            cal.set(Calendar.MONTH, mo)
            cal.set(Calendar.DAY_OF_MONTH, d)
            m.groupValues[3].takeIf { it.isNotEmpty() }?.let { cal.set(Calendar.YEAR, it.toInt()) }
            if (cal.get(Calendar.DAY_OF_MONTH) != d) return null
            if (m.groupValues[3].isEmpty() && cal.before(startOfDay(now))) cal.add(Calendar.YEAR, 1)
            hasDay = true
            explicitDate = true
        }
        val weekday = WEEKDAY_LIST.indexOfFirst { s.startsWith(it) }
        if (!explicitDate && weekday >= 0) {
            val number = WEEKDAY_NUMBER.find(s)?.groupValues?.get(1)
            if (number != null) {
                // « samedi 23 » : le prochain 23 du mois.
                val d = if (number == "1er") 1 else number.toInt()
                if (d !in 1..31) return null
                if (cal.get(Calendar.DAY_OF_MONTH) > d) cal.add(Calendar.MONTH, 1)
                cal.set(Calendar.DAY_OF_MONTH, d.coerceAtMost(cal.getActualMaximum(Calendar.DAY_OF_MONTH)))
            } else {
                // Calendar : dimanche = 1 … samedi = 7 ; notre liste : lundi = 0 … dimanche = 6.
                val target = (weekday + 1) % 7 + 1
                var diff = (target - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7
                if (diff == 0 && s.contains("prochain")) diff = 7
                cal.add(Calendar.DAY_OF_YEAR, diff)
            }
            hasDay = true
        }

        var hour: Int? = null
        var minute = 0
        if (time != null) {
            if (time.groupValues[1].isNotEmpty()) {
                hour = time.groupValues[1].toInt()
                minute = time.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0
            } else {
                hour = time.groupValues[3].toInt()
                minute = time.groupValues[4].toInt()
            }
        } else when {
            s.contains("soir") -> hour = 20
            s.contains("midi") && !s.contains("après-midi") && !s.contains("apres-midi") -> hour = 12
            s.contains("après-midi") || s.contains("apres-midi") -> hour = 14
            s.contains("matin") -> hour = 9
        }
        if (!hasDay && hour == null) return null

        if (hour == null) {
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            return startOfDay(cal).timeInMillis to true
        }
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        // Une heure seule déjà passée (« à 9h » le soir) désigne le lendemain.
        if (!hasDay && cal.before(now)) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis to false
    }

    private fun startOfDay(c: Calendar): Calendar = (c.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
}
