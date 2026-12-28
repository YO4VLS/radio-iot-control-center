package ro.radioiot.control

/** Repeaters worth trying from where the owner stands, from the terrain between the two places. An estimate: buildings, woods and the real power of the repeater are not known. */
object Portable {
    /** What the owner transmits with; [gain] in dBi, [height] of the antenna above the ground in metres. */
    enum class Kit(val title: String, val detail: String, val watts: Double, val gain: Double, val height: Double) {
        HAND("În mână", "stație de 5 W, antenă scurtă, în loc deschis", 5.0, -3.0, 1.5), CAR("În mașină", "25 W, antenă pe mașină", 25.0, 2.0, 2.0), ROOF("Antenă sus", "25 W, antenă exterioară la 12 m", 25.0, 5.0, 12.0)
    }
    const val LIMIT = 200.0; const val GOOD = -100.0; const val WEAK = -116.0; const val MAST = 15.0
    /** [top] is the ground at the repeater, in metres above the sea. */
    class Found(val r: Repeater, val level: Double, val top: Int, val visible: Boolean, val high: Boolean = false) { val good get() = level >= GOOD
        fun words() = "${if (good) "șanse bune" else "posibil"} • ${if (visible) "vedere directă" else "peste relief"} • repetor la $top m altitudine" }
    /** One place on the way: repeaters at the same rounded position share the terrain. */
    class Ground(val lat: Double, val lon: Double, val points: List<Terrain.Point>)
    fun sites(all: List<Repeater>, from: Pair<Double, Double>): List<Pair<Double, Double>> = Repeater.near(all, from, Int.MAX_VALUE, LIMIT).filter { it.tx != null && it.rx != null }.map { it.lat to it.lon }.distinct()
    /** The list rounds positions to about 1 km, so the highest ground around is taken as the place of the repeater. */
    fun raised(points: List<Terrain.Point>, top: Double) = points.dropLast(1) + points.last().let { it.copy(ground = maxOf(it.ground, top)) }
    fun level(g: List<Terrain.Point>, kit: Kit, mhz: Double): Pair<Double, Boolean> { val p = Terrain.path(g, kit.height, MAST, mhz); return Terrain.received(kit.watts, kit.gain, 3.0, 1.0, p) to p.visible }
    /** Places at least 400 m above the owner come first: they are the ones worth knowing far from home. */
    fun find(all: List<Repeater>, from: Pair<Double, Double>, ground: List<Ground>, kit: Kit): List<Found> { val at = ground.associateBy { it.lat to it.lon }
        return Repeater.near(all, from, Int.MAX_VALUE, LIMIT).filter { it.tx != null && it.rx != null }.mapNotNull { r ->
            val g = at[r.lat to r.lon]?.points ?: return@mapNotNull null
            // Right next to the repeater there is no profile to speak of.
            val (l, v) = if (g.size < 3) -50.0 to true else level(g, kit, r.rx!! / 1e6)
            if (l < WEAK) null else Found(r, l, Math.round(g.last().ground).toInt(), v, g.last().ground - g.first().ground >= 400) }
            .sortedWith(compareByDescending<Found> { it.high }.thenByDescending { it.good }.thenByDescending { if (it.high) it.top.toDouble() else it.level }.thenBy { it.r.listen }) }
}
