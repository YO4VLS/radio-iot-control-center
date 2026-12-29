package ro.radioiot.control

object MetTimingTest {
    @JvmStatic fun main(args: Array<String>) {
        val t = java.time.Instant.parse("2026-03-01T10:00:00Z").toEpochMilli()
        val hour = 3600000L
        check(MetTiming.expires(t, t + hour, "max-age=300") == t + hour)
        check(MetTiming.expires(t, t - 1, "public, MAX-AGE = \"7200\", must-revalidate") == t + 2 * hour)
        check(MetTiming.expires(t, -1, "s-max-age=3600") == t + 900000)
        check(MetTiming.expires(t, -1, "") == t + 900000)
        check(MetTiming.retry(t, "Sun, 1 Mar 2026 12:00:00 GMT") == t + 2 * hour)
        check(MetTiming.retry(t, " 90000 ") == t + 25 * hour)
        check(MetTiming.retry(t, "1") == t + 600000)
        check(MetTiming.retry(t, null) == t + 900000)
        check(MetTiming.retry(t, "invalid") == t + 900000)
    }
}
