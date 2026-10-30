package app.bulles.sms.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

object Format {
    private val zone get() = ZoneId.systemDefault()
    private val time = DateTimeFormatter.ofPattern("HH:mm")
    private val shortDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT)
    private val fullDate = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())

    /** Date affichée dans la liste des conversations. */
    fun listDate(millis: Long): String {
        val dateTime = Instant.ofEpochMilli(millis).atZone(zone)
        val today = LocalDate.now(zone)
        val day = dateTime.toLocalDate()
        return when {
            day == today -> dateTime.format(time)
            day == today.minusDays(1) -> "Hier"
            day.isAfter(today.minusDays(7)) ->
                day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()).replaceFirstChar { it.uppercase() }
            else -> day.format(shortDate)
        }
    }

    /** Séparateur horodaté centré dans une conversation. */
    fun separator(millis: Long): String {
        val dateTime = Instant.ofEpochMilli(millis).atZone(zone)
        val today = LocalDate.now(zone)
        val day = dateTime.toLocalDate()
        val prefix = when {
            day == today -> "Aujourd'hui"
            day == today.minusDays(1) -> "Hier"
            day.isAfter(today.minusDays(7)) ->
                day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()).replaceFirstChar { it.uppercase() }
            else -> dateTime.format(fullDate).replaceFirstChar { it.uppercase() }
        }
        return "$prefix ${dateTime.format(time)}"
    }

    fun initials(name: String): String =
        name.split(' ', '-')
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercase() }
}
