package dev.hina

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import org.json.JSONObject

data class OrdinalWeekday(val nth: Int, val weekday: String)

data class RecurrenceRule(
    val mode: String = "scheduled",
    val freq: String = "daily",
    val interval: Int = 1,
    val byWeekday: List<String> = emptyList(),
    val monthlyMode: String? = null,
    val nth: Int? = null,
    val weekday: String? = null,
    val monthlyDays: List<Int> = emptyList(),
    val monthlyWeekdays: List<OrdinalWeekday> = emptyList(),
    val byMonth: List<Int> = emptyList(),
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

fun validateRule(rule: RecurrenceRule): Boolean {
    if (rule.mode !in setOf("scheduled", "after_completion")) return false
    if (rule.freq !in setOf("daily", "weekly", "monthly", "yearly")) return false
    if (rule.interval !in 1..365) return false
    if (rule.byWeekday.size > 7 || rule.byWeekday.any { parseWeekday(it) == null }) return false
    if (rule.monthlyDays.size > 32 || rule.monthlyDays.any { it != -1 && it !in 1..31 }) return false
    if (rule.monthlyWeekdays.size > 35 || rule.monthlyWeekdays.any { it.nth == 0 || it.nth !in -5..5 || parseWeekday(it.weekday) == null }) return false
    if (rule.byMonth.size > 12 || rule.byMonth.any { it !in 1..12 }) return false
    if (rule.monthlyMode != null) {
        if (rule.monthlyMode !in setOf("day_of_month", "last_day", "nth_weekday")) return false
        if (rule.monthlyMode == "nth_weekday" && (rule.nth == null || rule.nth == 0 || rule.nth !in -5..5 || rule.weekday == null || parseWeekday(rule.weekday) == null)) return false
    }
    if (rule.endDate != null && runCatching { LocalDate.parse(rule.endDate) }.isFailure) return false
    if (rule.maxCount != null && rule.maxCount !in 1..10_000) return false
    return true
}

fun extractRule(task: JSONObject): RecurrenceRule? {
    val rec = task.optJSONObject("recurrence")
    if (rec != null) {
        val wds = mutableListOf<String>()
        rec.optJSONArray("byWeekday")?.let { arr ->
            for (i in 0 until arr.length()) {
                if (arr.isNull(i)) continue
                val s = arr.optString(i)
                if (s.isNotEmpty()) wds.add(s)
            }
        }
        val mDays = mutableListOf<Int>()
        rec.optJSONArray("monthlyDays")?.let { arr ->
            for (i in 0 until arr.length()) {
                val d = arr.optInt(i, 0)
                if (d == -1 || d in 1..31) mDays.add(d)
            }
        }
        val mWds = mutableListOf<OrdinalWeekday>()
        rec.optJSONArray("monthlyWeekdays")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val n = obj.optInt("nth", 0)
                val wd = obj.optNonNullString("weekday")
                if (n != 0 && n in -5..5 && parseWeekday(wd) != null) {
                    mWds.add(OrdinalWeekday(n, wd))
                }
            }
        }
        val bMonth = mutableListOf<Int>()
        rec.optJSONArray("byMonth")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.optInt(i, 0)
                if (m in 1..12) bMonth.add(m)
            }
        }
        val rule =
            RecurrenceRule(
                mode = rec.optNonNullString("mode", "scheduled").ifBlank { "scheduled" },
                freq = rec.optNonNullString("freq", "daily").ifBlank { "daily" },
                interval = if (rec.has("interval") && !rec.isNull("interval")) rec.optInt("interval", 1) else 1,
                byWeekday = wds,
                monthlyMode = rec.optNonNullString("monthlyMode").ifBlank { null },
                nth = if (rec.has("nth") && !rec.isNull("nth")) rec.optInt("nth") else null,
                weekday = rec.optNonNullString("weekday").ifBlank { null },
                monthlyDays = mDays,
                monthlyWeekdays = mWds,
                byMonth = bMonth,
                endDate = rec.optNonNullString("endDate").ifBlank { null },
                maxCount = if (rec.has("maxCount") && !rec.isNull("maxCount")) rec.optInt("maxCount") else null,
                completedCount =
                    if (rec.has("completedCount") && !rec.isNull("completedCount")) rec.optInt("completedCount", 0)
                    else task.optInt("completedCount", 0),
            )
        return if (validateRule(rule)) rule else null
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
    return when {
        nth > 0 -> {
            val delta = (dow.value - first.dayOfWeek.value + 7) % 7
            val day = 1 + delta + (nth - 1) * 7
            if (day <= total) LocalDate.of(year, month, day) else null
        }
        nth < 0 -> {
            val last = LocalDate.of(year, month, total)
            val back = (last.dayOfWeek.value - dow.value + 7) % 7
            val shift = back + (-nth - 1) * 7
            if (shift < total) LocalDate.of(year, month, total - shift) else null
        }
        else -> null
    }
}

