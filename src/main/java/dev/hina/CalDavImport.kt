package dev.hina

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

private const val MAX_DAV_BYTES = 32_000_000
private const val MAX_DAV_REDIRECTS = 3

internal data class DavCollection(
    val href: String,
    val name: String = "",
    val color: String = "",
    val isCalendar: Boolean = false,
    val supportsVtodo: Boolean = false,
    val hasComponentSet: Boolean = false,
    val isScheduling: Boolean = false,
)

internal fun normalizeDavColor(raw: String): String {
    val s = raw.trim()
    if (!s.startsWith('#')) return ""
    val hex = s.drop(1)
    val ok = hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    if (!ok) return ""
    return when (hex.length) {
        6 -> "#" + hex.uppercase()
        8 -> "#" + hex.take(6).uppercase()
        else -> ""
    }
}

internal fun rejectUnsafeXml(xml: String) {
    val up = xml.uppercase()
    if ("<!DOCTYPE" in up || "<!ENTITY" in up) {
        throw IllegalStateException("HINA-MOB08 Unsafe XML response rejected")
    }
}

private fun xmlUnescape(raw: String): String {
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
        if (raw[i] == '&') {
            val semi = raw.indexOf(';', i + 1)
            if (semi > i) {
                val ent = raw.substring(i + 1, semi)
                val repl =
                    when {
                        ent == "amp" -> "&"
                        ent == "lt" -> "<"
                        ent == "gt" -> ">"
                        ent == "quot" -> "\""
                        ent == "apos" -> "'"
                        ent.startsWith("#x", ignoreCase = true) ->
                            ent.drop(2).toIntOrNull(16)?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
                        ent.startsWith('#') ->
                            ent.drop(1).toIntOrNull()?.takeIf { Character.isValidCodePoint(it) }?.let { String(Character.toChars(it)) }
                        else -> null
                    }
                if (repl != null) {
                    sb.append(repl)
                    i = semi + 1
                    continue
                }
            }
        }
        sb.append(raw[i])
        i++
    }
    return sb.toString()
}

private fun localTag(raw: String): String = raw.substringAfterLast(':')

internal fun xmlExtractTexts(xml: String, targetLocal: String): List<String> {
    val out = mutableListOf<String>()
    val stack = ArrayDeque<String>()
    var captureDepth = -1
    val buf = StringBuilder()
    var i = 0
    while (i < xml.length) {
        if (xml[i] == '<') {
            if (xml.startsWith("<!--", i)) {
                val end = xml.indexOf("-->", i + 4)
                if (end < 0) break
                i = end + 3
                continue
            }
            if (xml.startsWith("<![CDATA[", i)) {
                val end = xml.indexOf("]]>", i + 9)
                if (end < 0) break
                if (captureDepth >= 0) buf.append(xml, i + 9, end)
                i = end + 3
                continue
            }
            if (xml.startsWith("<?", i)) {
                val end = xml.indexOf("?>", i + 2)
                if (end < 0) break
                i = end + 2
                continue
            }
            val close = xml.indexOf('>', i + 1)
            if (close < 0) break
            val body = xml.substring(i + 1, close).trim()
            i = close + 1
            if (body.startsWith('/')) {
                val lname = localTag(body.drop(1).trim())
                while (stack.isNotEmpty()) {
                    val top = stack.removeLast()
                    if (captureDepth == stack.size + 1) {
                        out.add(xmlUnescape(buf.toString()))
                        buf.setLength(0)
                        captureDepth = -1
                    }
                    if (top.equals(lname, ignoreCase = true)) break
                }
            } else {
                val selfClosing = body.endsWith('/')
                val inner = body.trimEnd('/').trim()
                val ws = inner.indexOfFirst { it.isWhitespace() }
                val lname = localTag(if (ws >= 0) inner.substring(0, ws) else inner)
                if (!selfClosing) {
                    stack.addLast(lname)
                    if (captureDepth < 0 && lname.equals(targetLocal, ignoreCase = true)) {
                        captureDepth = stack.size
                        buf.setLength(0)
                    }
                }
            }
        } else {
            val next = xml.indexOf('<', i).let { if (it < 0) xml.length else it }
            if (captureDepth >= 0) buf.append(xml, i, next)
            i = next
        }
    }
    return out
}

