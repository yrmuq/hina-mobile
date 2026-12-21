package dev.hina

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.json.JSONObject

data class RecurrenceRule(
    val mode: String = "scheduled",
    val freq: String = "daily",
    val interval: Int = 1,
    val byWeekday: List<String> = emptyList(),
    val monthlyMode: String? = null,
    val nth: Int? = null,
    val weekday: String? = null,
    val endDate: String? = null,
    val maxCount: Int? = null,
    val completedCount: Int = 0,
)

fun parseWeekday(code: String): DayOfWeek? =
    when (code) {
        "MO" -> DayOfWeek.MONDAY
        "TU" -> DayOfWeek.TUESDAY
        "WE" -> DayOfWeek.WEDNESDAY
        "TH" -> DayOfWeek.THURSDAY
        "FR" -> DayOfWeek.FRIDAY
        "SA" -> DayOfWeek.SATURDAY
        "SU" -> DayOfWeek.SUNDAY
        else -> null
    }

fun extractRule(task: JSONObject): RecurrenceRule? {
    val rec = task.optJSONObject("recurrence")
    if (rec != null) {
        val wds = mutableListOf<String>()
        val arr = rec.optJSONArray("byWeekday")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i)
                if (s.isNotEmpty()) wds.add(s)
            }
        }
        return RecurrenceRule(
            mode = rec.optString("mode", "scheduled").ifBlank { "scheduled" },
            freq = rec.optString("freq", "daily").ifBlank { "daily" },
            interval = rec.optInt("interval", 1).coerceIn(1, 365),
            byWeekday = wds,
            monthlyMode = rec.optString("monthlyMode").ifBlank { null },
            nth = if (rec.has("nth") && !rec.isNull("nth")) rec.optInt("nth") else null,
            weekday = rec.optString("weekday").ifBlank { null },
            endDate = rec.optString("endDate").ifBlank { null },
            maxCount = if (rec.has("maxCount") && !rec.isNull("maxCount")) rec.optInt("maxCount") else null,
            completedCount = rec.optInt("completedCount", task.optInt("completedCount", 0)),
        )
    }
    if (task.optBoolean("daily")) {
        val freq =
            when (task.optString("repeat")) {
                "weekly" -> "weekly"
                "monthly" -> "monthly"
                "yearly" -> "yearly"
                else -> "daily"
            }
        return RecurrenceRule(
            mode = "scheduled",
            freq = freq,
            interval = 1,
            completedCount = task.optInt("completedCount", 0),
        )
    }
    return null
}

private fun nthWeekdayOfMonth(year: Int, month: Int, dow: DayOfWeek, nth: Int): LocalDate? {
    val first = LocalDate.of(year, month, 1)
    val total = first.lengthOfMonth()
    return if (nth > 0) {
        val delta = (dow.value - first.dayOfWeek.value + 7) % 7
        val day = 1 + delta + (nth - 1) * 7
        if (day <= total) LocalDate.of(year, month, day) else null
    } else {
        val last = LocalDate.of(year, month, total)
        val back = (last.dayOfWeek.value - dow.value + 7) % 7
        LocalDate.of(year, month, total - back)
    }
}

private fun stepScheduled(current: LocalDate, anchor: Int, rule: RecurrenceRule): LocalDate? {
    val interval = rule.interval.coerceAtLeast(1).toLong()
    return when (rule.freq) {
        "daily" -> current.plusDays(interval)
        "weekly" -> {
            val wanted =
                rule.byWeekday
                    .mapNotNull { parseWeekday(it)?.value }
                    .distinct()
                    .sorted()
            if (wanted.isEmpty()) return current.plusWeeks(interval)
            val curVal = current.dayOfWeek.value
            val later = wanted.firstOrNull { it > curVal }
            if (later != null) return current.plusDays((later - curVal).toLong())
            val monday = current.minusDays((curVal - 1).toLong())
            monday.plusWeeks(interval).plusDays((wanted.first() - 1).toLong())
        }
        "monthly" -> {
            val target = current.withDayOfMonth(1).plusMonths(interval)
            when (rule.monthlyMode) {
                "last_day" -> target.withDayOfMonth(target.lengthOfMonth())
                "nth_weekday" -> {
                    val wd = rule.weekday?.let(::parseWeekday) ?: return null
                    val n = rule.nth ?: return null
                    nthWeekdayOfMonth(target.year, target.monthValue, wd, n)
                }
                else -> target.withDayOfMonth(anchor.coerceIn(1, target.lengthOfMonth()))
            }
        }
        "yearly" -> {
            val target = current.withDayOfMonth(1).plusYears(interval)
            target.withDayOfMonth(anchor.coerceIn(1, target.lengthOfMonth()))
        }
        else -> null
    }
}

