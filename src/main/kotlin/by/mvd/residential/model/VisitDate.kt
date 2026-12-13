package by.mvd.residential.model

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

private val journalDateFormat = DateTimeFormatter.ofPattern("d.M.uuuu").withResolverStyle(ResolverStyle.STRICT)

fun parseVisitDate(value: String): LocalDate? {
    val text = value.trim()
    if (text.isEmpty()) return null
    val format = if ('.' in text) journalDateFormat else DateTimeFormatter.ISO_LOCAL_DATE
    return try {
        LocalDate.parse(text, format).takeIf { it.year in 1..9999 }
    } catch (_: DateTimeParseException) {
        null
    }
}
