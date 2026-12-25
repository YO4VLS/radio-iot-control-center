package ro.radioiot.control

import kotlin.math.*

/** Wireless weather sensors from synthetic IQ, and the choice of Home Assistant sensors. No recordings are stored in the project. */
object WeatherRadioV41Test {
    private const val RATE = 250_000
    private class Air(val rate: Int = RATE, val offset: Double = 0.0, val dc: Double = 0.0) {
        val out = java.io.ByteArrayOutputStream(); private val random = java.util.Random(7); private var phase = 0.0; private var part = 0.0
        /** [shift] is the frequency offset of the keyed carrier in hertz. */
        fun send(us: Double, amplitude: Double, shift: Double = 0.0) { part += us * rate / 1e6; val n = part.toInt(); part -= n
            repeat(n) { phase += 2 * PI * (offset + shift) / rate; out.write((127.5 + dc + amplitude * cos(phase) + random.nextGaussian() * 2.5).roundToInt().coerceIn(0, 255)); out.write((127.5 + amplitude * sin(phase) + random.nextGaussian() * 2.5).roundToInt().coerceIn(0, 255)) } }
        fun decode(): List<SensorFrame> { val got = ArrayList<SensorFrame>(); WeatherRadio(rate, offset) { got += it }.apply { feed(out.toByteArray()); finish() }; return got }
    }
    private fun bits(vararg bytes: Int) = bytes.flatMap { b -> (7 downTo 0).map { b shr it and 1 == 1 } }
    private fun air(rate: Int = RATE, offset: Double = 0.0, dc: Double = 0.0, body: Air.() -> Unit) = Air(rate, offset, dc).apply { send(30_000.0, 0.0); body(); send(40_000.0, 0.0) }.decode()
    private fun Air.pauses(b: List<Boolean>, times: Int, zero: Double, one: Double, sync: Double) = repeat(times) { for (x in b) { send(500.0, 60.0); send(if (x) one else zero, 0.0) }; send(500.0, 60.0); send(sync, 0.0) }
    private fun near(a: Double?, b: Double) = a != null && abs(a - b) < .051

