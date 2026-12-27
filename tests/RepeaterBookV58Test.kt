package ro.radioiot.control

import java.io.File

/** Places, tones, expired entries and the owner's corrections in the repeater list. */
object RepeaterBookV58Test {
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    private fun <T> file(n: String, f: (Sequence<String>) -> T) = listOf("app/src/main/assets", "src/main/assets", "../app/src/main/assets").map { File(it, n) }.first { it.isFile }.useLines(block = f)
    @JvmStatic fun main(args: Array<String>) {
        val day = "2026-12-27"; val raw = file(Repeater.ASSET) { Repeater.parse(it) }; val all = file(Repeater.PLACES) { p -> file(Repeater.NOTES) { n -> Repeater.book(raw, p, n) } }
        check(all.all { it.near != null }) { "without a place: ${all.filter { it.near == null }}" }; same("no doubles", all.size, all.map { it.id }.distinct().size); check(all.size > 200)
        fun find(q: String, old: Boolean = true) = Repeater.pick(all, q, null, null, old, day, 44.18 to 28.65)
        // The two repeaters that could not be found.
        for (q in listOf("agigea", "Agigea rolink", "439.025", "439,025", "YO3KRL-2")) check(find(q).any { it.id.startsWith("ancom:YO3KRL-2:439025000:431425000") }) { q }
        for (q in listOf("constanta", "Constanța", "rolink constanţa", "439.075")) check(find(q).any { it.id.startsWith("ancom:YO3KRL-1:439075000:431475000:44.18") }) { q }
        val a = find("agigea")[0]; same("label", "Agigea", a.label); same("title", "YO3KRL-2 • Agigea", a.title); same("tone", "103.5", a.tone); same("shift", "ecart −7,6 MHz", a.shift())
        a.line(null, day).let { check("ton 103,5" in it && "RoLink" in it && "expirată în listă" in it) { it } }; a.details(null, day).let { check("poate funcționa totuși" in it && "indicat de YO4VLS" in it && "județul Constanța" in it && "nu apare" !in it) { it } }
        val c = find("439.075").first(); same("tone", "173.8", c.tone); same("other town, same call", "", all.single { it.call == "YO3KRL-1" && it.lat > 46 }.tone)
        check(find("agigea", false).none { it.call == "YO3KRL-2" }); check(find("qwertz").isEmpty())
        // Names: useful ones stay, those that repeat the call sign give way to the place.
        val n = Repeater.Near("Ceahlău", 8, "Neamț", ""); val r = a.copy(call = "YO0AA-1", name = "Repetor YO0AA - 1", near = n); same("far place", "la 8 km de Ceahlău", r.label); same("useful name", "Repetor Toaca, la 8 km de Ceahlău", r.copy(name = "Repetor Toaca").label); same("already there", "Rolink Ceahlau", r.copy(name = "Rolink Ceahlau").label); same("no place", "Repetor YO0AA - 1", r.copy(near = null).label)
        // A renewed authorisation hides the old one.
        same("newest", listOf("2031-01-01" to "Vârf"), Repeater.book(listOf(a.copy(name = "Vârf"), a.copy(name = "", until = "2031-01-01")), emptySequence(), emptySequence()).map { it.until to it.name })

        // Radio map: expired is not the same as stopped, and stays visible.
        val p = RadioPlaces.ancom(a, day); same("not marked as stopped", null, p.live); same("date", "16.10.2024", p.expired); check("Autorizația apare expirată la 16.10.2024" in p.details(null) && "expirată în listă" in p.line(null) && "ton 103,5" in p.line(null)) { p.line(null) }
        val places = RadioPlaces.official(all, day); check(RadioPlaces.pick(places, RadioPlaces.Filter("rolink agigea"), null).any { it.id == a.id }); same("same number", all.size, places.size)
        // The correction is written, read back and applied to the list.
        val mine = p.copy(id = "mine:x", tone = "88.5", live = true, source = RadioPlaces.MINE, dated = "27.12.2026", expired = "", input = null); val back = RadioPlaces.of(RadioPlaces.json(mine))!!; same("works", true, back.live); same("stopped", false, RadioPlaces.of(RadioPlaces.json(mine.copy(live = false)))!!.live); same("unknown", null, RadioPlaces.of(RadioPlaces.json(mine.copy(live = null)))!!.live); same("csv", true, RadioPlaces.read(RadioPlaces.writeCsv(listOf(mine))).places.single().live)
        val fixed = Repeater.corrected(all, mapOf(a.id to back)); same("size", all.size, fixed.size); val f = fixed.single { it.mine.isNotEmpty() }; same("tone", "88.5", f.tone); same("input", null, f.rx); check("funcționează, notat de tine" in f.line(null, day) && "din corecția ta" in f.details(null, day)) { f.line(null, day) }
        check("oprit, notat de tine" in f.copy(works = false).line(null, day)); check(LabTargets.nearest(all, 44.1 to 28.6, day).any { it.name == "YO3KRL-2" }); check(LabTargets.find("agigea", emptyList(), all, emptyList(), 44.1 to 28.6).any { it.name == "YO3KRL-2" })
        println("PASS: repeater places, tones, expired entries and corrections")
    }
}