internal fun xmlSplitBlocks(xml: String, blockLocal: String): List<String> {
    val blocks = mutableListOf<String>()
    var i = 0
    var start = -1
    var depth = 0
    while (i < xml.length) {
        if (xml[i] == '<') {
            if (xml.startsWith("<!--", i)) {
                val end = xml.indexOf("-->", i + 4)
                if (end < 0) break
                i = end + 3
                continue
            }
            if (xml.startsWith("<![CDATA[", i)) {
                val end = xml.indexOf("]]>", i + 9)
                if (end < 0) break
                i = end + 3
                continue
            }
            val close = xml.indexOf('>', i + 1)
            if (close < 0) break
            val body = xml.substring(i + 1, close).trim()
            val nextI = close + 1
            if (body.startsWith('/')) {
                if (localTag(body.drop(1).trim()).equals(blockLocal, ignoreCase = true) && depth > 0) {
                    depth--
                    if (depth == 0 && start >= 0) {
                        blocks.add(xml.substring(start, i))
                        start = -1
                    }
                }
            } else if (!body.endsWith('/')) {
                val ws = body.indexOfFirst { it.isWhitespace() }
                val lname = localTag(if (ws >= 0) body.substring(0, ws) else body)
                if (lname.equals(blockLocal, ignoreCase = true)) {
                    if (depth == 0) start = nextI
                    depth++
                }
            }
            i = nextI
        } else {
            i = xml.indexOf('<', i).let { if (it < 0) xml.length else it }
        }
    }
    return blocks
}

private fun xmlHasTag(xml: String, targetLocal: String): Boolean {
    var i = 0
    while (i < xml.length) {
        if (xml[i] == '<') {
            val close = xml.indexOf('>', i + 1)
            if (close < 0) break
            val body = xml.substring(i + 1, close).trim()
            i = close + 1
            if (body.startsWith('/') || body.startsWith('!') || body.startsWith('?')) continue
            val inner = body.trimEnd('/').trim()
            val ws = inner.indexOfFirst { it.isWhitespace() }
            val lname = localTag(if (ws >= 0) inner.substring(0, ws) else inner)
            if (lname.equals(targetLocal, ignoreCase = true)) return true
        } else {
            i = xml.indexOf('<', i).let { if (it < 0) xml.length else it }
        }
    }
    return false
}

private fun xmlHasVtodoComp(xml: String): Boolean {
    var i = 0
    while (i < xml.length) {
        if (xml[i] == '<') {
            val close = xml.indexOf('>', i + 1)
            if (close < 0) break
            val body = xml.substring(i + 1, close).trim()
            i = close + 1
            if (body.startsWith('/') || body.startsWith('!') || body.startsWith('?')) continue
            val inner = body.trimEnd('/').trim()
            val ws = inner.indexOfFirst { it.isWhitespace() }
            val lname = localTag(if (ws >= 0) inner.substring(0, ws) else inner)
            if (lname.equals("comp", ignoreCase = true) && ws >= 0) {
                val attrs = inner.substring(ws).uppercase()
                if ("NAME=\"VTODO\"" in attrs || "NAME='VTODO'" in attrs) return true
            }
        } else {
            i = xml.indexOf('<', i).let { if (it < 0) xml.length else it }
        }
    }
    return false
}

private fun parseFirstHref(xml: String, wrapperLocal: String): String? =
    xmlSplitBlocks(xml, wrapperLocal).firstNotNullOfOrNull { block ->
        xmlExtractTexts(block, "href").map { it.trim() }.firstOrNull { it.isNotEmpty() }
    }

