package dev.hina

import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class Candidate(
    val uid: String,
    val title: String,
    val day: String,
    val time: String = "",
    val description: String = "",
    val done: Boolean = false,
    val daily: Boolean = false,
    val url: String = "",
    val tags: String = "",
    val priority: Int = 4,
    val offset: String = "",
    val recurrence: JSONObject? = null,
)

data class Preview(val tasks: List<Candidate>, val skipped: Int)

private fun parseRrule(raw: String): JSONObject? {
    if (raw.isBlank()) return null
    val parts =
        raw.split(';').mapNotNull { seg ->
            val idx = seg.indexOf('=')
            if (idx <= 0) null
            else seg.substring(0, idx).trim().uppercase() to seg.substring(idx + 1).trim().uppercase()
        }.toMap()
    val freq =
        when (parts["FREQ"]) {
            "DAILY" -> "daily"
            "WEEKLY" -> "weekly"
            "MONTHLY" -> "monthly"
            "YEARLY" -> "yearly"
            else -> return null
        }
    val interval = (parts["INTERVAL"]?.toIntOrNull() ?: 1).coerceIn(1, 365)
    val byWeekday = JSONArray()
    parts["BYDAY"]?.split(',')?.forEach { token ->
        val code = token.trim().takeLast(2)
        if (code in setOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")) byWeekday.put(code)
    }
    val rule =
        JSONObject()
            .put("mode", "scheduled")
            .put("freq", freq)
            .put("interval", interval)
            .put("byWeekday", byWeekday)
    parts["COUNT"]?.toIntOrNull()?.takeIf { it in 1..10_000 }?.let { rule.put("maxCount", it) }
    parts["UNTIL"]?.take(8)?.let { u ->
        runCatching { LocalDate.parse(u, DateTimeFormatter.BASIC_ISO_DATE).toString() }
            .getOrNull()
            ?.let { rule.put("endDate", it) }
    }
    return rule
}

private fun parseTriggerMinutes(raw: String): Int? {
    val s = raw.trim().removePrefix("-P").takeIf { it != raw.trim() } ?: return null
    val datePart = s.substringBefore('T', s)
    val timePart = if ('T' in s) s.substringAfter('T') else ""
    var days = 0
    var hours = 0
    var mins = 0
    var num = ""
    for (ch in datePart) {
        if (ch.isDigit()) num += ch
        else {
            val v = num.toIntOrNull() ?: 0
            num = ""
            when (ch) {
                'D' -> days += v
                'W' -> days += v * 7
            }
        }
    }
    num = ""
    for (ch in timePart) {
        if (ch.isDigit()) num += ch
        else {
            val v = num.toIntOrNull() ?: 0
            num = ""
            when (ch) {
                'H' -> hours += v
                'M' -> mins += v
            }
        }
    }
    val total = days * 1440 + hours * 60 + mins
    return total.takeIf { it in 0..5_256_000 }
}

fun parseCalendar(source: String): Preview {
    require(source.length <= 4_000_000)
    val entries = mutableListOf<Candidate>()
    var skipped = 0
    var props: MutableMap<String, String>? = null
    var alarm = false
    var alarmOffset: Int? = null
    val unfolded = source.replace("\r\n", "\n").replace("\n ", "").replace("\n\t", "")
    for (line in unfolded.lineSequence()) {
        when (line.trimEnd()) {
            "BEGIN:VTODO" -> {
                props = mutableMapOf()
                alarm = false
                alarmOffset = null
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
                val time =
                    date?.takeIf { 'T' in it }?.substringAfter('T')?.take(4)?.let { hhmm ->
                        if (hhmm.length == 4 && hhmm.all(Char::isDigit)) {
                            val fmt = "${hhmm.substring(0, 2)}:${hhmm.substring(2, 4)}"
                            if (runCatching { LocalTime.parse(fmt) }.isSuccess) fmt else ""
                        } else ""
                    }.orEmpty()
                val repeatRaw = p["RRULE"].orEmpty()
                val recurrence =
                    if (repeatRaw.isEmpty()) null
                    else parseRrule(repeatRaw)?.takeIf { day != null }
                if (
                    p["UID"].isNullOrBlank() ||
                        p["SUMMARY"].isNullOrBlank() ||
                        (date != null && day == null) ||
                        (repeatRaw.isNotEmpty() && recurrence == null)
                ) {
                    skipped++
                    continue
                }
                val prio =
                    when (p["PRIORITY"]?.toIntOrNull() ?: 0) {
                        in 1..3 -> 1
                        in 4..5 -> 2
                        in 6..8 -> 3
                        else -> 4
                    }
                entries.add(
                    Candidate(
                        uid = p.getValue("UID"),
                        title = p.getValue("SUMMARY"),
                        day = day.orEmpty(),
                        time = time,
                        description = p["DESCRIPTION"].orEmpty(),
                        done = p["STATUS"] == "COMPLETED",
                        daily = recurrence != null,
                        url = p["URL"].orEmpty(),
                        tags = p["CATEGORIES"].orEmpty(),
                        priority = prio,
                        offset = alarmOffset?.toString().orEmpty(),
                        recurrence = recurrence,
                    )
                )
                require(entries.size <= 2000)
            }
            else ->
                if (line.contains(':')) {
                    val key = line.substringBefore(':').substringBefore(';').uppercase()
                    val value =
                        line
                            .substringAfter(':')
                            .replace("\\n", "\n")
                            .replace("\\,", ",")
                            .replace("\\;", ";")
                    if (alarm) {
                        if (key == "TRIGGER" && alarmOffset == null) {
                            alarmOffset = parseTriggerMinutes(value)
                        }
                    } else {
                        props?.put(key, value)
                    }
                }
        }
    }
    return Preview(entries.distinctBy { it.uid }, skipped)
}

fun importedId(profile: String, uid: String) =
    UUID.nameUUIDFromBytes("hina-ics:$profile:$uid".toByteArray()).toString()
