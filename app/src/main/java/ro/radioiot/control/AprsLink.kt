package ro.radioiot.control

import java.net.URLDecoder

/** What an aprs.fi address points to: callsigns, and how much of the track it shows ([hours] as in [AprsTrack.windows], null when not written). */
data class AprsLink(val calls: List<String>, val hours: Int?) {
    companion object {
        private val address = Regex("(?:https?://)?(?:[a-z]{2,3}\\.)?aprs\\.fi(?:[/?#]\\S*)?", RegexOption.IGNORE_CASE)
        /** Null when the text holds no aprs.fi address; an address without an APRS station gives an empty list. */
        fun parse(text: String): AprsLink? {
            val m = address.find(text) ?: return null; if (m.range.first > 0 && text[m.range.first - 1].let { it.isLetterOrDigit() || it == '.' || it == '-' || it == '@' || it == '/' }) return null
            val s = m.value.replace("&amp;", "&"); val path = s.substringAfter("aprs.fi", "").ifEmpty { s.substring(s.indexOf("aprs.fi", ignoreCase = true) + 7) }
            val query = path.substringAfter('?', "").ifEmpty { path.substringAfter('#', "") }.replace("#!", "&").removePrefix("!").split('&').mapNotNull { x -> x.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].lowercase() to plain(it[1]) } }
            val named = query.lastOrNull { it.first == "call" }?.second
                ?: path.substringBefore('?').substringBefore('#').trim('/').split('/').map(::plain).let { l -> when { l.size == 1 -> l[0]; l[0].equals("info", true) && l.size == 2 -> l[1]; l[0].equals("info", true) && l.size == 3 -> l[1] + "/" + l[2]; else -> "" } }
            // "a/" marks an APRS station; ships, objects and other kinds have their own letters.
            val calls = named.split(',').map { it.trim() }.mapNotNull { x -> if ('/' !in x) x else x.takeIf { it.startsWith("a/", true) }?.drop(2) }.map(AprsProtocol::normalize).filter { AprsProtocol.validCall(it) && CallLookup.looksLike(it) }.distinct().take(20)
            val seconds = (query.lastOrNull { it.first == "tail" } ?: query.lastOrNull { it.first == "timerange" })?.second?.toLongOrNull()
            return AprsLink(calls, seconds?.takeIf { it > 0 }?.let { n -> AprsTrack.windows.firstOrNull { it > 0 && n <= it * 3600L } ?: 0 })
        }
        private fun plain(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault("")
    }
}
