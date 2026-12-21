package dev.hina

import java.time.LocalDate
import java.time.temporal.ChronoUnit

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
    if (today <= start) return 0
    val n =
        when (period) {
            "yearly" -> (today.year - start.year).toLong()
            "monthly" -> ChronoUnit.MONTHS.between(start.withDayOfMonth(1), today.withDayOfMonth(1))
            "weekly" -> ChronoUnit.WEEKS.between(start, today)
            else -> ChronoUnit.DAYS.between(start, today)
        }
    return n + if (repeatDay(start, period, n, anchor) < today) 1 else 0
}
