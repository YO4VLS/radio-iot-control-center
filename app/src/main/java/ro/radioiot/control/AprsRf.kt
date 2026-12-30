package ro.radioiot.control

import java.util.Locale

enum class TncKind(val label: String) { BLE("Bluetooth LE"), SPP("Bluetooth SPP"), TCP("TCP"), USB("USB") }
/** The TNC chosen by the user. [target] is a Bluetooth address, a host or USB vendor:product; [port] is the TCP port or the USB speed. */
data class Tnc(val kind: TncKind, val target: String, val port: Int, val name: String) {
    fun validate() {
        require(when (kind) {
            TncKind.BLE, TncKind.SPP -> target.matches(Regex("([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}"))
            TncKind.TCP -> target.isNotBlank() && target.length <= 253 && target.none { it.isWhitespace() || it == '/' || it == '@' } && port in 1..65535
            TncKind.USB -> target.matches(Regex("[0-9]{1,5}:[0-9]{1,5}")) && port in 1200..2_000_000
        }) { "TNC invalid. Conectează-l din nou din APRS → Setări." }
    }
    fun store() = listOf(kind.name, target, port.toString(), name.replace('\t', ' ')).joinToString("\t")
    companion object {
        fun parse(s: String?): Tnc? = runCatching { val f = s.orEmpty().split('\t'); Tnc(TncKind.valueOf(f[0]), f[1], f[2].toInt(), f[3]).also { it.validate() } }.getOrNull()
    }
}
object AprsPath {
    private val wide = Regex("WIDE([1-7])-([1-7])")
    fun parse(s: String) = s.split(',').map { AprsProtocol.normalize(it) }.filter { it.isNotBlank() }
    /** Reason a path must not be used for automatic beacons, or null. */
    fun refusal(path: List<String>): String? = when {
        path.size > 8 || path.any { !AprsProtocol.validCall(it) } -> "Path RF invalid"
        path.any { it == "ARISS" || it == "RS0ISS" } && path.any { it.startsWith("WIDE") } -> "Pentru ISS folosește numai ARISS, fără WIDE"
        path.sumOf { wide.matchEntire(it)?.groupValues?.get(2)?.toInt() ?: 0 } > 3 -> "Path prea lung: cel mult 3 salturi WIDE; recomandat WIDE1-1,WIDE2-1"
        else -> null
    }
    /** Digipeater that repeated a packet, or null when it was heard directly. */
    fun digipeater(p: AprsPacket): String? { val used = p.path.filter { it.endsWith("*") }.map { it.dropLast(1) }; return used.lastOrNull { !it.startsWith("WIDE") } ?: used.lastOrNull() }
}
/** Radio part of a tracker session. Kept in memory only, so permission to transmit ends with the session. */
data class TrackerRf(val tnc: Tnc, val path: List<String>, val fixed: Boolean = false)

/** Decides when a beacon is due. A restored connection never causes a beacon by itself. */
class BeaconSchedule(private val minutes: Int, private val smart: Boolean) {
    private var last: Long? = null; private var heading: Double? = null; private var quiet = 0L
    fun connected(now: Long) { if (last != null) quiet = now + 60_000 }
    fun due(now: Long, speed: Double?, course: Double?): Boolean {
        val at = last ?: return true
        if (now < quiet) return false
        return if (smart) SmartBeacon.due(now - at, speed, course, heading, minutes) else now - at >= minutes * 60_000L
    }
    fun sent(now: Long, course: Double?) { last = now; heading = course }
    /** Continues another one, so that moving the tracker back and forth sends no extra positions. */
    fun follow(o: BeaconSchedule?) = apply { if (o != null) { last = o.last; heading = o.heading; quiet = o.quiet } }
}
