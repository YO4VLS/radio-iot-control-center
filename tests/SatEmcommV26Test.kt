package ro.radioiot.control

import java.io.File
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.*

object SatEmcommV26Test {
    private fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; println("PASS: $name") }
    @JvmStatic fun main(args: Array<String>) {
        // Spacetrack Report No. 3 test satellite. The published lines carry no valid checksum, so the elements are given directly.
        val epoch = java.time.LocalDate.of(1980, 1, 1).toEpochDay() * 86400000.0 + (275.98708465 - 1) * 86400000
        val test = Orbit("TEST", 88888, epoch.toLong(), 16.05824518, .0086731, 72.8435, 115.9689, 52.6988, 110.5714, .66816e-4); val sgp = Sgp4(test)
        for ((min, want) in listOf(0 to listOf(2328.97, -5995.22, 1719.97), 360 to listOf(2456.11, -6071.94, 1222.90), 720 to listOf(2567.56, -6112.50, 713.96))) {
            val p = sgp.position(test.epochMs + min * 60000L); val d = sqrt(want.indices.sumOf { (p[it] - want[it]).pow(2) }); check("SGP4 at $min min differs %.3f km from the published vector".format(d), d < .1) }
        val iss = "ISS (ZARYA)\n1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927\n2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537"
        val o = OrbitData.parse(iss).single(); check("TLE with checksum", o.name == "ISS (ZARYA)" && o.id == 25544 && abs(o.bstar + .11606e-4) < 1e-12 && abs(o.motion - 15.72125391) < 1e-8)
        check("Damaged TLE refused", runCatching { OrbitData.parse(iss.replace("51.6416", "51.6417")) }.isFailure)
        val back = OrbitData.parse(OrbitData.format(listOf(o))).single(); check("Elements survive storage", back == o)
        val omm = "OBJECT_NAME,OBJECT_ID,EPOCH,MEAN_MOTION,ECCENTRICITY,INCLINATION,RA_OF_ASC_NODE,ARG_OF_PERICENTER,MEAN_ANOMALY,EPHEMERIS_TYPE,CLASSIFICATION_TYPE,NORAD_CAT_ID,ELEMENT_SET_NO,REV_AT_EPOCH,BSTAR,MEAN_MOTION_DOT,MEAN_MOTION_DDOT\r\nNEW,2026-001A,2026-12-20T10:00:00.123456,15.1,.001,97.5,10,20,30,0,U,270001,999,1,.0001,0,0\r\nbad,line"
        check("GP CSV with six-digit catalog number", OrbitData.parse(omm).single().id == 270001)
        val s = Sgp4(o); val passes = SatMath.passes(s, o.epochMs, 24, 45.0, 25.0); check("ISS passes: ${passes.size} in 24 h", passes.size in 4..8)
        for (p in passes) {
            fun el(t: Long): Double { return SatMath.look(s, t, 45.0, 25.0).elevation }
            require(abs(el(p.start)) < .1 && abs(el(p.end)) < .1 && el(p.top) >= p.maxElevation - .01 && p.end - p.start in 1000..720000) }
        val best = passes.maxBy { it.maxElevation }; val a = SatMath.doppler(s, best.start, 45.0, 25.0, 145_800_000); val b = SatMath.doppler(s, best.end, 45.0, 25.0, 145_800_000); val c = SatMath.doppler(s, best.top, 45.0, 25.0, 145_800_000)
        check("Doppler at 145.8 MHz: %.0f / %.0f / %.0f Hz".format(a, c, b), a in 1500.0..3700.0 && b in -3700.0..-1500.0 && abs(c) < 400)
        check("Deep-space orbit computed", Sgp4(o.copy(motion = 2.0)).position(o.epochMs).all { it.isFinite() })
        val q = SatMath.geo(44.4, 26.1, SatMath.QO100_LON); check("QO-100 from 44.4N 26.1E: az %.1f el %.1f".format(q.azimuth, q.elevation), abs(q.azimuth - 180.3) < .3 && abs(q.elevation - 38.9) < .4)
        check("QO-100 frequencies", SatMath.qo100Down(2_400_250_000) == 10_489_750_000 && SatMath.qo100Up(10_489_860_000) == 2_400_360_000L && SatMath.qo100Refusal(2_400_100_000) == null && SatMath.qo100Refusal(2_400_250_000) != null && SatMath.qo100Refusal(2_400_001_000) != null)
        val equinox = java.time.Instant.parse("2026-03-20T12:07:00Z").toEpochMilli(); val (dec, lon) = SunMath.declinationAndLongitude(equinox); check("Sun at the equinox: %.2f, %.2f".format(dec, lon), abs(dec) < .1 && abs(lon) < .3)
        val cr = SunMath.crossings(java.time.Instant.parse("2026-12-21T22:00:00Z").toEpochMilli(), 44.43, 26.10); check("Bucharest winter sunrise and sunset", cr.size == 2 && cr[0].second && abs(cr[0].first - java.time.Instant.parse("2026-12-22T05:48:00Z").toEpochMilli()) < 240000 && abs(cr[1].first - java.time.Instant.parse("2026-12-22T14:39:00Z").toEpochMilli()) < 240000)
        check("Beacon schedule", HfBeacons.station(0, 0).first == "4U1UN" && HfBeacons.station(10000, 1).first == "4U1UN" && HfBeacons.station(0, 1).first == "YV5B" && HfBeacons.station(180000, 0).first == "4U1UN")

        check("VARA commands", VaraClient.setup(VaraClient.Kind.HF, "yo4xyz-7", 2300, false) == listOf("MYCALL YO4XYZ-7", "COMPRESSION TEXT", "BW2300", "P2P SESSION", "CHAT OFF", "LISTEN OFF") && VaraClient.connect(VaraClient.Kind.FM, "YO4XYZ", "DL1ABC", listOf("YO4AAA")) == "CONNECT YO4XYZ DL1ABC via YO4AAA")
        check("VARA rejects injected text", runCatching { VaraClient.connect(VaraClient.Kind.HF, "YO4XYZ", "DL1ABC\rABORT") }.isFailure && runCatching { VaraClient.connect(VaraClient.Kind.HF, "YO4XYZ", "DL1ABC", listOf("YO4AAA")) }.isFailure)
        var server: ServerSocket; var stream: ServerSocket
        while (true) { server = ServerSocket(0); val second = if (server.localPort < 65535) runCatching { ServerSocket(server.localPort + 1) }.getOrNull() else null; if (second != null) { stream = second; break }; server.close() }
        val events = LinkedBlockingQueue<String>(); val received = LinkedBlockingQueue<String>(); val client = VaraClient({ events.add(it) }, { received.add(it) })
        client.open("127.0.0.1", server.localPort, VaraClient.setup(VaraClient.Kind.HF, "YO4XYZ", 500, true)); server.soTimeout = 5000; stream.soTimeout = 5000
        val cmd = server.accept(); val dat = stream.accept(); cmd.soTimeout = 5000; dat.soTimeout = 5000
        fun line(): String { val x = StringBuilder(); while (true) { val v = cmd.getInputStream().read(); if (v == 13 || v < 0) return x.toString(); x.append(v.toChar()) } }
        fun until(t: String): Boolean { val end = System.nanoTime() + 5_000_000_000; while (System.nanoTime() < end) if (events.poll(200, TimeUnit.MILLISECONDS)?.contains(t) == true) return true; return false }
        check("VARA session setup over TCP", (1..6).map { line() }.last() == "LISTEN ON")
        client.text("too early"); check("No data before the radio link", until("Nu există legătură"))
        cmd.getOutputStream().write("OK\rBUFF".toByteArray()); cmd.getOutputStream().write("ER 12\rCONNECTED YO4XYZ DL1ABC 500\r".toByteArray()); check("VARA link event in split packets", until("Legătură stabilită") && client.linked && client.buffer == 12)
        client.text("Salut"); val r = ByteArray(5); java.io.DataInputStream(dat.getInputStream()).readFully(r); dat.getOutputStream().write("Hello".toByteArray()); check("VARA data both ways", String(r) == "Salut" && received.poll(5, TimeUnit.SECONDS) == "Hello")
        cmd.close(); check("VARA close reported", until("închis") || !client.linked); client.close(); server.close(); stream.close(); dat.close()

        val m = EmComm.create(3, 1_800_000_000_000, "URGENT", "YO4XYZ", "YO3AAA", "Test", "Drumul este închis. Trimiteți ajutor", true); check("Message text", m.text().startsWith("EXERCITIU") && "NR 3 URGENT" in m.text() && "CUVINTE: 5" in m.text() && m.text().all { it.code < 128 })
        val parts = EmComm.aprsParts("cuvant ".repeat(40)); check("APRS parts", parts.size > 3 && parts.all { it.length <= 67 } && parts[0].startsWith("1/${parts.size} "))
        val dir = File.createTempFile("emcomm", "").let { it.delete(); it.mkdirs(); it }; val store = EmStore(File(dir, "a/log.json")); val e = NetEntry(1, "YO4XYZ", "OK", "Loc", "=1+1"); store.save(listOf(m), listOf(e)); store.save(listOf(m), listOf(e)); check("Message store", store.load() == listOf(m) to listOf(e)); check("Net CSV neutralises formulas", "\"'=1+1\"" in EmComm.netCsv(listOf(e))); dir.deleteRecursively()

        var tone = ""; val voice = java.util.Random(1); fun nfm(hz: Double?) = ShortArray(48000 * 4) { ((if (hz == null) 0.0 else 900 * sin(2 * PI * hz * it / 48000)) + 3000 * sin(2 * PI * 700 * it / 48000) + voice.nextGaussian() * 500).toInt().toShort() }
        for (hz in listOf(67.0, 88.5, 91.5, 123.0, 250.3)) { tone = ""; CtcssDetector { tone += it }.feed(nfm(hz)); check("CTCSS $hz → $tone", tone == "CTCSS $hz Hz") }
        tone = ""; CtcssDetector { tone += it }.feed(nfm(null)); check("No false CTCSS", tone.isEmpty())

        val prefs = mapOf("radio_iot" to mapOf("sdrFrequency" to "145.5", "sdrVolume" to .5f, "x" to true, "n" to 4, "t" to 5L, "mqttPassword" to "S3CRET", "haToken0" to "S3CRET", "haUrl0" to "http://S3CRET", "note" to "Bearer S3CRET", "sdrHost" to "S3CRET"), "aprs_settings" to mapOf("call" to "YO4XYZ", "code" to 12345, "isHost" to "S3CRET"))
        val text = AppBackup.write("0.26.0", 7, prefs, mapOf("qso" to "<EOH>")); check("Backup holds no secrets or addresses", "S3CRET" !in text && "12345" !in text)
        val restored = AppBackup.read(text, setOf("qso", "other")); check("Backup restores types", restored.prefs["radio_iot"] == mapOf("sdrFrequency" to "145.5", "sdrVolume" to .5f, "x" to true, "n" to 4, "t" to 5L) && restored.prefs["aprs_settings"] == mapOf("call" to "YO4XYZ") && restored.files == mapOf("qso" to "<EOH>"))
        check("Foreign file refused", runCatching { AppBackup.read("{}", emptySet()) }.isFailure)
        println("PASS: v0.26 satellites, HF, VARA, EmComm and backup")
    }
}
