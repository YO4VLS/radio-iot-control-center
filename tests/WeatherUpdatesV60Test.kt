package ro.radioiot.control

/** Texts of the background forecast update and the causes written in the log. */
object WeatherUpdatesV60Test {
    private fun check(name: String, ok: Boolean) { if (!ok) throw AssertionError(name); println("PASS: $name") }
    @JvmStatic fun main(args: Array<String>) {
        val old = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/New_York"))
            val now = java.time.Instant.parse("2026-12-27T18:37:00Z").toEpochMilli(); val u = WeatherUpdates; val min = 60_000L
            check("hour of the phone's own zone", u.time(now, now) == "13:37"); check("older times carry the date", u.time(now - 13 * 60 * min, now) == "27.12 00:37")
            check("period is thirty minutes", u.PERIOD == 30 * min)
            check("switched off is said", "oprit" in u.state(false, now, "date noi", now)); check("nothing ran yet", u.state(true, 0, "", now).endsWith("aștept prima verificare"))
            check("last run is shown", u.state(true, now - 10 * min, "date noi", now).endsWith("13:27: date noi") && "30 de minute" in u.state(true, 0, "", now))
            fun cache(got: Long, until: Long) = MetClient.Cache(MetData(got, emptyList()), got, until, "", false)
            check("new data", u.result(cache(now + 5, now + 40 * min), now) == "date noi"); check("server time respected", u.result(cache(now - 20 * min, now + 15 * min), now) == "datele sunt încă valabile până la 13:52")
            check("old data is not called new", "13:07" in u.result(cache(now - 30 * min, now - min), now) && "nu am putut" in u.result(cache(now - 30 * min, now - min), now))
            check("no internet", "internet" in u.reason(java.net.UnknownHostException("api.met.no"))); check("slow server", "la timp" in u.reason(java.net.SocketTimeoutException()))
            check("server answer is kept", u.reason(IllegalArgumentException("MET HTTP 403")) == "MET HTTP 403")
            val hidden = u.reason(java.io.IOException("https://api.met.no/x?lat=40.71&lon=-74.01 failed")) + u.reason(java.io.IOException("bad lat=40.71 lon=-74.01"))
            check("no coordinates in the cause: $hidden", "40.71" !in hidden && "74.01" !in hidden && "met.no" !in hidden)
            check("a failed download counts as a problem", AppLog.soundsLikeFailure("Prognoza nu s-a putut descărca: fără internet"))
        } finally { java.util.TimeZone.setDefault(old) }
        println("WeatherUpdatesV60Test PASS")
    }
}