private fun datesInMonth(year: Int, month: Int, anchor: Int, rule: RecurrenceRule): List<LocalDate> {
    val total = LocalDate.of(year, month, 1).lengthOfMonth()
    val out = mutableListOf<LocalDate>()
    if (rule.monthlyDays.isNotEmpty() || rule.monthlyWeekdays.isNotEmpty()) {
        for (d in rule.monthlyDays) {
            if (d == -1) out.add(LocalDate.of(year, month, total))
            else if (d in 1..total) out.add(LocalDate.of(year, month, d))
        }
        for (ow in rule.monthlyWeekdays) {
            val wd = parseWeekday(ow.weekday) ?: continue
            nthWeekdayOfMonth(year, month, wd, ow.nth)?.let { out.add(it) }
        }
    } else {
        when (rule.monthlyMode) {
            "last_day" -> out.add(LocalDate.of(year, month, total))
            "nth_weekday" -> {
                val wd = rule.weekday?.let(::parseWeekday)
                val n = rule.nth
                if (wd != null && n != null) nthWeekdayOfMonth(year, month, wd, n)?.let { out.add(it) }
            }
            else -> out.add(LocalDate.of(year, month, anchor.coerceIn(1, total)))
        }
    }
    return out.distinct().sorted()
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
            if (rule.monthlyDays.isNotEmpty() || rule.monthlyWeekdays.isNotEmpty()) {
                datesInMonth(current.year, current.monthValue, anchor, rule)
                    .firstOrNull { it.isAfter(current) }
                    ?.let { return it }
            }
            var target = current.withDayOfMonth(1)
            for (step in 1..24) {
                target = target.plusMonths(interval)
                datesInMonth(target.year, target.monthValue, anchor, rule)
                    .firstOrNull()
                    ?.let { return it }
            }
            null
        }
        "yearly" -> {
            if (
                rule.byMonth.isEmpty() &&
                rule.monthlyDays.isEmpty() &&
                rule.monthlyWeekdays.isEmpty() &&
                rule.monthlyMode == null
            ) {
                val target = current.withDayOfMonth(1).plusYears(interval)
                return target.withDayOfMonth(anchor.coerceIn(1, target.lengthOfMonth()))
            }
            val months =
                (if (rule.byMonth.isEmpty()) listOf(current.monthValue) else rule.byMonth)
                    .distinct()
                    .sorted()
            for (m in months) {
                if (m < current.monthValue) continue
                datesInMonth(current.year, m, anchor, rule)
                    .firstOrNull { it.isAfter(current) }
                    ?.let { return it }
            }
            var year = current.year
            for (step in 1..8) {
                year += interval.toInt()
                for (m in months) {
                    datesInMonth(year, m, anchor, rule).firstOrNull()?.let { return it }
                }
            }
            null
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

fun nextAfterCompletion(task: JSONObject, today: LocalDate): LocalDate? =
    advanceRepeat(task, today.atTime(java.time.LocalTime.MAX))?.first

internal fun advanceRepeat(task: JSONObject, completed: java.time.LocalDateTime): Pair<LocalDate, Long>? {
    val rule = extractRule(task) ?: return null
    val start = runCatching { LocalDate.parse(task.optString("day")) }.getOrNull() ?: return null
    val anchor = task.optInt("anchorDay", start.dayOfMonth).coerceIn(1, 31)
    val today = completed.toLocalDate()
    var consumed = maxOf(
        rule.completedCount.toLong(),
        task.optJSONObject("recurrence")?.optLong("consumedCount") ?: 0L,
    )
    val limit = rule.maxCount?.toLong() ?: Long.MAX_VALUE
    if (consumed >= limit - 1) return null
    val candidate = if (rule.mode == "after_completion") {
        consumed++
        stepScheduled(today, today.dayOfMonth, rule) ?: return null
    } else {
        val time = runCatching { java.time.LocalTime.parse(task.optNonNullString("time")) }.getOrNull()
        val cutoff = if (today > start && time != null && time > completed.toLocalTime())
            today.minusDays(1) else maxOf(start, today)
        if (rule.freq == "daily" || (rule.freq == "weekly" && rule.byWeekday.isEmpty())) {
            val step = rule.interval * if (rule.freq == "daily") 1L else 7L
            val slots = ChronoUnit.DAYS.between(start, cutoff) / step + 1
            consumed += slots
            start.plusDays(slots * step)
        } else {
            var cur = start
            var guard = 0
            while (cur <= cutoff) {
                if (++consumed >= limit || ++guard > 20_000) return null
                cur = stepScheduled(cur, anchor, rule) ?: return null
            }
            cur
        }
    }
    if (consumed >= limit || (rule.endDate != null && candidate > LocalDate.parse(rule.endDate)))
        return null
    return candidate to consumed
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
