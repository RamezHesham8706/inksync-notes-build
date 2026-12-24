package com.ramez.inksync

/** One place a search term was found: the PDF page it is on, and the words around it. */
data class SearchHit(val page: Int, val snippet: String)

/**
 * Find [query] in the text of each PDF page, in page order, with a little context around each hit.
 * Case is ignored. The search is a plain substring match: PDF text arrives with its own line breaks
 * and spacing, so a word-splitting search would miss hits that a reader can plainly see.
 */
fun searchPages(pages: List<String>, query: String, limit: Int = 40): List<SearchHit> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return emptyList()
    val out = ArrayList<SearchHit>()
    for ((i, text) in pages.withIndex()) {
        val lower = text.lowercase()
        var from = 0
        while (out.size < limit) {
            val at = lower.indexOf(needle, from)
            if (at < 0) break
            val start = (at - 40).coerceAtLeast(0)
            val end = (at + needle.length + 40).coerceAtMost(text.length)
            out.add(SearchHit(i, text.substring(start, end).replace('\n', ' ').replace('\r', ' ').trim()))
            from = at + needle.length
        }
        if (out.size >= limit) break
    }
    return out
}
