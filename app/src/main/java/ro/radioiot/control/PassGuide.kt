package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** Direction of the Sun, good to a few hundredths of a degree: a landmark for the compass that is visible from everywhere. */
object Sun {
    fun look(ms: Long, lat: Double, lon: Double): Pair<Double, Double> {
        val d = ms / 86_400_000.0 - 10957.5; val g = Math.toRadians(357.529 + .98560028 * d); val q = 280.459 + .98564736 * d
        val l = Math.toRadians(q + 1.915 * sin(g) + .020 * sin(2 * g)); val e = Math.toRadians(23.439 - .00000036 * d); val ra = atan2(cos(e) * sin(l), cos(l)); val dec = asin(sin(e) * sin(l))
        val sidereal = Math.toRadians(280.46061837 + 360.98564736629 * d + lon); val h = sidereal - ra; val p = Math.toRadians(lat)
        val up = asin(sin(p) * sin(dec) + cos(p) * cos(dec) * cos(h)); val az = atan2(-sin(h), tan(dec) * cos(p) - sin(p) * cos(h)); return AntennaAim.turn(Math.toDegrees(az)) to Math.toDegrees(up)
    }
}

/** Offsets that make the compass show a direction known for certain. */
/** Compass replaced for a while by the gyroscope: [offset] turns its arbitrary zero to the true north. */
class CompassHold(val offset: Double, val since: Long) {
    fun minutes(now: Long) = ((now - since) / 60_000).coerceAtLeast(0)
    /** A phone gyroscope wanders slowly; how fast depends on the phone, so the owner is asked to check again. */
    fun old(now: Long) = minutes(now) >= 10
    companion object { fun of(m: FloatArray, side: AntennaAim.Side, azimuth: Double, now: Long) = CompassHold(AntennaAim.off(AntennaAim.aim(m, side).azimuth, azimuth), now) }
}

object MountCalibration {
    /** New offset from the shown and the true azimuth; [old] is already inside the shown one. */
    fun azimuth(shown: Double, real: Double, old: Double) = AntennaAim.off(0.0, old + AntennaAim.off(shown, real))
    /** Iron near the mount changes the field; the calibration is valid only for the field it was made in. */
    fun moved(then: Double, now: Double) = then > 1 && abs(now - then) / then > .15
}

/** What happened during one pass: how well the antenna followed the satellite and how strong it was. */
class PassScore {
    private class Point(val at: Long, val error: Double, val level: Double?, val elevation: Double)
    private val points = ArrayList<Point>()
    val size get() = points.size
    fun clear() = points.clear()
    /** Call once a second while the satellite is up. */
    fun add(at: Long, aim: AntennaAim.Aim?, look: Look, level: Double?) { if (look.elevation <= 0 || points.size >= 7200) return; points += Point(at, aim?.let { error(it, look) } ?: Double.NaN, level?.takeIf { it.isFinite() }, look.elevation) }
    fun report(): String? {
        if (points.size < 20) return null; val aimed = points.filter { !it.error.isNaN() }; val heard = points.filter { it.level != null }
        fun part(limit: Int) = aimed.count { it.error <= limit } * 100 / aimed.size
        val best = heard.maxByOrNull { it.level!! }
        return listOfNotNull("Urmărit ${SatGuide.span(points.last().at - points.first().at)}, până la ${points.maxOf { it.elevation }.roundToInt()}° deasupra orizontului.",
            if (aimed.isEmpty()) "Busola nu a răspuns." else "Antena a fost la cel mult 10° de satelit ${part(10)}% din timp și la cel mult 20° ${part(20)}% din timp.",
            best?.let { "Cel mai puternic: ${one(it.level!!)} dBFS, la ${it.elevation.roundToInt()}° înălțime" + (if (it.error.isNaN()) "" else ", cu antena la ${it.error.roundToInt()}° de satelit") + "." } ?: "Receptorul nu a mers în timpul trecerii.").joinToString("\n")
    }
    private fun one(v: Double) = String.format(Locale.US, "%.1f", v).replace('.', ',')
    companion object {
        /** Angle between the antenna and the satellite on the sky, degrees. */
        fun error(a: AntennaAim.Aim, l: Look): Double { val p = Math.toRadians(a.elevation); val q = Math.toRadians(l.elevation); return Math.toDegrees(acos((sin(p) * sin(q) + cos(p) * cos(q) * cos(Math.toRadians(a.azimuth - l.azimuth))).coerceIn(-1.0, 1.0))) }
        /** Near the zenith the azimuth means nothing: only the height is asked for. */
        fun advice(a: AntennaAim.Aim, l: Look, tolerance: Double = 6.0): String? { val e = error(a, l); if (e <= tolerance) return null; val turn = AntennaAim.off(a.azimuth, l.azimuth); return AntennaAim.advice(if (l.elevation > 80 || a.elevation > 80) 0.0 else turn, l.elevation - a.elevation, tolerance / 2) ?: "Corectează puțin" }
        /** Where to wait for the satellite: just above the horizon, where it comes up. */
        fun wait(p: SatPass) = Look(p.from, 5.0, 0.0)
    }
}