internal fun parseDavCollections(xml: String): List<DavCollection> =
    xmlSplitBlocks(xml, "response").mapNotNull { resp ->
        val href =
            xmlExtractTexts(resp, "href").map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?: return@mapNotNull null
        val propstats = xmlSplitBlocks(resp, "propstat")
        val okXml =
            if (propstats.isNotEmpty()) {
                val ok =
                    propstats.filter { ps ->
                        val st = xmlExtractTexts(ps, "status")
                        st.any { " 200 " in it || it.endsWith(" 200") }
                    }
                if (ok.isEmpty()) return@mapNotNull null
                ok.joinToString("\n")
            } else {
                val statuses = xmlExtractTexts(resp, "status")
                if (statuses.isNotEmpty() && statuses.none { " 200 " in it || it.endsWith(" 200") }) {
                    return@mapNotNull null
                }
                resp
            }
        val rt = xmlSplitBlocks(okXml, "resourcetype").firstOrNull().orEmpty()
        val isCal = xmlHasTag(rt, "calendar")
        val isSched = xmlHasTag(rt, "schedule-inbox") || xmlHasTag(rt, "schedule-outbox")
        val name = xmlExtractTexts(okXml, "displayname").map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val color =
            xmlExtractTexts(okXml, "calendar-color")
                .map { normalizeDavColor(it) }
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()
        val ccs = xmlSplitBlocks(okXml, "supported-calendar-component-set").firstOrNull()
        val hasCcs = ccs != null
        val vtodo = ccs != null && xmlHasVtodoComp(ccs)
        if (isCal && !isSched && (!hasCcs || vtodo)) {
            DavCollection(href, name, color, isCal, vtodo, hasCcs, isSched)
        } else null
    }

internal fun validateDavUrl(raw: String): URI {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) throw IllegalStateException("HINA-MOB08 Enter a CalDAV server URL")
    val uri = runCatching { URI(trimmed) }.getOrNull()
        ?: throw IllegalStateException("HINA-MOB08 Invalid CalDAV URL")
    val scheme = uri.scheme?.lowercase()
    if (scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) {
        throw IllegalStateException("HINA-MOB08 URL must start with https:// or http://")
    }
    if (!uri.userInfo.isNullOrEmpty()) {
        throw IllegalStateException("HINA-MOB08 Do not embed credentials in URL")
    }
    if (!uri.rawQuery.isNullOrEmpty() || !uri.rawFragment.isNullOrEmpty()) {
        throw IllegalStateException("HINA-MOB08 Remove query parameters from CalDAV URL")
    }
    return uri
}

private fun sameOrigin(a: URI, b: URI): Boolean {
    fun portOf(u: URI) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
    return a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && portOf(a) == portOf(b)
}

private fun readLineAscii(inp: InputStream): String? {
    val buf = ByteArrayOutputStream()
    while (true) {
        val b = inp.read()
        if (b < 0) return if (buf.size() == 0) null else buf.toString(Charsets.ISO_8859_1.name())
        if (b == '\n'.code) break
        if (b != '\r'.code) buf.write(b)
        if (buf.size() > 32_768) throw IllegalStateException("HINA-MOB08 HTTP header line too long")
    }
    return buf.toString(Charsets.ISO_8859_1.name())
}

private fun readChunkedBody(inp: InputStream): ByteArray {
    val out = ByteArrayOutputStream()
    val tmp = ByteArray(8192)
    while (true) {
        val sizeLine = readLineAscii(inp) ?: break
        val size = sizeLine.substringBefore(';').trim().toIntOrNull(16)
            ?: throw IllegalStateException("HINA-MOB08 Malformed chunked response")
        if (size < 0) throw IllegalStateException("HINA-MOB08 Malformed chunked response")
        if (size == 0) break
        var rem = size
        while (rem > 0) {
            val n = inp.read(tmp, 0, minOf(tmp.size, rem))
            if (n < 0) throw IllegalStateException("HINA-MOB08 Truncated chunked response")
            if (out.size() + n > MAX_DAV_BYTES) {
                throw IllegalStateException("HINA-MOB08 CalDAV response exceeds 32 MB limit")
            }
            out.write(tmp, 0, n)
            rem -= n
        }
        readLineAscii(inp)
    }
    return out.toByteArray()
}

