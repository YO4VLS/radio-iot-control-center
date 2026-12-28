package ro.radioiot.control

/** Several saved places and the repeaters usable from a portable station. */
object PlacesPortableV67Test {
    private fun check(name: String, ok: Boolean) { if (!ok) throw AssertionError(name); println("PASS: $name") }
    @JvmStatic fun main(args: Array<String>) {
        val o = OwnPlace; val a = Qth("Acasă", HamMath.locator(45.0, 25.0, 4)); val b = Qth("Cabană", HamMath.locator(45.5, 25.5, 4)); val l = listOf(a, b); val homes = l.map { it.locator }
        fun at(q: Qth, km: Double = 0.0) = HamMath.center(q.locator).let { it.first + km / 111.2 to it.second }
        for (q in l) { val (y, x) = at(q, .3); check("recognised at ${q.name}", o.choose(y, x, homes, false, "") == q.locator); check("on the road ${q.name} is ignored", o.choose(y, x, homes, true, "") == HamMath.locator(y, x)) }
        val (y, x) = at(a, 20.0); check("between places the phone is followed", o.choose(y, x, homes, false, a.locator) == HamMath.locator(y, x)); check("no places", o.choose(y, x, emptyList(), false, "") == HamMath.locator(y, x))
        check("stored and read", o.readQths(o.writeQths(l)) == l); check("damaged storage gives nothing", o.readQths("{x").isEmpty() && o.readQths("").isEmpty() && o.readQths("[{\"name\":\"a\",\"locator\":\"KN\"}]").isEmpty())
        check("a new place is accepted", o.wrong(l, Qth("Radioclub", "KN34BK"), null) == null); check("coarse locator", "6 sau 8" in o.wrong(l, Qth("X", "KN34"), null)!!); check("name needed", "nume" in o.wrong(l, Qth(" ", "KN34BK"), null)!!)
        check("same locator twice", "deja salvat" in o.wrong(l, Qth("X", a.locator), null)!!); check("same name twice", "acest nume" in o.wrong(l, Qth("cabană", "KN34BK"), null)!!); check("a place may keep its own name and locator", o.wrong(l, a, 0) == null && o.wrong(l, a, 1) != null)
        check("the card names the place", WhereText.title(b.locator, PlaceMode.HOME, l) == "${b.locator} • Cabană" && WhereText.title("KN35AA", PlaceMode.AUTO, l).endsWith("Pe drum") && "scris" !in WhereText.title("KN35AA", PlaceMode.TYPED, l))

        val from = 44.4 to 26.1
        fun rep(call: String, km: Double, east: Double = 0.0, rx: Long? = 431_400_000, works: Boolean? = null) = Repeater(call, "", 439_000_000, rx, from.first + km / 111.2, from.second + east, "16K0F3E", "2030-01-01", false, works = works)
        /** Flat land at 80 m with a repeater at [top] and, if asked, a ridge halfway. */
        fun ground(r: Repeater, top: Double, ridge: Double = 80.0): Portable.Ground { val d = r.km(from); val p = (0..200).map { i -> Terrain.Point(d * i / 200, 0.0, 0.0, if (i in 95..105) ridge else 80.0) }; return Portable.Ground(r.lat, r.lon, Portable.raised(p, top)) }
        val peak = rep("PEAK", 120.0); val hidden = rep("HIDDEN", 120.0, 1.0); val near = rep("NEAR", 8.0); val low = rep("LOW", 150.0, -1.0); val gone = rep("STOPPED", 10.0, works = false); val single = rep("ONEWAY", 9.0, rx = null); val here = rep("HERE", .2)
        val all = listOf(low, hidden, near, peak, gone, single, here); val g = listOf(ground(peak, 2500.0), ground(hidden, 300.0, 2500.0), ground(near, 90.0), ground(low, 80.0), Portable.Ground(here.lat, here.lon, listOf(Terrain.Point(.2, here.lat, here.lon, 85.0))))
        check("only working repeaters with both frequencies", Portable.sites(all, from).size == 5)
        val hand = Portable.find(all, from, g, Portable.Kit.HAND); check("a distant peak comes first: ${hand.map { it.r.call }}", hand.first().r.call == "PEAK" && hand.first().good && hand.first().visible && hand.first().top == 2500)
        val far = Portable.find(listOf(near, peak), from, g, Portable.Kit.HAND).map { it.high }; check("high places are marked", far == listOf(true, false))
        check("the near ones stay", hand.any { it.r.call == "NEAR" } && hand.any { it.r.call == "HERE" }); check("behind a ridge or beyond the horizon is left out", hand.none { it.r.call == "HIDDEN" || it.r.call == "LOW" })
        fun level(k: Portable.Kit): Double { return Portable.level(g[0].points, k, 431.4).first }
        check("a better station hears more", level(Portable.Kit.HAND) < level(Portable.Kit.CAR) && level(Portable.Kit.CAR) < level(Portable.Kit.ROOF))
        check("places without terrain are not guessed", Portable.find(all, from, emptyList(), Portable.Kit.ROOF).isEmpty()); check("the words say what is known: ${hand.first().words()}", hand.first().words() == "șanse bune • vedere directă • repetor la 2500 m altitudine")
        val assets = listOf("app/src/main/assets", "src/main/assets", "../app/src/main/assets").map { java.io.File(it) }.first { it.isDirectory }
        run { fun s(n: String): Sequence<String> { return java.io.File(assets, n).readLines().asSequence() }
            val r = Repeater.book(Repeater.parse(s(Repeater.ASSET)), s(Repeater.PLACES), s(Repeater.NOTES)); check("Vf. Omu is found by name", r.filter { it.has("omu") }.map { it.call }.containsAll(listOf("YO9C", "YO9A"))) }
        println("PlacesPortableV67Test PASS")
    }
}
