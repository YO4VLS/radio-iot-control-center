package ro.radioiot.control

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** MET requests must respect Expires as well as local request spacing. All times in epoch ms. */
internal object MetTiming {
    private val age = Regex("""(?:^|,)\s*max-age\s*=\s*"?([0-9]+)"?\s*(?:,|$)""", RegexOption.IGNORE_CASE)

    private fun after(now: Long, seconds: Long): Long {
        if (seconds > (Long.MAX_VALUE - now) / 1000) return Long.MAX_VALUE
        return now + seconds * 1000
    }

    fun expires(now: Long, serverExpires: Long, cacheControl: String): Long {
        val seconds = age.find(cacheControl)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return maxOf(after(now, 900), serverExpires, after(now, seconds))
    }

    fun retry(now: Long, header: String?): Long {
        val value = header?.trim().orEmpty()
        val seconds = value.toLongOrNull()?.takeIf { it >= 0 }
        val date = if (seconds != null) after(now, seconds) else runCatching {
            ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() ?: after(now, 900)
        return maxOf(after(now, 600), date)
    }
}