private fun davRequest(
    method: String,
    target: URI,
    auth: String,
    depth: String? = null,
    body: String? = null,
): Triple<Int, String, URI> {
    var current = target
    for (hop in 0..MAX_DAV_REDIRECTS) {
        val isHttps = current.scheme.equals("https", true)
        val port = if (current.port != -1) current.port else if (isHttps) 443 else 80
        val host = current.host ?: throw IllegalStateException("HINA-MOB08 Invalid CalDAV host")
        val pathPart = current.rawPath.orEmpty().ifEmpty { "/" } +
            (current.rawQuery?.let { "?$it" }.orEmpty())
        val hostHeader = if ((isHttps && port == 443) || (!isHttps && port == 80)) host else "$host:$port"
        val bodyBytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)

        val rawSocket = Socket()
        val socket: Socket =
            try {
                rawSocket.connect(InetSocketAddress(host, port), 20_000)
                rawSocket.soTimeout = 25_000
                if (isHttps) {
                    val ssl =
                        (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(
                            rawSocket,
                            host,
                            port,
                            true,
                        ) as SSLSocket
                    ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                    ssl.startHandshake()
                    ssl
                } else {
                    rawSocket
                }
            } catch (e: Throwable) {
                runCatching { rawSocket.close() }
                throw e
            }

        socket.use { sock ->
            val req = buildString {
                append("$method $pathPart HTTP/1.1\r\n")
                append("Host: $hostHeader\r\n")
                append("Authorization: $auth\r\n")
                append("Accept: application/xml, text/xml, text/calendar, */*\r\n")
                append("Accept-Encoding: identity\r\n")
                append("Connection: close\r\n")
                if (depth != null) append("Depth: $depth\r\n")
                if (bodyBytes.isNotEmpty()) {
                    append("Content-Type: application/xml; charset=utf-8\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                }
                append("\r\n")
            }
            val outStream = sock.getOutputStream()
            outStream.write(req.toByteArray(Charsets.ISO_8859_1))
            if (bodyBytes.isNotEmpty()) outStream.write(bodyBytes)
            outStream.flush()

            val inp = BufferedInputStream(sock.getInputStream())
            val statusLine =
                readLineAscii(inp) ?: throw IllegalStateException("HINA-MOB08 Empty CalDAV response")
            val code =
                statusLine.split(' ').getOrNull(1)?.toIntOrNull()
                    ?: throw IllegalStateException("HINA-MOB08 Malformed HTTP status")
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLineAscii(inp) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }
            if (code in setOf(301, 302, 303, 307, 308)) {
                val loc =
                    headers["location"]
                        ?: throw IllegalStateException("HINA-MOB08 Redirect without Location ($code)")
                val next = current.resolve(loc)
                if (!sameOrigin(current, next)) {
                    throw IllegalStateException("HINA-MOB08 Cross-origin redirect blocked")
                }
                current = next
                continue
            }
            val payload =
                when {
                    headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true ->
                        readChunkedBody(inp)
                    headers["content-length"] != null -> {
                        val cl = headers["content-length"]!!.toIntOrNull()
                            ?: throw IllegalStateException("HINA-MOB08 Invalid Content-Length")
                        if (cl < 0 || cl > MAX_DAV_BYTES) {
                            throw IllegalStateException("HINA-MOB08 CalDAV response exceeds 32 MB limit")
                        }
                        val buf = ByteArray(cl)
                        var off = 0
                        while (off < cl) {
                            val n = inp.read(buf, off, cl - off)
                            if (n < 0) break
                            off += n
                        }
                        if (off == cl) buf else buf.copyOf(off)
                    }
                    else -> {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            if (out.size() + n > MAX_DAV_BYTES) {
                                throw IllegalStateException("HINA-MOB08 CalDAV response exceeds 32 MB limit")
                            }
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                }
            return Triple(code, payload.toString(Charsets.UTF_8), current)
        }
    }
    throw IllegalStateException("HINA-MOB08 Too many redirects")
}

private fun entryCandidates(base: URI): List<URI> {
    val out = linkedMapOf<String, URI>()
    out[base.toString()] = base
    val path = (base.path ?: "").trimEnd('/')
    if (!path.endsWith(".php")) {
        runCatching { base.resolve("$path/dav.php/") }.getOrNull()?.let { out[it.toString()] = it }
        runCatching { base.resolve("$path/cal.php/") }.getOrNull()?.let { out[it.toString()] = it }
    }
    runCatching { base.resolve("/.well-known/caldav") }.getOrNull()?.let { out[it.toString()] = it }
    return out.values.toList()
}

internal sealed class DavProgress {
    data class Connecting(val endpoint: String) : DavProgress()
    object FindingHome : DavProgress()
    object ListingCollections : DavProgress()
    data class FetchingList(val index: Int, val total: Int, val name: String) : DavProgress()
    data class ParsingList(val index: Int, val total: Int, val name: String) : DavProgress()
    data class LinkingSubtasks(val totalLists: Int) : DavProgress()
}

private fun fallbackListName(href: String): String =
    href.trimEnd('/').substringAfterLast('/').replace("%20", " ").trim().ifEmpty { "Imported" }

internal fun fetchCalDavPreview(
    rawUrl: String,
    username: String,
    password: String,
    isCancelled: () -> Boolean = { false },
    onProgress: (DavProgress) -> Unit = {},
): Preview {
    val base = validateDavUrl(rawUrl)
    val user = username.trim()
    if (user.isEmpty() || password.isEmpty()) {
        throw IllegalStateException("HINA-MOB08 Username and password are required")
    }
    val auth =
        "Basic " + Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8))

    val discoverXml =
        """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
  <d:prop><d:current-user-principal/><c:calendar-home-set/></d:prop>
</d:propfind>"""

    val listXml =
        """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:x="http://apple.com/ns/ical/">
  <d:prop><d:resourcetype/><d:displayname/><x:calendar-color/><c:supported-calendar-component-set/></d:prop>
</d:propfind>"""

    val reportXml =
        """<?xml version="1.0" encoding="utf-8"?>
<c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
  <d:prop><d:getetag/><c:calendar-data/></d:prop>
  <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VTODO"/></c:comp-filter></c:filter>
</c:calendar-query>"""

    var homeUrl: URI? = null
    val collections = mutableListOf<Pair<URI, DavCollection>>()
    var sawAuthErr = false

    for (cand in entryCandidates(base)) {
        if (isCancelled()) throw java.util.concurrent.CancellationException("cancelled")
        onProgress(DavProgress.Connecting(cand.rawPath.orEmpty().ifEmpty { "/" }))
        val resp = runCatching { davRequest("PROPFIND", cand, auth, "0", discoverXml) }.getOrNull() ?: continue
        val (st, xml, finalUrl) = resp
        if (st == 401 || st == 403) {
            sawAuthErr = true
            continue
        }
        if (st !in 200..299 || runCatching { rejectUnsafeXml(xml) }.isFailure) continue
        parseFirstHref(xml, "calendar-home-set")?.let { h ->
            val resolved = runCatching { finalUrl.resolve(h) }.getOrNull()
            if (resolved != null && sameOrigin(base, resolved)) {
                homeUrl = resolved
            }
        }
        if (homeUrl != null) break
        parseFirstHref(xml, "current-user-principal")?.let { p ->
            val purl = runCatching { finalUrl.resolve(p) }.getOrNull()
            if (purl != null && sameOrigin(base, purl)) {
                if (isCancelled()) throw java.util.concurrent.CancellationException("cancelled")
                onProgress(DavProgress.FindingHome)
                val r2 = runCatching { davRequest("PROPFIND", purl, auth, "0", discoverXml) }.getOrNull()
                if (r2 != null) {
                    if (r2.first == 401 || r2.first == 403) sawAuthErr = true
                    else if (r2.first in 200..299 && runCatching { rejectUnsafeXml(r2.second) }.isSuccess) {
                        parseFirstHref(r2.second, "calendar-home-set")?.let { h ->
                            val resolved = runCatching { r2.third.resolve(h) }.getOrNull()
                            if (resolved != null && sameOrigin(base, resolved)) {
                                homeUrl = resolved
                            }
                        }
                    }
                }
            }
        }
        if (homeUrl != null) break
        if (isCancelled()) throw java.util.concurrent.CancellationException("cancelled")
        onProgress(DavProgress.ListingCollections)
        val r3 = runCatching { davRequest("PROPFIND", finalUrl, auth, "1", listXml) }.getOrNull()
        if (r3 != null && r3.first in 200..299 && runCatching { rejectUnsafeXml(r3.second) }.isSuccess) {
            val cols = parseDavCollections(r3.second)
            if (cols.isNotEmpty()) {
                cols.forEach { c ->
                    val cu = runCatching { r3.third.resolve(c.href) }.getOrNull()
                    if (cu != null && sameOrigin(base, cu)) collections.add(cu to c)
                }
                break
            }
        }
    }

    if (homeUrl != null) {
        if (isCancelled()) throw java.util.concurrent.CancellationException("cancelled")
        onProgress(DavProgress.ListingCollections)
        val (st, xml, hurl) = davRequest("PROPFIND", homeUrl!!, auth, "1", listXml)
        if (st == 401 || st == 403) throw IllegalStateException("HINA-MOB08 Invalid username or password")
        if (st !in 200..299) throw IllegalStateException("HINA-MOB08 Failed listing task collections (HTTP $st)")
        rejectUnsafeXml(xml)
        parseDavCollections(xml).forEach { c ->
            val cu = runCatching { hurl.resolve(c.href) }.getOrNull()
            if (cu != null && sameOrigin(base, cu)) collections.add(cu to c)
        }
    } else if (collections.isEmpty()) {
        if (sawAuthErr) throw IllegalStateException("HINA-MOB08 Invalid username or password")
        throw IllegalStateException("HINA-MOB08 Could not discover CalDAV calendar home at that URL")
    }

    val deduped = collections.distinctBy { it.first.toString().trimEnd('/') }
    val rawGroups =
        mutableListOf<Triple<String, String, Triple<List<Pair<Candidate, String?>>, Int, List<String>>>>()
    val warnings = mutableListOf<String>()

    val totalLists = deduped.size
    for ((idx, pair) in deduped.withIndex()) {
        if (isCancelled()) throw java.util.concurrent.CancellationException("cancelled")
        val (colUrl, col) = pair
        val listName = col.name.ifBlank { fallbackListName(col.href) }.take(200)
        onProgress(DavProgress.FetchingList(idx + 1, totalLists, listName))
        val combined = StringBuilder()
        var fetched = false
        val rep = runCatching { davRequest("REPORT", colUrl, auth, "1", reportXml) }.getOrNull()
        if (rep != null) {
            if (rep.first == 401 || rep.first == 403) {
                throw IllegalStateException("HINA-MOB08 Invalid username or password")
            }
            if (rep.first in 200..299 && runCatching { rejectUnsafeXml(rep.second) }.isSuccess) {
                xmlExtractTexts(rep.second, "calendar-data").forEach { blob ->
                    if (blob.isNotBlank()) {
                        combined.append(blob)
                        if (!blob.endsWith('\n')) combined.append('\n')
                    }
                }
                fetched = true
            }
        }
        if (!fetched) {
            if (isCancelled()) throw java.util.concurrent.CancellationException("cancelled")
            val exportUri = URI(colUrl.toString().substringBefore('?') + "?export")
            val (st, ical, _) = davRequest("GET", exportUri, auth)
            if (st in 200..299 && "BEGIN:VCALENDAR" in ical) {
                combined.append(ical)
            } else {
                warnings.add("Could not fetch list '$listName' (HTTP $st)")
                continue
            }
        }
        val text = combined.toString()
        if ("BEGIN:VTODO" !in text) continue
        onProgress(DavProgress.ParsingList(idx + 1, totalLists, listName))
        rawGroups.add(Triple(listName, col.color, parseCalendarRaw(text)))
    }

    onProgress(DavProgress.LinkingSubtasks(rawGroups.size))
    val merged = resolveSubtasksAcrossLists(rawGroups)
    return merged.copy(warnings = warnings + merged.warnings)
}
