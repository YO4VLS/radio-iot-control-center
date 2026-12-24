package ro.radioiot.control

/** What one drone announced. Everything is declared by the drone and can be wrong or false. */
class Drone(val address: String) {
    var id = ""; var idKind = ""; var type = ""; var status = ""; var operatorId = ""; var note = ""
    var lat: Double? = null; var lon: Double? = null; var altitude: Double? = null; var height: Double? = null; var heightAbove = ""
    var speed: Double? = null; var climb: Double? = null; var course: Int? = null
    var pilotLat: Double? = null; var pilotLon: Double? = null; var pilotKind = ""
    var rssi = -127; var at = 0L; var messages = 0; val via = linkedSetOf<String>()
    val trail = ArrayList<Pair<Double, Double>>()
}

/** Open Drone ID messages (ASTM F3411 / ASD-STAN EN 4709-002), checked against the reference decoder opendroneid-core-c. */
object RemoteId {
    const val SERVICE = 0xfffa
    private const val SIZE = 25
    private val types = arrayOf("", "Avion (aripă fixă)", "Elicopter sau multicopter", "Autogir", "Hibrid cu decolare verticală", "Ornitopter", "Planor", "Zmeu", "Balon liber", "Balon captiv", "Dirijabil", "Parașută / cădere liberă", "Rachetă", "Aparat legat cu cablu", "Obstacol la sol", "Alt tip")
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 255
    private fun u16(b: ByteArray, i: Int) = u(b, i) or (u(b, i + 1) shl 8)
    private fun i32(b: ByteArray, i: Int) = u16(b, i) or (u16(b, i + 2) shl 16)
    private fun text(b: ByteArray, from: Int, n: Int) = String(b, from, n, Charsets.US_ASCII).substringBefore('\u0000').filter { it in ' '..'~' }.trim()
    private fun place(b: ByteArray, i: Int): Pair<Double, Double>? { val lat = i32(b, i) / 1e7; val lon = i32(b, i + 4) / 1e7; return if (lat == 0.0 && lon == 0.0 || lat !in -90.0..90.0 || lon !in -180.0..180.0) null else lat to lon }
    private fun altitude(raw: Int) = if (raw == 0) null else raw * .5 - 1000

    /** Bluetooth service data: application code 0x0D, counter, message or pack. */
    fun bluetooth(d: ByteArray, into: Drone) = d.size >= 2 + SIZE && u(d, 0) == 0x0d && message(d, 2, into)
    /** Wi-Fi vendor element: FA-0B-BC, type 0x0D, counter, pack. */
    fun wifi(e: ByteArray, into: Drone) = e.size > 5 && u(e, 0) == 0xfa && u(e, 1) == 0x0b && u(e, 2) == 0xbc && u(e, 3) == 0x0d && message(e, 5, into)

    private fun message(b: ByteArray, o: Int, d: Drone, nested: Boolean = false): Boolean {
        if (o >= b.size) return false
        val kind = u(b, o) shr 4
        if (kind == 15) {
            if (nested || o + 3 > b.size || u(b, o + 1) != SIZE) return false
            val n = u(b, o + 2); if (n !in 1..9 || o + 3 + n * SIZE > b.size) return false
            return (0 until n).count { message(b, o + 3 + it * SIZE, d, true) } > 0
        }
        if (o + SIZE > b.size) return false
        when (kind) {
            0 -> { val idType = u(b, o + 1) shr 4; val name = when (idType) { 1, 2 -> text(b, o + 2, 20); 3, 4 -> (0 until 20).joinToString("") { "%02x".format(u(b, o + 2 + it)) }.trimEnd('0'); else -> "" }
                types.getOrNull(u(b, o + 1) and 15)?.takeIf { it.isNotEmpty() }?.let { d.type = it }
                // A drone may send several identifiers; the serial number is the one worth keeping.
                if (name.isNotBlank() && (d.id.isBlank() || idType == 1 || d.idKind != "număr de serie")) { d.id = name; d.idKind = when (idType) { 1 -> "număr de serie"; 2 -> "înmatriculare"; 3 -> "identificator UTM"; else -> "identificator de sesiune" } } }
            1 -> { val f = u(b, o + 1); d.status = when (f shr 4) { 1 -> "la sol"; 2 -> "în zbor"; 3 -> "urgență"; 4 -> "defect Remote ID"; else -> "" }
                val course = u(b, o + 2) + if (f and 2 != 0) 180 else 0; d.course = course.takeIf { it <= 360 }?.rem(360)
                val s = u(b, o + 3); d.speed = if (f and 1 == 0) s * .25 else if (s == 255) null else s * .75 + 63.75
                d.climb = b[o + 4].toInt().takeIf { it != 126 }?.times(.5)
                place(b, o + 5).let { p -> d.lat = p?.first; d.lon = p?.second; if (p != null && d.trail.lastOrNull() != p) { d.trail += p; if (d.trail.size > 300) d.trail.removeAt(0) } }
                d.altitude = altitude(u16(b, o + 15)) ?: altitude(u16(b, o + 13)); d.height = altitude(u16(b, o + 17)); d.heightAbove = if (f and 4 != 0) "față de sol" else "față de decolare" }
            2 -> {}
            3 -> text(b, o + 2, 23).let { if (it.isNotBlank()) d.note = it }
            4 -> place(b, o + 2)?.let { d.pilotLat = it.first; d.pilotLon = it.second; d.pilotKind = when (u(b, o + 1) and 3) { 0 -> "Locul decolării"; 1 -> "Pilot"; 2 -> "Pilot (poziție fixă)"; else -> "Operator" } }
            5 -> text(b, o + 2, 20).let { if (it.isNotBlank()) d.operatorId = it }
            else -> return false
        }
        d.messages++; return true
    }
}

/** Drones heard in this session; the same serial received by Bluetooth and Wi-Fi is one drone. */
class DroneBook {
    private val seen = linkedMapOf<String, Drone>()
    val size get() = list().size
    fun bluetooth(address: String, data: ByteArray, rssi: Int, now: Long) = put(address, "Bluetooth", rssi, now) { RemoteId.bluetooth(data, it) }
    fun wifi(address: String, element: ByteArray, rssi: Int, now: Long) = put(address, "Wi-Fi", rssi, now) { RemoteId.wifi(element, it) }
    private fun put(address: String, via: String, rssi: Int, now: Long, read: (Drone) -> Boolean): Boolean {
        val key = "$via $address"; val old = seen[key]; if (old == null && seen.size >= 200) return false
        val d = old ?: Drone(key); if (!read(d)) return false
        d.rssi = rssi; d.at = now; d.via += via; seen[key] = d; return true
    }
    fun list(): List<Drone> = seen.values.groupBy { it.id.ifBlank { it.address } }.values.map { g -> g.maxByOrNull { it.at }!!.also { best -> g.forEach { best.via += it.via } } }.sortedByDescending { it.at }
    fun clear() = seen.clear()
}
