package ro.radioiot.control

import org.json.JSONArray

object DiagHistoryV72Test {
    private fun yes(ok: Boolean, what: String) = check(ok) { what }
    private fun near(a: Double?, b: Double) = a != null && kotlin.math.abs(a - b) < 1e-6
    @JvmStatic fun main(args: Array<String>) {
        // Current: documented microamperes, milliamperes on some phones, either sign.
        yes(DiagPower.mw(-500_000, 4000, false) == 2000 && DiagPower.mw(-500, 4000, false) == 2000 && DiagPower.mw(500, 4000, false) == 2000, "units and sign")
        yes(DiagPower.mw(-15_000, 4000, false) == 60, "small current in microamperes is not 60 W")
        for (bad in listOf(null, 0, Int.MIN_VALUE)) yes(DiagPower.mw(bad, 4000, false) == null, "no current $bad"); yes(DiagPower.mw(-500, 4000, true) == null && DiagPower.mw(-500, null, false) == null && DiagPower.mw(-500, 4, false) == null, "charging or no voltage")

        // One hour at 40% of a core, 3 W, 100 % to 94 %.
        val hour = (0..360).map { DiagPoint(it * 10_000L, it * 4000L, 3000, 100 - it / 60, false, 300 + it / 10, 1, 100.0, it / 10L, it / 100L) }
        val s = DiagSession.of(5, "RTL-SDR USB", hour)!!
        yes(s.seconds == 3600L && near(s.cpu, 40.0) && s.powerMw == 3000 && near(s.wh, 3.0) && s.batteryUsed == 6 && s.tempMax == 336 && s.lost == 36L && s.underruns == 3L, "session $s")
        yes(DiagSession.decode(DiagSession.encode(listOf(s))) == listOf(s) && "3,0 W" in s.text() && "3,0 Wh" in s.text(), s.text())
        val bare = DiagSession.of(5, "mesh", listOf(DiagPoint(0, 0, charging = true, battery = 50), DiagPoint(70_000, 700, charging = true, battery = 51)))!!
        yes(bare.batteryUsed == null && bare.powerMw == null && bare.flowPct == null && "underrun" !in bare.text() && DiagSession.decode(DiagSession.encode(listOf(bare))) == listOf(bare), "nulls survive")
        yes(DiagSession.of(5, "x", hour.take(6)) == null && DiagSession.of(5, "x", emptyList()) == null, "too short")
        yes(DiagSession.decode("[{\"start\":1}, ${s.json()}]") == listOf(s) && DiagSession.decode("broken").isEmpty() && DiagSession.decode(DiagSession.encode(List(150) { s })).size == 100, "damaged file")

        // A long session keeps its ends, its order and its counters.
        val t = DiagTrack(100); repeat(5000) { t.add(DiagPoint(it * 1000L, it * 100L, lost = it.toLong())) }; val p = t.points
        yes(p.size <= 100 && p.first().at == 0L && p.last().at == 4_999_000L && p.zipWithNext().all { (a, b) -> a.at < b.at } && near(DiagSession.of(1, "x", p)!!.cpu, 10.0) && DiagSession.of(1, "x", p)!!.lost == 4999L, "thinning ${p.size}")
        t.add(p.last()); yes(t.points.size == p.size, "same moment twice"); val c = DiagSeries.cpu(hour); yes(c.size == 360 && c.value.all { near(it, 40.0) }, "cpu series")

        fun titles(l: List<DiagPoint>, x: DiagState = DiagState()) = DiagAdvice.of(l, x).map { it.title }
        yes(titles(hour.map { it.copy(lost = 0, underruns = 0) }, DiagState(sdr = true)) == listOf("Nicio problemă în măsurătorile recente") && DiagAdvice.of(emptyList(), DiagState()).single().level == Level.INFO, "quiet")
        val weak = hour.map { it.copy(flowPct = 95.0) }; yes(titles(weak, DiagState(sdr = true)).any { "95,0%" in it } && titles(weak).none { "flux" in it }, "flow")
        // Losses from long ago are not a present problem.
        yes(titles(hour.map { it.copy(lost = if (it.at < 100_000) 0 else 9, underruns = 0) }, DiagState(sdr = true)).none { "pasul" in it }, "old losses")
        val hot = DiagAdvice.of(hour.map { it.copy(thermal = 4, underruns = it.at / 1000) }, DiagState(sdr = true, cause = "test")); yes(hot.first().level == Level.BAD && hot.any { "test" in it.detail }, "hot")
        val all = titles(hour.map { it.copy(battery = 9) }, DiagState(online = false, needsNet = true, signal = -92, radioLost = true, meshSearching = 1, mesh = listOf("A" to MeshHealth(battery = 12), "B" to MeshHealth(battery = 80)), haFaults = listOf("x")))
        for (w in listOf("Baterie 9%", "internet", "-92 dBm", "Trackerul", "Nod mesh", "≈12%", "Home Assistant")) yes(all.any { w in it }, "$w in $all")

        val e = JSONArray("""[{"entity_id":"sensor.a","state":"unavailable"},{"entity_id":"sensor.b","state":"unavailable"},{"entity_id":"light.c","state":"unavailable"},{"entity_id":"light.d","state":"on"},{"entity_id":"sensor.e","state":"unknown"}]""")
        val r = HaReport.of(e); yes(r.total == 5 && r.unavailable == 3 && r.unknown == 1 && r.worst == listOf("sensor" to 2, "light" to 1), r.text()); yes(titles(hour, DiagState(ha = listOf("HA 1" to r))).any { "3 din 5" in it }, "unavailable entities")
        yes("401" in HaReport.fault(IllegalStateException("HTTP 401")) && "403" in HaReport.fault(IllegalStateException("HTTP 403")) && "Certificatul" in HaReport.fault(java.io.IOException(javax.net.ssl.SSLHandshakeException("x"))) && "DNS" in HaReport.fault(java.net.UnknownHostException("secret.example")) && "secret" !in HaReport.fault(java.net.UnknownHostException("secret.example")) && "la timp" in HaReport.fault(java.net.SocketTimeoutException()), "faults")
        println("PASS: diagnostic points, sessions, advice and Home Assistant report")
    }
}
