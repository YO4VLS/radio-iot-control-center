package ro.radioiot.control

/** QO-100 as a destination of the compass. */
object QoAimV57Test {
    private fun same(a: Any?, b: Any?) = check(a == b) { "$a instead of $b" }
    @JvmStatic fun main(args: Array<String>) {
        fun find(s: String) = LabTargets.find(s, emptyList(), emptyList(), emptyList(), null)
        for (s in listOf("QO-100", "qo100", "q100", "Q 100", "qo", "Es'hail", "eshail-2")) check(find(s).any { it.sat == LabTargets.QO100 }) { s }
        for (s in listOf("ISS", "100", "KN34", "-", "45.0, 26.0", "q1000")) check(find(s).none { it.sat == LabTargets.QO100 }) { s }
        same(LabTargets.satellites().size, SatGuide.all.size + 1); same(LabTargets.satellites().map { it.key }.distinct().size, SatGuide.all.size + 1); same(LabTargets.satellites().first(), LabTargets.qo100)
        // Saved destinations keep it; the 10 GHz downlink is not offered to a receiver directly.
        same(LabTargets.read(LabTargets.write(listOf(LabTargets.qo100))), listOf(LabTargets.qo100)); same(LabTargets.qo100.hz, null)
        // Independent closed formula for a geostationary satellite on a sphere: within a few tenths of a degree.
        for ((lat, lon) in listOf(45.0 to 26.0, 47.0 to 22.0, 44.2 to 28.6, 60.0 to -5.0, -20.0 to 30.0)) {
            val d = Math.toRadians(SatMath.QO100_LON - lon); val f = Math.toRadians(lat); val c = Math.cos(f) * Math.cos(d); val el = Math.toDegrees(Math.atan2(c - 6378.137 / 42164.17, Math.sqrt(1 - c * c))); val az = (Math.toDegrees(Math.atan2(Math.sin(d), -Math.sin(f) * Math.cos(d))) + 360) % 360
            val l = SatMath.geo(lat, lon, SatMath.QO100_LON); check(Math.abs(AntennaAim.off(l.azimuth, az)) < .3 && Math.abs(l.elevation - el) < .3) { "$lat $lon: $l, $az $el" }
        }
        // Level phone to the south-east: right and up.
        val l = SatMath.geo(45.0, 26.0, SatMath.QO100_LON); same(AntennaAim.advice(AntennaAim.off(150.0, l.azimuth), l.elevation - 10), "Rotește la dreapta 30°, ridică 28°")
        println("QO-100 aiming v0.57: PASSED")
    }
}
