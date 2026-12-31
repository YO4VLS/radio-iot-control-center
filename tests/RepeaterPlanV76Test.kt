package ro.radioiot.control

import java.io.File

/** Repeaters of the shipped list as channels: direction, width, tone, names, numbers. */
object RepeaterPlanV76Test {
    private fun <T> eq(a: T, b: T) = check(a == b) { "$a != $b" }
    private fun <T> file(n: String, f: (Sequence<String>) -> T) = listOf("app/src/main/assets", "src/main/assets", "../app/src/main/assets").map { File(it, n) }.first { it.isFile }.useLines(block = f)
    @JvmStatic fun main(args: Array<String>) { val day = "2026-12-31"; val raw = file(Repeater.ASSET) { Repeater.parse(it) }; val all = file(Repeater.PLACES) { p -> file(Repeater.NOTES) { n -> Repeater.book(raw, p, n) } }; val fm = all.filter(RepeaterPlan::fits); val k5 = MemoryPlan.targets[2]; val ft = MemoryPlan.targets[0]
        fun make(r: Repeater, mode: RepeaterPlan.Mode = RepeaterPlan.Mode.PAPER, tag: RepeaterPlan.Tag = RepeaterPlan.Tag.CALL, t: MemoryPlan.Target? = null) = RepeaterPlan.channel(r, 1, day, mode, tag, t)
        eq(listOf("8K50F3E", "16K0F3E", "200HA1A", "25K0FXW", "").map(RepeaterPlan::width), listOf(8500, 16000, 200, 25000, null))
        val c = fm.single { it.call == "YO3KRL-1" && it.lat < 45 }; val x = make(c); eq(listOf(x.name, x.hz, x.duplex, x.offset), listOf<Any>("YO3KRL-1", 439_075_000L, "-", 7_600_000L)); eq(MemoryPlan.tone(x), "CTCSS 173.8" to ""); check("RoLink" in x.comment && "necunoscut" !in x.comment) { x.comment }
        // What is transmitted is always the input of the repeater, and every channel survives the CSV and the check.
        check(fm.size > 80); for (r in fm) for (t in listOf(ft, k5)) { val y = make(r, t = t); eq(MemoryPlan.transmit(y), r.rx); val stop = MemoryPlan.issues(y, t).filter { it.stop }.map { it.text }; if (r.rx != null && r.rx!! >= 100_000_000 && y.duplex != "split") eq(stop, emptyList()) }
        val plan = RepeaterPlan.put(listOf(RadioChannel(12, "Al meu", 145_500_000, "FM")), fm, 10, day, RepeaterPlan.Mode.FM, RepeaterPlan.Tag.PLACE, ft); eq(plan.size, fm.size + 1); eq(plan.drop(1).take(3).map { it.number }, listOf(10, 11, 13)); eq(plan.map { it.number }.distinct().size, plan.size); check(plan.drop(1).all { it.mode == "FM" && it.name.length <= 8 }); val csv = ChannelCsv.export(plan); eq(ChannelCsv.read(csv).problems, emptyList()); eq(ChannelCsv.export(ChannelCsv.import(csv)), csv)
        check(fm.all { RepeaterPlan.present(plan, it) }); check(!RepeaterPlan.present(emptyList(), c)); eq(make(c, RepeaterPlan.Mode.NFM).mode, "NFM")
        val alone = c.copy(rx = null); eq(make(alone).duplex, "off"); check(RepeaterPlan.doubtful(alone)); val cross = make(c.copy(rx = 145_600_000)); eq(cross.duplex to cross.offset, "split" to 145_600_000L); val odd = make(c.copy(call = "YO03KRL-3", tone = "", tx = 145_600_000, rx = 146_200_000), t = ft); eq(odd.name, "YO03KRL3"); check("inversate" in odd.comment && "ton necunoscut" in odd.comment) { odd.comment }
        check(all.none { it.beacon && RepeaterPlan.fits(it) } && all.none { it.kind == Repeater.Kind.DIGITAL && RepeaterPlan.fits(it) }); println("PASS: ${fm.size} FM repeaters as channels") }
}
