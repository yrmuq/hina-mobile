package dev.hina

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

data class Candidate(
    val uid: String,
    val title: String,
    val day: String,
    val description: String,
    val done: Boolean,
    val daily: Boolean,
    val url: String,
)

data class Preview(val tasks: List<Candidate>, val skipped: Int)

fun parseCalendar(source: String): Preview {
    require(source.length <= 2_000_000)
    val entries = mutableListOf<Candidate>()
    var skipped = 0
    var props: MutableMap<String, String>? = null
    var alarm = false
    val unfolded = source.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "")
    for (line in unfolded.lineSequence()) {
        when (line.trimEnd()) {
            "BEGIN:VTODO" -> {
                props = mutableMapOf()
                alarm = false
            }
            "BEGIN:VALARM" -> alarm = true
            "END:VALARM" -> alarm = false
            "BEGIN:VEVENT" -> skipped++
            "END:VTODO" -> {
                val p = props ?: continue
                props = null
                val date = p["DUE"] ?: p["DTSTART"]
                val day =
                    date?.let {
                        runCatching {
                                LocalDate.parse(it.take(8), DateTimeFormatter.BASIC_ISO_DATE)
                                    .toString()
                            }
                            .getOrNull()
                    }
                val repeat = p["RRULE"]
                if (
                    p["UID"].isNullOrBlank() ||
                        p["SUMMARY"].isNullOrBlank() ||
                        (date != null && day == null) ||
                        repeat != null && (repeat != "FREQ=DAILY" || day == null) ||
                        p.containsKey("RECURRENCE-ID") ||
                        p.containsKey("EXDATE")
                ) {
                    skipped++
                    continue
                }
                entries.add(
                    Candidate(
                        p.getValue("UID"),
                        p.getValue("SUMMARY"),
                        day.orEmpty(),
                        p["DESCRIPTION"].orEmpty(),
                        p["STATUS"] == "COMPLETED",
                        repeat != null,
                        p["URL"].orEmpty(),
                    )
                )
                require(entries.size <= 2000)
            }
            else ->
                if (!alarm && line.contains(':')) {
                    props?.put(
                        line.substringBefore(':').substringBefore(';').uppercase(),
                        line
                            .substringAfter(':')
                            .replace("\\n", "\n")
                            .replace("\\,", ",")
                            .replace("\\;", ";"),
                    )
                }
        }
    }
    return Preview(entries.distinctBy { it.uid }, skipped)
}

fun importedId(profile: String, uid: String) =
    UUID.nameUUIDFromBytes("hina-ics:$profile:$uid".toByteArray()).toString()
