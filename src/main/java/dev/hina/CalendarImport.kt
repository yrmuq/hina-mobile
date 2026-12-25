package dev.hina

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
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
    val reminders: List<Int> = emptyList(),
    val anchorDay: Int? = null,
    val recurrence: JSONObject? = null,
    val parentUid: String? = null,
    val zone: String = "",
    val completedAt: String = "",
)

data class ImportList(
    val name: String,
    val color: String,
    val tasks: List<Candidate>,
    val skipped: Int,
    val subtasks: Int,
    val done: Int,
)

data class Preview(
    val tasks: List<Candidate>,
    val skipped: Int,
    val warnings: List<String> = emptyList(),
    val lists: List<ImportList> = emptyList(),
    val source: String = "ics",
)

private const val MAX_CAL_BYTES = 32_000_000
private const val MAX_TASKS_PER_LIST = 50_000
private const val MAX_REMINDERS = 20
private const val MAX_SUBTASKS = 100

private data class PropVal(
    val value: String,
    val valueParam: String? = null,
    val tzidParam: String? = null,
)

private class ImportStats {
    var skipped = 0
    var eventsSkipped = 0
    var cancelledSkipped = 0
    var tzConverted = 0
    var dtstartCollapsed = 0
    var unsupportedRrule = 0
    var recurringNoDate = 0
    var ignoredAlarms = 0
    var flattenedSubtaskNotes = 0
    val unknownTzids = sortedSetOf<String>()

    fun warnings(): List<String> {
        val out = mutableListOf<String>()
        if (tzConverted > 0) out.add("Converted $tzConverted UTC/TZID timestamps to local time")
        if (unknownTzids.isNotEmpty())
            out.add("Unknown timezone(s) kept as wall time: ${unknownTzids.joinToString(", ")}")
        if (dtstartCollapsed > 0) out.add("DTSTART omitted on $dtstartCollapsed tasks that also had DUE")
        if (unsupportedRrule > 0) out.add("Skipped $unsupportedRrule tasks with unsupported recurrence rules")
        if (recurringNoDate > 0) out.add("Skipped $recurringNoDate recurring tasks without due or start date")
        if (cancelledSkipped > 0) out.add("Skipped $cancelledSkipped cancelled tasks")
        if (eventsSkipped > 0) out.add("Ignored $eventsSkipped calendar events")
        if (ignoredAlarms > 0) out.add("Ignored $ignoredAlarms unsupported/absolute reminders")
        if (flattenedSubtaskNotes > 0)
            out.add("Flattened $flattenedSubtaskNotes subtasks that had extra metadata (notes/dates)")
        return out
    }
}

private fun unescapeIcal(raw: String): String {
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        if (ch == '\\' && i + 1 < raw.length) {
            when (val next = raw[i + 1]) {
                'n', 'N' -> sb.append('\n')
                ',' -> sb.append(',')
                ';' -> sb.append(';')
                '\\' -> sb.append('\\')
                else -> {
                    sb.append('\\')
                    sb.append(next)
                }
            }
            i += 2
        } else {
            sb.append(ch)
            i++
        }
    }
    return sb.toString()
}

private fun parseParam(keyAndParams: String, wanted: String): String? {
    val parts = keyAndParams.split(';')
    for (idx in 1 until parts.size) {
        val seg = parts[idx]
        val eq = seg.indexOf('=')
        if (eq > 0 && seg.substring(0, eq).trim().equals(wanted, ignoreCase = true)) {
            return seg.substring(eq + 1).trim().trim('"')
        }
    }
    return null
}

