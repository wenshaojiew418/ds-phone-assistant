package com.deepseek.android.harness.web

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/** Pure HTML extractor for DuckDuckGo's HTML endpoint (result__a / result__snippet / uddg unwrap). */
object DuckDuckGoParser {
    private val anchorRe = Regex(
        "<a\\b[^>]*class=[\"'][^\"']*result__a[^\"']*[\"'][^>]*>(.*?)</a>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val hrefRe = Regex("href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val snippetRe = Regex(
        "class=[\"'][^\"']*result__snippet[^\"']*[\"'][^>]*>(.*?)</",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun unwrapHref(href: String): String {
        val decoded = WebAccessManager.decodeEntities(href.trim())
        val candidate = when {
            decoded.startsWith("//") -> "https:$decoded"
            else -> decoded
        }
        return runCatching {
            val uri = URI(candidate)
            val query = uri.rawQuery.orEmpty()
            query.split('&').firstNotNullOfOrNull { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) null else {
                    val key = URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8.name())
                    if (key == "uddg") {
                        val rawVal = part.substring(eq + 1)
                        URLDecoder.decode(rawVal, StandardCharsets.UTF_8.name())
                    } else null
                }
            } ?: candidate
        }.getOrDefault(candidate)
    }

    fun parse(html: String, maxResults: Int = 8): List<Triple<String, String, String>> {
        val out = mutableListOf<Triple<String, String, String>>()
        val matches = anchorRe.findAll(html).toList()
        for ((idx, m) in matches.withIndex()) {
            if (out.size >= maxResults) break
            val tag = m.value.substringBefore('>')
            val href = hrefRe.find(tag)?.groupValues?.getOrNull(1).orEmpty()
            val url = unwrapHref(href)
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            val title = WebAccessManager.htmlToText(m.groupValues.getOrNull(1).orEmpty()).trim()
            // Search for snippet only in the segment following this result link, up to the next result link.
            val start = m.range.last + 1
            val end = matches.getOrNull(idx + 1)?.range?.first ?: minOf(html.length, start + 4000)
            val segment = html.substring(start, minOf(end, html.length))
            val snippet = snippetRe.find(segment)?.groupValues?.getOrNull(1)
                ?.let { WebAccessManager.htmlToText(it).trim() }.orEmpty()
            out += Triple(title.ifBlank { url }, url, snippet.take(400))
        }
        return out
    }
}
