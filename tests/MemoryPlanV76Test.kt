package ro.radioiot.control

/** Reading, checking and rearranging memories. The first file has the shape of the sample in CHIRP's own tests, with other names. */
object MemoryPlanV76Test {
    private fun <T> eq(a: T, b: T) = check(a == b) { "$a != $b" }
    private const val HEAD = "Location,Name,Frequency,Duplex,Offset,Tone,rToneFreq,cToneFreq,DtcsCode,DtcsPolarity,RxDtcsCode,CrossMode,Mode,TStep,Skip,Power,Comment,URCALL,RPT1CALL,RPT2CALL,DVCODE"
    private fun c(n: Int, name: String = "R$n", hz: Long = 145_600_000, mode: String = "FM", duplex: String = "", offset: Long = 0, vararg f: Pair<String, String>) = RadioChannel(n, name, hz, mode, duplex, offset, "", mapOf(*f))
    private fun csv() {
        val text = "$HEAD\r\n25,TEST-1,443.100000,+,5.000000,DTCS,88.5,88.5,032,NN,023,Tone->Tone,FM,5.00,,50W,,,,,\r\n26,TEST-2,147.380000,+,0.600000,Tone,100.0,100.0,023,NN,023,Tone->Tone,FM,5.00,,50W,,,,,\r\n"
        val r = ChannelCsv.read(text); eq(r.problems, emptyList()); eq(r.channels.map { it.number to it.hz }, listOf(25 to 443_100_000L, 26 to 147_380_000L)); eq(ChannelCsv.export(r.channels), text)
        // A channel made here has every value that CHIRP would refuse when empty.
        val made = ChannelCsv.export(listOf(c(0, hz = 145_662_500))).lines()[1].split(','); eq(made.take(16), "0,R0,145.662500,,0.000000,,88.5,88.5,023,NN,023,Tone->Tone,FM,5.00,,50W".split(',')); eq(made.size, 21)
        // Comments, zero, blank frequency, bad lines and doubles do not lose the others.
        val mixed = ChannelCsv.read("\uFEFF# made \"by hand\n$HEAD\n0,A,145.5,,,,,,,,,,FM,,,,,,,,\n# note\n1,,,,,,,,,,,,,,,,,,,,\n2,B,abc,,,,,,,,,,FM,,,,,,,,\n3,C\n0,D,433.5,,,,,,,,,,FM,,,,,,,,\n5,E,433.0125,,,,,,,,,,auto,,,,\"x\ny\",,,,\n6,F,433,,,,,,,,,,XYZ,,,,,,,,\n")
        eq(mixed.channels.map { it.number to it.mode }, listOf(0 to "FM", 5 to "Auto")); eq(mixed.comments, 2); eq(mixed.problems.map { it.substringBefore(':') }, listOf("Linia 6", "Linia 7", "Linia 8", "Linia 11")); eq(mixed.channels[1].comment, "x\ny")
        // Romanian spreadsheet, and one tone column for both directions.
        val ro = ChannelCsv.read("Location;Name;Frequency;Duplex;Offset;Tone;rToneFreq;Mode;TStep\n1;Repetor;439,075;-;7,6;TSQL;88,5;NFM;12,5\n").channels.single(); eq(ro.hz to ro.offset, 439_075_000L to 7_600_000L); eq(MemoryPlan.tone(ro), "CTCSS 88.5" to "CTCSS 88.5"); eq(ChannelCsv.row(ro)["TStep"], "12.50")
        eq(ChannelCsv.read("Location,Frequency\n1,145500 kHz\n2,145.5 MHz\n3,145.1234567\n").let { r2 -> r2.channels.map { it.hz } to r2.problems.size }, listOf(145_500_000L, 145_500_000L) to 1)
        check(runCatching { ChannelCsv.read("Name,Mode\nA,FM\n") }.isFailure && runCatching { ChannelCsv.read("") }.isFailure && runCatching { ChannelCsv.read("$HEAD\n1,\"open") }.isFailure && runCatching { ChannelCsv.import("$HEAD\n3,C\n") }.isFailure)
        // Unknown columns survive; the stored text is stable.
        val own = ChannelCsv.read("Location,Name,Frequency,Bank\n1,A,145.5,Local\n").channels; eq(own.single().fields["Bank"], "Local"); val once = ChannelCsv.export(own); check("Bank" in once.lines()[0] && "Local" in once.lines()[1]); eq(ChannelCsv.export(ChannelCsv.read(once).channels), once)
    }
    private fun rules() {
        eq(MemoryPlan.codes.size, 104); eq(MemoryPlan.tones.size, 50)
        fun stops(x: RadioChannel, t: MemoryPlan.Target? = null) = MemoryPlan.issues(x, t).filter { it.stop }.map { it.text }
        val (ft857, ft817, k5) = MemoryPlan.targets; val good = c(1, "YO REP", 439_075_000, "FM", "-", 7_600_000, "Tone" to "Tone", "rToneFreq" to "88.5"); MemoryPlan.targets.forEach { eq(MemoryPlan.issues(good, it), emptyList()) }
        val cross = c(2, f = arrayOf("Tone" to "Cross", "CrossMode" to "Tone->DTCS", "rToneFreq" to "77", "RxDtcsCode" to "23", "DtcsPolarity" to "NR")); eq(MemoryPlan.tone(cross), "CTCSS 77.0" to "DCS 023I"); eq(stops(cross, ft857), emptyList()); eq(stops(cross, ft817).size, 1)
        eq(stops(c(1, "Repetor București", mode = "DMR", duplex = "off"), ft857).size, 4); eq(stops(c(0, duplex = "split", offset = 146_000_000), k5).size, 2); eq(stops(c(1, hz = 200_000_000, duplex = "off"), k5), emptyList())
        eq(stops(c(1, f = arrayOf("Tone" to "DTCS", "DtcsCode" to "999", "DtcsPolarity" to "XX", "Power" to "mult", "TStep" to "x"))).size, 4); eq(stops(c(1, duplex = "-", offset = 200_000_000)).size, 1)
        check(MemoryPlan.issues(c(1, hz = 156_800_000)).single().let { !it.stop && "radioamatori" in it.text }); eq(MemoryPlan.issues(c(1, hz = 156_800_000, duplex = "off")), emptyList())
        eq(MemoryPlan.shortName("Ștefănești\\ țară", ft857), "Stefanes"); eq(MemoryPlan.shortName("Repetor ă", k5), "Repetor a")
        eq(channelDraft(cross).tone, 77.0); eq(channelDraft(c(1, f = arrayOf("Tone" to "Cross", "CrossMode" to "DTCS->Tone"))).tone, null)
    }
    private fun order() {
        val a = c(1, "A"); val b = c(2, "B", 145_650_000); val x = c(2, "X", 145_700_000); val plan = listOf(a, b)
        val d = MemoryPlan.diff(plan, listOf(a.copy(fields = mapOf("TStep" to "5")), x, c(9))); eq(listOf(d.same, d.changed.size, d.added.size, d.gone.size), listOf(1, 1, 1, 0))
        val (l, added, moved) = MemoryPlan.add(plan, listOf(a.copy(number = 7), x, c(3, "Z", 433_500_000))); eq(added to moved, 2 to 1); eq(l.associate { it.number to it.name }, mapOf(1 to "A", 2 to "B", 3 to "Z", 4 to "X"))
        eq(MemoryPlan.move(plan, 1, 2).associate { it.number to it.name }, mapOf(2 to "A", 1 to "B")); eq(MemoryPlan.move(plan, 1, 50).map { it.number }, listOf(50, 2)); eq(MemoryPlan.renumber(plan, 0).map { it.number }, listOf(0, 1)); check(runCatching { MemoryPlan.renumber(plan, 9999) }.isFailure)
        eq(MemoryPlan.twins(listOf(a, a.copy(number = 8, name = "Other"), b)).single().map { it.number }, listOf(1, 8)); eq(MemoryPlan.find(plan, "145,65").map { it.name }, listOf("B")); eq(MemoryPlan.find(plan, "").size, 2)
    }
    @JvmStatic fun main(args: Array<String>) { csv(); rules(); order(); println("MemoryPlanV76Test OK") }
}