private fun parseUtcOffset(raw: String): ZoneOffset? {
    val s = raw.trim()
    val sign =
        when {
            s.startsWith('+') -> 1
            s.startsWith('-') -> -1
            else -> return null
        }
    val digits = s.drop(1).filter { it.isDigit() }
    if (digits.length != 4 && digits.length != 6) return null
    val h = digits.substring(0, 2).toIntOrNull() ?: return null
    val m = digits.substring(2, 4).toIntOrNull() ?: return null
    val sec = if (digits.length == 6) digits.substring(4, 6).toIntOrNull() ?: return null else 0
    if (h > 23 || m > 59 || sec > 59) return null
    return runCatching { ZoneOffset.ofTotalSeconds(sign * (h * 3600 + m * 60 + sec)) }.getOrNull()
}

private fun parseVTimezones(unfolded: String): Map<String, ZoneOffset> {
    val map = mutableMapOf<String, ZoneOffset>()
    var inVz = false
    var inStd = false
    var tzid = ""
    var offset: ZoneOffset? = null
    for (line in unfolded.lineSequence()) {
        when (line.trimEnd()) {
            "BEGIN:VTIMEZONE" -> {
                inVz = true
                inStd = false
                tzid = ""
                offset = null
            }
            "END:VTIMEZONE" -> {
                if (inVz && tzid.isNotEmpty() && offset != null) map[tzid] = offset
                inVz = false
            }
            "BEGIN:STANDARD" -> if (inVz) inStd = true
            "END:STANDARD" -> if (inVz) inStd = false
            else ->
                if (inVz && line.contains(':')) {
                    val key = line.substringBefore(':').substringBefore(';').uppercase()
                    val v = line.substringAfter(':').trim()
                    if (key == "TZID") tzid = v
                    else if (key == "TZOFFSETTO" && (inStd || offset == null)) {
                        parseUtcOffset(v)?.let { offset = it }
                    }
                }
        }
    }
    return map
}

private fun resolveZone(tzid: String, vtz: Map<String, ZoneOffset>): ZoneId? {
    val clean = tzid.trim()
    if (clean.uppercase() in setOf("UTC", "GMT", "ETC/UTC", "ETC/GMT", "Z")) return ZoneOffset.UTC
    runCatching { ZoneId.of(clean) }.getOrNull()?.let {
        return it
    }
    return vtz[clean]
}