fun missedCount(task: JSONObject, today: LocalDate): Long {
    val rule = extractRule(task) ?: return 0
    val start = runCatching { LocalDate.parse(task.optString("day")) }.getOrNull() ?: return 0
    if (today <= start) return 0
    if (rule.mode == "after_completion") return 1
    val anchor = task.optInt("anchorDay", start.dayOfMonth).coerceIn(1, 31)
    val endLimit = rule.endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val effEnd = listOfNotNull(endLimit, today.minusDays(1)).minOrNull() ?: return 0
    if (effEnd < start) return 0
    if (rule.freq == "daily") {
        return ChronoUnit.DAYS.between(start, effEnd) / rule.interval.coerceAtLeast(1) + 1
    }
    if (rule.freq == "weekly" && rule.byWeekday.isEmpty()) {
        return ChronoUnit.DAYS.between(start, effEnd) / (rule.interval.coerceAtLeast(1) * 7L) + 1
    }
    var cur = start
    var count = 0L
    while (cur < today) {
        if (endLimit != null && cur > endLimit) break
        count++
        if (count >= 10_000) break
        val nxt = stepScheduled(cur, anchor, rule) ?: break
        if (nxt <= cur) break
        cur = nxt
    }
    return count
}

fun nextAfterCompletion(task: JSONObject, today: LocalDate): LocalDate? {
    val rule = extractRule(task) ?: return null
    val start = runCatching { LocalDate.parse(task.optString("day")) }.getOrNull() ?: return null
    val anchor = task.optInt("anchorDay", start.dayOfMonth).coerceIn(1, 31)
    val newCompleted = rule.completedCount + 1
    if (rule.maxCount != null && newCompleted >= rule.maxCount) return null
    val candidate =
        if (rule.mode == "after_completion") {
            stepScheduled(today, today.dayOfMonth, rule) ?: return null
        } else {
            val cutoff = if (today.isAfter(start)) today else start
            when {
                rule.freq == "daily" -> {
                    val step = rule.interval.coerceAtLeast(1).toLong()
                    val k = (ChronoUnit.DAYS.between(start, cutoff) / step + 1).coerceAtLeast(1)
                    start.plusDays(k * step)
                }
                rule.freq == "weekly" && rule.byWeekday.isEmpty() -> {
                    val step = rule.interval.coerceAtLeast(1).toLong() * 7L
                    val k = (ChronoUnit.DAYS.between(start, cutoff) / step + 1).coerceAtLeast(1)
                    start.plusDays(k * step)
                }
                else -> {
                    var cur = start
                    var guard = 0
                    while (!cur.isAfter(cutoff)) {
                        guard++
                        if (guard > 20_000) return null
                        cur = stepScheduled(cur, anchor, rule) ?: return null
                    }
                    cur
                }
            }
        }
    val endLimit = rule.endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    if (endLimit != null && candidate.isAfter(endLimit)) return null
    return candidate
}

// Keep legacy helpers for existing unit tests compatibility.
fun repeatDay(
    start: LocalDate,
    period: String,
    n: Long,
    anchor: Int = start.dayOfMonth,
): LocalDate {
    val result =
        when (period) {
            "yearly" -> start.plusYears(n)
            "monthly" -> start.plusMonths(n)
            "weekly" -> return start.plusWeeks(n)
            else -> return start.plusDays(n)
        }
    return result.withDayOfMonth(anchor.coerceIn(1, result.lengthOfMonth()))
}

fun missed(
    start: LocalDate,
    today: LocalDate,
    period: String,
    anchor: Int = start.dayOfMonth,
): Long {
    val obj =
        JSONObject()
            .put("day", start.toString())
            .put("daily", true)
            .put("repeat", period)
            .put("anchorDay", anchor)
    return missedCount(obj, today)
}
