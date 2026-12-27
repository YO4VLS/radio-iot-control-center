package ro.radioiot.control

/** The RoLink frequency table, on made-up rows with the layout of the page. */
object RolinkTableV58Test {
    @JvmStatic fun main(args: Array<String>) {
        fun row(vararg c: String) = "<tr class=\"x\">\n" + c.joinToString("") { "<td class='o'>$it</td>\n" } + "</tr>"
        val page = "<html><table><tr><th>Nod</th></tr>" + row("<b>Deal Vf.</b>", "439.075", "-7.6", "103.5", "repetor", "N0CALL / Persoană") + row("Oraş &amp; sat", "145.4125", "", "103.5", "simplex", "N0CALL") + row("Fără frecvenţă", "x", "", "", "", "") + row("Shift greşit", "439.1", "abc", "88.5", "repetor", "") + row("Fără ton", "432.5", "", "da", "split", "") + "</table>"
        val l = RolinkTable.parse(page); check(l.map { it.place } == listOf("Deal Vf.", "Oraș & sat", "Fără ton")) { "$l" }
        check(l[0].hz == 439_075_000L && l[0].input == 431_475_000L && l[0].tone == "103.5" && l[1].shift == 0L && l[2].tone.isEmpty()); check("Persoană" !in RolinkTable.write(l) && "N0CALL" !in RolinkTable.write(l))
        check("ecart −7,6 MHz • ton 103,5 • RoLink • repetor" in l[0].line()) { l[0].line() }; check("Emiți pe 431,475 MHz" in l[0].details("azi") && "Nu arată dacă" in l[0].details("azi")) { l[0].details("azi") }
        check(RolinkTable.read(RolinkTable.write(l)) == l); check(RolinkTable.read("stricat\n") .isEmpty())
        check(RolinkTable.pick(l, "oras", null).size == 1 && RolinkTable.pick(l, "439,075", null).size == 1 && RolinkTable.pick(l, "rolink", "2 m").single().hz == 145_412_500L && RolinkTable.pick(l, "", null).size == 3 && RolinkTable.pick(l, "nimic", null).isEmpty())
        for (s in listOf("", "<html>Eroare</html>", "<table><tr><td>a</td></tr></table>")) check(runCatching { RolinkTable.parse(s) }.isFailure) { s }
        // The real page, only where a copy is given; it is not kept in the repository.
        System.getenv("ROLINK_PAGE")?.let { p -> val r = RolinkTable.parse(java.io.File(p).readText()); println("real page: ${r.size} nodes, ${r.count { it.tone.isNotBlank() }} with tone") }
        println("PASS: RoLink frequency table")
    }
}