private fun parseIcalDatetime(
    raw: String,
    valueParam: String?,
    tzidParam: String?,
    vtz: Map<String, ZoneOffset>,
    targetZone: ZoneId,
    stats: ImportStats,
): Pair<LocalDate, String>? {
    val s = raw.trim()
    if (s.length < 8) return null
    val date =
        runCatching { LocalDate.parse(s.take(8), DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
            ?: return null
    if (valueParam?.equals("DATE", ignoreCase = true) == true || 'T' !in s) {
        return date to ""
    }
    val isUtc = s.endsWith('Z', ignoreCase = true)
    val timeDigits = s.substringAfter('T').trimEnd('Z', 'z')
    if (timeDigits.length < 4 || !timeDigits.take(4).all(Char::isDigit)) return null
    val h = timeDigits.substring(0, 2).toIntOrNull() ?: return null
    val m = timeDigits.substring(2, 4).toIntOrNull() ?: return null
    val sec =
        if (timeDigits.length >= 6 && timeDigits.substring(4, 6).all(Char::isDigit))
            timeDigits.substring(4, 6).toIntOrNull() ?: 0
        else 0
    if (h !in 0..23 || m !in 0..59 || sec !in 0..59) return null
    val naive = LocalDateTime.of(date, LocalTime.of(h, m, sec))
    if (isUtc) {
        val local = Instant.from(naive.atOffset(ZoneOffset.UTC)).atZone(targetZone)
        stats.tzConverted++
        return local.toLocalDate() to String.format(java.util.Locale.ROOT, "%02d:%02d", local.hour, local.minute)
    }
    if (!tzidParam.isNullOrBlank()) {
        val srcZone = resolveZone(tzidParam, vtz)
        if (srcZone != null) {
            val local = naive.atZone(srcZone).withZoneSameInstant(targetZone)
            if (local.toLocalDateTime() != naive) stats.tzConverted++
            return local.toLocalDate() to String.format(java.util.Locale.ROOT, "%02d:%02d", local.hour, local.minute)
        }
        stats.unknownTzids.add(tzidParam)
    }
    return date to String.format(java.util.Locale.ROOT, "%02d:%02d", h, m)
}

private fun parseOrdinalWeekday(token: String): Pair<Int?, String>? {
    val t = token.trim().uppercase()
    if (t.length < 2) return null
    val wd = t.takeLast(2)
    if (wd !in setOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")) return null
    val numPart = t.dropLast(2)
    if (numPart.isEmpty()) return null to wd
    val n = numPart.toIntOrNull() ?: return null
    if (n == 0 || n !in -5..5) return null
    return n to wd
}

private fun parseRrule(
    raw: String,
    vtz: Map<String, ZoneOffset>,
    targetZone: ZoneId,
): Pair<JSONObject, Int?>? {
    if (raw.isBlank()) return null
    val parts =
        raw.split(';').mapNotNull { seg ->
            val idx = seg.indexOf('=')
            if (idx <= 0) null
            else seg.substring(0, idx).trim().uppercase() to seg.substring(idx + 1).trim().uppercase()
        }.toMap()
    if (listOf("BYWEEKNO", "BYYEARDAY", "BYHOUR", "BYMINUTE", "BYSECOND").any { it in parts }) {
        return null
    }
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
    val rule =
        JSONObject()
            .put("mode", "scheduled")
            .put("freq", freq)
            .put("interval", interval)
            .put("byWeekday", byWeekday)
    var anchorOverride: Int? = null

    when (freq) {
        "weekly" -> {
            parts["BYDAY"]?.let { rawDays ->
                val seen = mutableSetOf<String>()
                for (tok in rawDays.split(',')) {
                    val (ord, wd) = parseOrdinalWeekday(tok) ?: return null
                    if (ord != null) return null
                    if (seen.add(wd)) byWeekday.put(wd)
                }
            }
        }
        "monthly", "yearly" -> {
            if (freq == "yearly") {
                parts["BYMONTH"]?.let { rawBm ->
                    val months = mutableListOf<Int>()
                    for (tok in rawBm.split(',')) {
                        val m = tok.trim().toIntOrNull() ?: return null
                        if (m !in 1..12) return null
                        if (m !in months) months.add(m)
                    }
                    if (months.isNotEmpty()) {
                        months.sort()
                        rule.put("byMonth", JSONArray(months))
                    }
                }
            }
            parts["BYMONTHDAY"]?.let { rawBmd ->
                val days = mutableListOf<Int>()
                for (tok in rawBmd.split(',')) {
                    val d = tok.trim().toIntOrNull() ?: return null
                    if (d != -1 && d !in 1..31) return null
                    if (d !in days) days.add(d)
                }
                if (days.isEmpty()) return null
                if (freq == "monthly" && days.size == 1 && "BYDAY" !in parts) {
                    if (days[0] == -1) rule.put("monthlyMode", "last_day")
                    else {
                        rule.put("monthlyMode", "day_of_month")
                        anchorOverride = days[0]
                    }
                } else {
                    rule.put("monthlyDays", JSONArray(days))
                }
            }
            parts["BYDAY"]?.let { rawByday ->
                val bydayTokens = rawByday.split(',')
                val setposList =
                    parts["BYSETPOS"]?.let { rawSp ->
                        val parsed = mutableListOf<Int>()
                        for (tok in rawSp.split(',')) {
                            val sp = tok.trim().toIntOrNull() ?: return null
                            if (sp == 0 || sp !in -5..5) return null
                            parsed.add(sp)
                        }
                        if (parsed.isEmpty() || bydayTokens.size != 1) return null
                        parsed
                    }.orEmpty()
                val wds = mutableListOf<Pair<Int, String>>()
                for (tok in bydayTokens) {
                    val (ord, wd) = parseOrdinalWeekday(tok) ?: return null
                    if (ord != null) {
                        if (ord to wd !in wds) wds.add(ord to wd)
                    } else if (setposList.isNotEmpty()) {
                        for (sp in setposList) {
                            if (sp to wd !in wds) wds.add(sp to wd)
                        }
                    } else {
                        return null
                    }
                    if (wds.size > 35) return null
                }
                if (wds.isEmpty()) return null
                if (freq == "monthly" && wds.size == 1 && "BYMONTHDAY" !in parts) {
                    rule.put("monthlyMode", "nth_weekday").put("nth", wds[0].first).put("weekday", wds[0].second)
                } else {
                    val arr = JSONArray()
                    wds.forEach { (n, wd) -> arr.put(JSONObject().put("nth", n).put("weekday", wd)) }
                    rule.put("monthlyWeekdays", arr)
                }
            }
        }
    }

    parts["COUNT"]?.let { rawCount ->
        val c = rawCount.toIntOrNull() ?: return null
        if (c !in 1..10_000) return null
        rule.put("maxCount", c)
    }
    parts["UNTIL"]?.let { u ->
        val dummy = ImportStats()
        parseIcalDatetime(u, null, null, vtz, targetZone, dummy)?.let { (d, _) ->
            rule.put("endDate", d.toString())
        }
    }
    return rule to anchorOverride
}

private fun parseTriggerMinutes(raw: String): Int? {
    val trimmed = raw.trim()
    if (trimmed == "PT0S" || trimmed == "P0D" || trimmed == "-PT0S" || trimmed == "-P0D") return 0
    val s = trimmed.removePrefix("-P").takeIf { it != trimmed } ?: return null
    val datePart = s.substringBefore('T', s)
    val timePart = if ('T' in s) s.substringAfter('T') else ""
    var days = 0L
    var hours = 0L
    var mins = 0L
    var num = ""
    for (ch in datePart) {
        if (ch.isDigit()) num += ch
        else {
            val v = num.toLongOrNull() ?: return null
            num = ""
            when (ch) {
                'D' -> days += v
                'W' -> days += v * 7
                else -> return null
            }
        }
    }
    num = ""
    for (ch in timePart) {
        if (ch.isDigit()) num += ch
        else {
            val v = num.toLongOrNull() ?: return null
            num = ""
            when (ch) {
                'H' -> hours += v
                'M' -> mins += v
                'S' -> if (v >= 30) mins += 1
                else -> return null
            }
        }
    }
    val total = days * 1440 + hours * 60 + mins
    return total.takeIf { it in 0..5_256_000 }?.toInt()
}

private fun resolveFullSubtasks(rawItems: List<Pair<Candidate, String?>>): List<Candidate> {
    val n = rawItems.size
    val uidToIdx = rawItems.withIndex().associate { (i, pair) -> pair.first.uid to i }
    val parentIdx = IntArray(n) { -1 }
    for (i in 0 until n) {
        val pu = rawItems[i].second ?: continue
        val pi = uidToIdx[pu] ?: continue
        if (pi != i) parentIdx[i] = pi
    }
    for (i in 0 until n) {
        var cur = parentIdx[i]
        var steps = 0
        while (cur >= 0) {
            if (cur == i || steps > n) {
                parentIdx[i] = -1
                break
            }
            cur = parentIdx[cur]
            steps++
        }
    }
    val depth = IntArray(n)
    for (i in 0 until n) {
        var cur = i
        var d = 0
        while (parentIdx[cur] >= 0) {
            cur = parentIdx[cur]
            d++
        }
        depth[i] = d
    }
    val order = (0 until n).sortedWith(compareBy({ depth[it] }, { it }))
    return order.map { i ->
        val cand = rawItems[i].first
        val pi = parentIdx[i]
        if (pi >= 0) cand.copy(parentUid = rawItems[pi].first.uid) else cand.copy(parentUid = null)
    }
}

internal fun resolveSubtasksAcrossLists(
    rawGroups: List<Triple<String, String, Triple<List<Pair<Candidate, String?>>, Int, List<String>>>>,
): Preview {
    data class Entry(val listIdx: Int, val cand: Candidate, val rawParent: String?)
    val flat = mutableListOf<Entry>()
    val seenUids = mutableSetOf<String>()
    val meta = mutableListOf<Triple<String, String, Int>>()
    val warnings = mutableListOf<String>()
    var totalSkipped = 0
    for ((idx, grp) in rawGroups.withIndex()) {
        val (name, color, payload) = grp
        val (items, skipped, listWarns) = payload
        meta.add(Triple(name, color, skipped))
        totalSkipped += skipped
        listWarns.forEach { warnings.add("$name: $it") }
        for ((c, pu) in items) {
            if (seenUids.add(c.uid)) flat.add(Entry(idx, c, pu))
        }
    }
    val n = flat.size
    val uidToIdx = flat.withIndex().associate { (i, e) -> e.cand.uid to i }
    val parentIdx = IntArray(n) { -1 }
    for (i in 0 until n) {
        val pu = flat[i].rawParent ?: continue
        val pi = uidToIdx[pu] ?: continue
        if (pi != i) parentIdx[i] = pi
    }
    for (i in 0 until n) {
        var cur = parentIdx[i]
        var steps = 0
        while (cur >= 0) {
            if (cur == i || steps > n) {
                parentIdx[i] = -1
                break
            }
            cur = parentIdx[cur]
            steps++
        }
    }
    val rootOf = IntArray(n)
    val depth = IntArray(n)
    for (i in 0 until n) {
        var cur = i
        var d = 0
        while (parentIdx[cur] >= 0) {
            cur = parentIdx[cur]
            d++
        }
        rootOf[i] = cur
        depth[i] = d
    }
    val order = (0 until n).sortedWith(compareBy({ depth[it] }, { it }))
    val perList = Array(meta.size) { mutableListOf<Candidate>() }
    val allTasks = mutableListOf<Candidate>()
    for (i in order) {
        val entry = flat[i]
        val pi = parentIdx[i]
        val resolved =
            if (pi >= 0) entry.cand.copy(parentUid = flat[pi].cand.uid)
            else entry.cand.copy(parentUid = null)
        // Keep the whole subtree in the root ancestor's list.
        val targetListIdx = flat[rootOf[i]].listIdx
        perList[targetListIdx].add(resolved)
        allTasks.add(resolved)
    }
    val lists =
        meta.mapIndexedNotNull { idx, (name, color, skipped) ->
            val tasks = perList[idx]
            if (tasks.isEmpty()) null
            else
                ImportList(
                    name = name,
                    color = color,
                    tasks = tasks,
                    skipped = skipped,
                    subtasks = tasks.count { !it.parentUid.isNullOrEmpty() },
                    done = tasks.count { it.done },
                )
        }
    return Preview(allTasks, totalSkipped, warnings, lists, "caldav")
}

internal fun parseCalendarRaw(
    source: String,
    targetZone: ZoneId = ZoneId.systemDefault(),
): Triple<List<Pair<Candidate, String?>>, Int, List<String>> {
    require(source.toByteArray().size <= MAX_CAL_BYTES)
    val unfolded =
        source.replace("\r\n", "\n").replace("\r", "\n").replace("\n ", "").replace("\n\t", "")
    val vtz = parseVTimezones(unfolded)
    val rawItems = mutableListOf<Pair<Candidate, String?>>()
    val stats = ImportStats()
    val seen = mutableSetOf<String>()
    var props: MutableMap<String, PropVal>? = null
    var parentUid: String? = null
    var alarm = false
    var alarmAction = ""
    var alarmTrigger: Pair<String, String?>? = null
    val alarms = mutableListOf<Int>()

    for (line in unfolded.lineSequence()) {
        val trimmed = line.trimEnd()
        when (trimmed) {
            "BEGIN:VTODO" -> {
                props = mutableMapOf()
                parentUid = null
                alarm = false
                alarms.clear()
            }
            "BEGIN:VALARM" ->
                if (props != null) {
                    alarm = true
                    alarmAction = ""
                    alarmTrigger = null
                }
            "END:VALARM" ->
                if (props != null && alarm) {
                    alarm = false
                    val actionOk =
                        alarmAction.isEmpty() ||
                            alarmAction.equals("DISPLAY", ignoreCase = true) ||
                            alarmAction.equals("AUDIO", ignoreCase = true)
                    val trig = alarmTrigger
                    alarmTrigger = null
                    if (trig != null) {
                        val isAbs = trig.second?.equals("DATE-TIME", ignoreCase = true) == true
                        if (actionOk && !isAbs) {
                            val mins = parseTriggerMinutes(trig.first)
                            if (mins != null) {
                                if (mins !in alarms && alarms.size < MAX_REMINDERS) alarms.add(mins)
                            } else {
                                stats.ignoredAlarms++
                            }
                        } else {
                            stats.ignoredAlarms++
                        }
                    }
                }
            "BEGIN:VEVENT" -> if (props == null) stats.eventsSkipped++
            "END:VTODO" -> {
                val p = props ?: continue
                props = null
                alarm = false
                val key = p["UID"]?.value?.trim().orEmpty()
                val title = p["SUMMARY"]?.value?.trim().orEmpty()
                val status = p["STATUS"]?.value?.trim()?.uppercase().orEmpty()
                if (status == "CANCELLED") {
                    stats.cancelledSkipped++
                    stats.skipped++
                    continue
                }
                if (key.isEmpty() || title.isEmpty() || title.toByteArray().size > 2000 || !seen.add(key)) {
                    stats.skipped++
                    continue
                }
                val dueProp = p["DUE"]
                val startProp = p["DTSTART"]
                val tzConvBefore = stats.tzConverted
                val dueParsed =
                    dueProp?.let {
                        parseIcalDatetime(it.value, it.valueParam, it.tzidParam, vtz, targetZone, stats)
                    }
                val startParsed =
                    startProp?.let {
                        parseIcalDatetime(it.value, it.valueParam, it.tzidParam, vtz, targetZone, stats)
                    }
                if ((dueProp != null && dueParsed == null) || (startProp != null && startParsed == null)) {
                    stats.skipped++
                    continue
                }
                if (dueParsed != null && startParsed != null && dueParsed.first != startParsed.first) {
                    stats.dtstartCollapsed++
                }
                val chosen = dueParsed ?: startParsed
                val repeatRaw = p["RRULE"]?.value.orEmpty()
                val recPair =
                    if (repeatRaw.isEmpty()) null
                    else {
                        val parsed = parseRrule(repeatRaw, vtz, targetZone)
                        if (parsed == null) {
                            stats.unsupportedRrule++
                            stats.skipped++
                            continue
                        }
                        if (chosen == null) {
                            stats.recurringNoDate++
                            stats.skipped++
                            continue
                        }
                        parsed
                    }
                val prio =
                    when (p["PRIORITY"]?.value?.toIntOrNull() ?: 0) {
                        in 1..3 -> 1
                        in 4..5 -> 2
                        in 6..8 -> 3
                        else -> 4
                    }
                val sortedAlarms = alarms.sorted()
                val rawZone = (dueProp ?: startProp)?.tzidParam?.trim().orEmpty()
                val validZone =
                    if (
                        stats.tzConverted == tzConvBefore &&
                            rawZone.isNotEmpty() &&
                            rawZone.length <= 64 &&
                            rawZone.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in charArrayOf('/', '_', '+', '-') }
                    ) rawZone else ""
                val completedAtStr =
                    if (status == "COMPLETED") {
                        val compRaw = p["COMPLETED"]?.value?.trim().orEmpty()
                        if (compRaw.length >= 8) {
                            runCatching {
                                val cd = LocalDate.parse(compRaw.take(8), DateTimeFormatter.BASIC_ISO_DATE)
                                val td = if ('T' in compRaw) compRaw.substringAfter('T').trimEnd('Z', 'z') else ""
                                val h = if (td.length >= 2) td.substring(0, 2).toInt() else 0
                                val m = if (td.length >= 4) td.substring(2, 4).toInt() else 0
                                val sec = if (td.length >= 6) td.substring(4, 6).toInt() else 0
                                LocalDateTime.of(cd, LocalTime.of(h, m, sec)).toInstant(ZoneOffset.UTC).toString()
                            }.getOrDefault("")
                        } else ""
                    } else ""
                rawItems.add(
                    Candidate(
                        uid = key,
                        title = title,
                        day = chosen?.first?.toString().orEmpty(),
                        time = chosen?.second.orEmpty(),
                        description = p["DESCRIPTION"]?.value.orEmpty(),
                        done = status == "COMPLETED",
                        daily = recPair != null,
                        url = p["URL"]?.value.orEmpty(),
                        tags = p["CATEGORIES"]?.value.orEmpty(),
                        priority = prio,
                        offset = sortedAlarms.firstOrNull()?.toString().orEmpty(),
                        reminders = sortedAlarms,
                        anchorDay = if (recPair != null) recPair.second ?: chosen?.first?.dayOfMonth else null,
                        recurrence = recPair?.first,
                        zone = validZone,
                        completedAt = completedAtStr,
                    ) to parentUid
                )
                require(rawItems.size <= MAX_TASKS_PER_LIST)
            }
            else -> {
                val p = props ?: continue
                val colon = trimmed.indexOf(':')
                if (colon <= 0) continue
                val keyRaw = trimmed.substring(0, colon)
                val valueRaw = trimmed.substring(colon + 1)
                val key = keyRaw.substringBefore(';').uppercase()
                if (alarm) {
                    if (key == "ACTION") alarmAction = valueRaw.trim()
                    else if (key == "TRIGGER") alarmTrigger = valueRaw to parseParam(keyRaw, "VALUE")
                } else if (key == "RELATED-TO") {
                    val rel = parseParam(keyRaw, "RELTYPE")?.uppercase() ?: "PARENT"
                    if (rel == "PARENT" && parentUid == null) {
                        val pu = unescapeIcal(valueRaw.trim())
                        if (pu.isNotEmpty()) parentUid = pu
                    }
                } else if (key == "CATEGORIES") {
                    val incoming = unescapeIcal(valueRaw)
                    val prev = p["CATEGORIES"]?.value
                    if (prev != null) {
                        val seenCat = mutableSetOf<String>()
                        val merged =
                            (prev.split(',') + incoming.split(','))
                                .map { it.trim() }
                                .filter { it.isNotEmpty() && seenCat.add(it.lowercase()) }
                                .joinToString(",")
                        p["CATEGORIES"] = PropVal(value = merged)
                    } else {
                        p["CATEGORIES"] = PropVal(value = incoming)
                    }
                } else {
                    p[key] =
                        PropVal(
                            value = unescapeIcal(valueRaw),
                            valueParam = parseParam(keyRaw, "VALUE"),
                            tzidParam = parseParam(keyRaw, "TZID"),
                        )
                }
            }
        }
    }

    return Triple(rawItems, stats.skipped, stats.warnings())
}

fun parseCalendar(source: String, targetZone: ZoneId = ZoneId.systemDefault()): Preview {
    val (rawItems, skipped, warnings) = parseCalendarRaw(source, targetZone)
    return Preview(resolveFullSubtasks(rawItems), skipped, warnings, emptyList(), "ics")
}

fun importedId(profile: String, uid: String) =
    UUID.nameUUIDFromBytes("hina-ics:$profile:$uid".toByteArray()).toString()