    @JvmStatic fun main(args: Array<String>) {
        // CRC-8 0x31 against the check value published for the "123456789" string (CRC-8/NRSC-5 uses init 0xFF).
        check(SensorProtocols.crc8("123456789".map { it.code }.toIntArray(), 9, 0xff) == 0xf7)

        // Nexus: ID 0x5a, battery good, channel 2, -3.4 °C, 71 %.
        val t = -34 and 0xfff; val nexus = bits(0x5a, 0x90 or (t shr 8), t and 255, 0xf4) + bits(0x70).take(4)
        check(nexus.size == 36)
        fun nexusAir(rate: Int, offset: Double, dc: Double) = air(rate, offset, dc) { pauses(nexus, 6, 1000.0, 2000.0, 4000.0) }
        for (got in listOf(nexusAir(RATE, 0.0, 0.0), nexusAir(2_400_000, 300_000.0, 25.0), nexusAir(1_024_000, 128_000.0, 25.0))) { check(got.size == 1) { got }; val f = got[0]
            check(f.model == "Nexus-TH" && f.id == 0x5a && f.channel == 2 && f.batteryOk == true && near(f.temperature, -3.4) && near(f.humidity, 71.0) && !f.checked) { f }; check("fără sumă de control" in f.line() && "-3,4 °C" in f.line()) }
        // Two copies are not enough when there is no checksum.
        check(air { pauses(nexus, 2, 1000.0, 2000.0, 4000.0) }.isEmpty())

        // Bresser 3CH: Fahrenheit, sum of the bytes.
        val b3 = intArrayOf(0x21, 0x10 or (1580 shr 8), 1580 and 255, 55); val bresser = bits(*b3, b3.sum() and 255)
        fun widths(b: List<Boolean>, short: Double, long: Double) = air { repeat(6) { repeat(4) { send(750.0, 60.0); send(750.0, 0.0) }; for (x in b) { send(if (x) long else short, 60.0); send(if (x) short else long, 0.0) } } }
        widths(bresser, 250.0, 500.0).let { check(it.size == 1 && it[0].model == "Bresser 3CH" && it[0].checked && near(it[0].temperature, 20.0) && near(it[0].humidity, 55.0)) { it } }
        // One wrong bit: the checksum refuses it.
        check(widths(bresser.mapIndexed { i, x -> if (i == 20) !x else x }, 250.0, 500.0).isEmpty())

        // Ecowitt WH32-type message over frequency shift keying, 58 µs per bit, and the same with a damaged byte.
        fun shift(message: IntArray, bit: Double, rate: Int = RATE, offset: Double = 0.0) = air(rate, offset) { for (x in bits(0xaa, 0xaa, 0xaa, 0xaa, 0xaa, 0x2d, 0xd4, *message, 0xaa, 0xaa, 0xaa, 0xaa, 0xaa, 0xaa, 0xaa, 0xaa)) send(bit, 60.0, if (x) 35_000.0 else -35_000.0) }
        val station = intArrayOf(0x24, 191, 90, 0x02, 0x0e, 78, 8, 3, 0, 74, 0, 0, 0, 0, 0).let { it + SensorProtocols.crc8(it, 15) }.let { it + (it.sum() and 255) }
        for (got in listOf(shift(station, 58.0), shift(station, 58.0, 2_400_000, 300_000.0))) { check(got.size == 1) { got }; val f = got[0]; check(f.model.startsWith("Ecowitt WH") && f.id == 191 && near(f.temperature, 12.6) && near(f.humidity, 78.0) && f.direction == 90.0 && f.wind!! > 0) { f } }
        check(shift(station.copyOf().also { it[4] = it[4] xor 1 }, 58.0).isEmpty())
        val small = intArrayOf(0x30, 0xc3, 0x82, 0x0a, 0x5e).let { it + SensorProtocols.crc8(it, 5) }.let { it + (it.sum() and 255) }
        shift(small + IntArray(4), 56.0).let { check(it.size == 1 && it[0].model == "Ecowitt WH31" && near(it[0].temperature, 12.2) && near(it[0].humidity, 94.0)) { it } }
        // Bresser 5-in-1 with a slow sensor clock: 21.4 °C, 45 %, 1.2 m/s.
        val half = intArrayOf(0, 0x33, 0x80, 12, 0x40, 0x12, 0x00, 0x14, 0x02, 0x45, 0x10, 0x00, 0x00); half[0] = half.drop(1).sumOf { Integer.bitCount(it) }
        shift(IntArray(13) { half[it] xor 255 } + half, 121.5).let { check(it.size == 1 && it[0].model == "Bresser 5-in-1" && near(it[0].temperature, 21.4) && near(it[0].humidity, 45.0) && near(it[0].wind, 1.2) && near(it[0].direction, 90.0)) { it } }

        // Noise and a steady carrier are not sensors.
        check(Air().apply { send(2_000_000.0, 0.0) }.decode().isEmpty()); check(Air().apply { send(1_000_000.0, 50.0) }.decode().isEmpty())
        val junk = ByteArray(3_000_000).also { java.util.Random(3).nextBytes(it) }; val heard = ArrayList<SensorFrame>(); WeatherRadio(RATE) { heard += it }.feed(junk); check(heard.isEmpty()) { heard }

        // Radio sensors enter the readings only after they are chosen.
        WeatherData.clear(); val f = SensorFrame("Test", 7, 1, true, true, 20.5, 50.0, wind = 2.0, gust = 4.0); WeatherChoice.radio(f, 1_000_000)
        check(WeatherData.latest().isEmpty() && WeatherChoice.heard().single().name == "Test / 7 / canal 1")
        WeatherChoice.setMine(f.name, true); WeatherChoice.radio(f, 1_100_000); check(WeatherData.latest().size == 4 && WeatherData.latest().any { it.kind == "Vânt" && it.value == 4.0 } && WeatherChoice.heard().single().times == 2)
        WeatherChoice.setMine(f.name, false); check(WeatherData.latest().isEmpty())

        // Home Assistant: names, weather entities with their own units, and the choice.
        fun entity(id: String, state: String, a: Map<String, Any?>) = org.json.JSONObject().put("entity_id", id).put("state", state).put("last_updated", "2026-12-25T10:00:00.123456+00:00").put("attributes", org.json.JSONObject().also { j -> a.forEach { (k, v) -> j.put(k, v ?: org.json.JSONObject.NULL) } })
        val data = org.json.JSONArray().put(entity("sensor.curte", "4.5", mapOf("device_class" to "temperature", "unit_of_measurement" to "°C", "friendly_name" to "Curte"))).put(entity("sensor.cpu", "61", mapOf("device_class" to "temperature", "unit_of_measurement" to "°C", "friendly_name" to "Procesor")))
            .put(entity("weather.acasa", "cloudy", mapOf("temperature" to 41.0, "temperature_unit" to "°F", "humidity" to 80, "pressure" to null, "wind_speed" to 36, "wind_speed_unit" to "km/h", "friendly_name" to "Acasă"))).put(entity("sensor.lipsa", "unavailable", mapOf("device_class" to "temperature", "unit_of_measurement" to "°C")))
        WeatherData.ha(0, data); val all = WeatherData.latest(); check(all.size == 5) { all }; check(all.all { it.time == java.time.Instant.parse("2026-12-25T10:00:00.123456Z").toEpochMilli() })
        check(near(all.first { it.id == "weather.acasa" && it.kind == "Temperatură" }.value, 5.0) && near(all.first { it.id == "weather.acasa" && it.kind == "Vânt" }.value, 10.0) && WeatherChoice.label(all.first { it.id == "sensor.curte" }) == "Curte")
        WeatherChoice.chooseHa(0, setOf("sensor.curte", "sensor.oprit")); check(WeatherData.latest().map { it.id } == listOf("sensor.curte")); WeatherData.ha(0, data); check(WeatherData.latest().size == 1)
        WeatherChoice.chooseHa(0, null); check(WeatherData.latest().size == 5); WeatherData.clear()
        println("WeatherRadioV41Test OK")
    }
}
