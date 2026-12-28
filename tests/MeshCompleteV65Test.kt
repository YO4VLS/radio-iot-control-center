package ro.radioiot.control

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Settings, administration, routes and the common page, against simulated nodes that follow the public protocols. */
object MeshCompleteV65Test {
    private const val ME = 0x11223344; private const val ANA = 0x55667788
    private fun le(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun h(vararg v: Int) = v.map { it.toByte() }.toByteArray()
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    private fun fails(name: String, f: () -> Unit) = check(runCatching(f).isFailure) { "$name accepted" }

    private fun settings() {
        same("sections", 23, MtSettings.all.size); check(MtSettings.all.map { it.key }.distinct().size == MtSettings.all.size)
        // Every field of every section is written and read back, and an unknown field of a newer firmware survives.
        for (s in MtSettings.all) { check(s.fields.map { "${it.n}/${if (it.kind == MtKind.BIT) it.range.first else 0}" }.let { it.distinct().size == it.size }) { "double field in ${s.title}" }
            var raw = PbOut().int(900, 77).data(901, "nou".toByteArray()).done(); val want = LinkedHashMap<MtField, String>()
            for (f in s.fields) { val v = when (f.kind) { MtKind.FLAG, MtKind.BIT -> "1"; MtKind.CHOICE -> "${f.options.last().first}"; MtKind.FLOAT -> "1.5"; MtKind.TEXT, MtKind.SECRET -> "ab"; MtKind.KEYS -> java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 7 }); else -> "${f.range.last.coerceAtMost(90)}" }; raw = MtSettings.write(raw, f, v); want[f] = v }
            for ((f, v) in want) check(MtSettings.read(raw, f).replace(',', '.').trim() == v) { "${s.title}/${f.label}: wrote $v, read ${MtSettings.read(raw, f)}" }
            check(PbIn(raw).int(900) == 77 && PbIn(raw).text(901) == "nou") { "${s.title} lost an unknown field" } }
        val lora = MtSettings.section(6)!!; val hop = lora.fields.first { it.n == 8 }; fails("9 hops") { MtSettings.write(ByteArray(0), hop, "9") }; fails("words") { MtSettings.write(ByteArray(0), hop, "abc") }
        // Links as made by the official application: settings, radio, "add" flag; damaged ones are refused.
        val ch = PbOut().data(2, ByteArray(16) { 3 }).data(3, "Test".toByteArray()).done(); val radio = PbOut().int(1, 1).int(7, 3).done(); val l = MtLink.readChannels(MtLink.channels(listOf(ch), radio, false))!!; check(l.names == listOf("Test") && l.region == 3 && !l.add)
        check(MtLink.readChannels(MtLink.channels(listOf(ch), radio, true))!!.let { it.add && it.lora == null }); check(Codes.parse(MtLink.channels(listOf(ch), radio, false)) is CodeContent.MeshtasticChannels); check(MtLink.readChannels("https://meshtastic.org/e/#%%%") == null && MtLink.readChannels("https://example.org/e/#CgA") == null)
        val u = PbOut().data(2, "Test Unu".toByteArray()).data(8, ByteArray(32) { 1 }).done(); check(MtLink.readContact(MtLink.contact(ANA, u))!!.let { it.num == ANA && it.name == "Test Unu" }); check(Codes.parse(MtLink.contact(ANA, u)) is CodeContent.MeshtasticContact) }

    private fun rx(from: Int, port: Int, body: ByteArray, id: Int, req: Int = 0, extra: PbOut.() -> Unit = {}) = PbOut().msg(2, PbOut().fixed(1, from).fixed(2, ME).msg(4, PbOut().int(1, port).data(2, body).fixed(6, req).apply(extra)).fixed(6, id)).done()
    private fun meshtastic() {
        val out = ArrayList<PbIn>(); val n = MtNode({ 1_800_000_000_000L }, { out += PbIn(it) }) {}; var restarts = 0; n.restarts = { restarts++ }; n.begin(); val nonce = out.single().int(3)
        fun user(name: String) = PbOut().data(2, name.toByteArray()).data(3, "T".toByteArray()).data(8, ByteArray(32) { 1 })
        n.frame(PbOut().msg(3, PbOut().int(1, ME)).done()); n.frame(PbOut().msg(4, PbOut().int(1, ME).msg(2, user("Eu"))).done()); n.frame(PbOut().msg(4, PbOut().int(1, ANA).msg(2, user("Test Unu"))).done())
        n.frame(PbOut().msg(5, PbOut().msg(6, PbOut().int(1, 1).int(7, 3).int(8, 3).int(9, 1))).done()); n.frame(PbOut().msg(10, PbOut().msg(2, PbOut().data(2, h(1))).int(3, 1)).done()); n.frame(PbOut().int(7, nonce).done()); check(n.ready)
        fun admin(p: PbIn): PbIn { val m = p.msg(1)!!; check(m.msg(4)!!.int(1) == 6); return PbIn(m.msg(4)!!.data(2)!!) }
        // A change of the own node is one transaction and announces the restart; only the changed field differs.
        out.clear(); val lora = MtSettings.section(6)!!; val raw = n.configs[ME]!![6]!!; check(n.writeSection(ME, lora, MtSettings.write(raw, lora.fields.first { it.n == 8 }, "5")) == null); check(out.size == 3 && admin(out[0]).int(64) == 1 && admin(out[2]).int(65) == 1 && restarts == 1)
        admin(out[1]).msg(34)!!.msg(6)!!.let { check(it.int(8) == 5 && it.int(7) == 3 && it.int(1) == 1) }; check(out.all { it.msg(1)!!.int(2) == ME && !it.msg(1)!!.flag(17) })
        // Another node: nothing is written before it has opened a session; then the key goes with every change, encrypted.
        out.clear(); check(n.writeSection(ANA, lora, raw) != null && out.isEmpty()); check(n.readSection(ANA, lora) == null); val ask = out.single().msg(1)!!; check(ask.int(2) == ANA && ask.flag(17) && ask.msg(4)!!.flag(3)); val key = h(1, 2, 3, 4, 5, 6, 7, 8)
        n.frame(rx(ANA, 6, PbOut().msg(6, PbOut().msg(6, PbOut().int(7, 3).int(8, 3))).data(101, key).done(), 1, ask.int(6))); check(n.configs[ANA]!![6]!!.let { PbIn(it).int(7) } == 3); out.clear(); check(n.writeSection(ANA, lora, raw) == null && out.isNotEmpty()); check(out.all { admin(it).data(101).contentEquals(key) && it.msg(1)!!.flag(17) })
        // An administration answer nobody asked for is not taken.
        n.frame(rx(ANA, 6, PbOut().msg(6, PbOut().msg(6, PbOut().int(7, 1))).done(), 2, 12345)); check(PbIn(n.configs[ANA]!![6]!!).int(7) == 3)
        // Channels: added only when missing, never over the main one.
        val ch = PbOut().data(2, ByteArray(16) { 3 }).data(3, "Test".toByteArray()).done(); val link = MtLink.Channels(listOf(ch), null, true); out.clear(); check(n.useChannels(link, false) == null && n.channels[1]!!.name == "Test" && n.channels[0] != null); check(n.useChannels(link, false) != null); check(n.writeChannels(ME, mapOf(0 to null)) != null)
        val edited = n.channelRaw(n.channels[1]!!.raw, "Nou", ByteArray(32), 13, true, true, false); check(n.writeChannels(ME, mapOf(1 to edited)) == null); n.channels[1]!!.let { check(it.name == "Nou" && it.precision == 13 && it.muted && it.uplink && !it.downlink && it.keyBytes == 32) }; check(n.writeChannels(ME, mapOf(1 to null)) == null && 1 !in n.channels); fails("long channel name") { n.channelRaw(ByteArray(0), "douăsprezece", ByteArray(1), 0, false, false, false) }
        // Route: numbers of the nodes on the way and the signal of each step.
        out.clear(); val ana = n.peers[ANA]!!; check(n.askRoute(ana) == null); val q = out.single().msg(1)!!; n.frame(rx(ANA, 70, PbOut().data(1, le(5)).data(2, PbOut().int(1, 24).int(1, -8).done().let { h(24) + PbOut().int(1, -8).done().drop(1).toByteArray() }).data(3, le(5)).data(4, h(20, 12)).done(), 3, q.int(6))); val route = n.routes[ANA]!!; same("there", listOf(ME, 5, ANA), route.there.map { it.first }); same("snr", 6f, route.there[1].second!!); same("last snr", -2f, route.there[2].second!!)
        // Reaction and reply point to the message.
        n.frame(rx(ANA, 1, "Salut".toByteArray(), 50)); val m = n.chats["n:$ANA"]!!.single(); out.clear(); n.react("n:$ANA", m, "👍"); PbIn(out.single().data(1)!!).msg(4)!!.let { check(it.int(7) == 50 && it.int(8) != 0 && it.text(2) == "👍") }; out.clear(); n.say("n:$ANA", "Da", 50); check(PbIn(out.single().data(1)!!).msg(4)!!.int(7) == 50); n.frame(rx(ANA, 1, "❤️".toByteArray(), 51, extra = { fixed(7, 50); fixed(8, 1) })); check(n.chats["n:$ANA"]!!.size == 2 && "❤️" in m.marks)
        // A point on the map, then its removal.
        out.clear(); check(n.place(n.channels[0]!!, "Punct", "aici", 45.5, 25.5, 1) == null); val p = n.points.values.single(); check(p.name == "Punct" && Math.abs(p.lat - 45.5) < 1e-6); check(n.removePoint(n.channels[0]!!, p) == null && n.points.isEmpty()); check(n.place(n.channels[0]!!, "", "", 0.0, 0.0, 1) != null)
        val rnd = java.util.Random(9); repeat(3000) { val b = ByteArray(rnd.nextInt(80)).also(rnd::nextBytes); n.frame(rx(ANA, listOf(3, 4, 6, 8, 65, 67, 70, 71).random(), b, 1000 + it)) } }

    private val key = "22".repeat(32)
    private fun contact(type: Int, len: Int, path: ByteArray = ByteArray(0), code: Int = 3) = h(code) + MeshFrames.bytes(key) + h(type, 0, len) + path.copyOf(64) + "Test Unu".toByteArray().copyOf(32) + le(1000) + le(45_000_000) + le(25_000_000) + le(0)
    private fun meshcore() {
        same("typed path", listOf(0x42, 0x11, 0x22, 0x33, 0x44), MeshMore.typed("1122, 3344").let { (n, b) -> listOf(n) + b.map { it.toInt() } }); same("direct", 0, MeshMore.typed(" ").first); fails("mixed sizes") { MeshMore.typed("11,2233") }; fails("odd") { MeshMore.typed("123") }; same("names", listOf("1122", "3344"), MeshMore.path(0x42, h(0x11, 0x22, 0x33, 0x44)))
        val raw = contact(2, 255); val e = MeshMore.update(raw, favorite = true, path = 1 to h(0xab), name = "Nou"); check(e.size == 144 && e[0].toInt() == 9 && e[34].toInt() == 1 && e[35].toInt() == 1 && MeshCoreProtocol.str(e, 100, 132) == "Nou" && e.drop(136) == raw.copyOf(144).drop(136)); fails("long name") { MeshMore.update(raw, name = "x".repeat(32)) }
        same("trace", listOf(36) + List(8) { 0 } + listOf(0, 1, 2, 0x22, 2, 1), MeshMore.trace(0, 2, h(1, 2), key).map { it.toInt() }); fails("long password") { MeshMore.login(key, "x".repeat(16)) }; fails("pin") { MeshMore.pin(12345) }; same("region", 48, MeshMore.defaultRegion("RO").size); same("region name", "#ro", MeshMore.region(" #RO ")); fails("region") { MeshMore.region("a b") }; same("others", listOf(38, 1, 0b100100, 1, 2), MeshMore.others(true, 0, 1, 2, 1, 2).map { it.toInt() })

        same("spans", listOf("59 s", "2 min", "24 h 0 min", "3 zile 2 h"), listOf(59L, 125L, 86_400L, 266_400L).map(MeshMore::span))
        var t = 1_800_000_000_000L; val sent = ArrayList<ByteArray>(); val said = ArrayList<String>(); val log = ArrayList<String>(); val n = MeshNode({ t }, { sent += it }, {}); n.notice = { said += it }; n.contacts[key] = MeshCoreProtocol.contact(contact(2, 1, h(0xab)))!!; n.raw[key] = contact(2, 1, h(0xab)); val c = n.contacts[key]!!
        fun reply(b: ByteArray) { n.frame(b) }
        fun ok(tag: Int): ByteArray { return h(6, 0) + le(tag) + le(4000) }
        val six = MeshFrames.bytes(key.take(12))
        n.login(c, "parola1"); same("login", 26, sent.last()[0].toInt()); reply(ok(7)); check(n.waiting(key) == listOf("Autentificare")); reply(h(0x86, 0) + six); check(!n.far(key).open && "Parola" in n.far(key).note); n.login(c, "parola2"); reply(ok(8)); reply(h(0x85, 1) + six + le(8) + h(3, 1)); check(n.far(key).admin && n.waiting(key).isEmpty())
        // State of a repeater, laid out by hand after RepeaterStats.
        val st = h(0x04, 0x10) + h(2, 0) + h(0x92, 0xff) + h(0xb0, 0xff) + le(100) + le(50) + le(360) + le(3600) + le(1) + le(2) + le(3) + le(4) + h(0, 0) + h(0xf6, 0xff) + h(1, 0, 2, 0) + le(60) + le(9); n.askStatus(c); reply(ok(9)); reply(h(0x87, 0) + six + st); n.far(key).status!!.let { check(it.batteryMv == 4100 && it.noise == -110 && it.rssi == -80 && it.snr == -2.5 && it.upSeconds == 3600L && it.rest["Pachete stricate"] == "9" && it.rest["Timp de recepție"] == "1 min") }
        // Answers are matched by their number, not by their order.
        n.askNear(c); reply(ok(20)); n.askOwner(c); reply(ok(21)); reply(h(0x8c, 0) + le(21) + "Proprietar".toByteArray()); reply(h(0x8c, 0) + le(20) + h(5, 0, 1, 0) + h(1, 2, 3, 4, 5, 6) + le(30) + h(0xf0)); n.far(key).let { check(it.owner == "Proprietar" && it.nearTotal == 5 && it.near.single().let { x -> x.ago == 30L && x.snr == -4.0 }) }; reply(h(0x8c, 0) + le(99) + ByteArray(20)); n.askPeople(c); reply(ok(22)); reply(h(0x8c, 0) + le(22) + h(1, 2, 3, 4, 5, 6, 3)); same("access", listOf("010203040506" to 3), n.far(key).people)
        n.askTrace(c); val tag = MeshCoreProtocol.i32(sent.last(), 1); reply(ok(tag)); reply(h(0x89, 0, 3, 0) + le(tag) + le(0) + h(0xab, 0x22, 0xab) + h(40, 20, 0xfc, 8)); n.far(key).trace!!.let { same("trace snr", listOf(10.0, 5.0, -1.0), it.hops.map { x -> x.second }); same("trace last", 2.0, it.last) }
        n.askWays(c); reply(ok(30)); reply(h(0x8d, 0) + six + h(1, 0xab, 0)); n.far(key).ways!!.let { check(it.out == listOf("ab") && it.back.isEmpty()) }
        // The console answers do not become messages; a password never reaches the console text.
        n.askSetting(c, "name"); reply(ok(31)); n.sync(); reply(h(16, 12, 0, 0) + six + h(255, 1) + le(1) + "> Releu".toByteArray()); reply(h(10)); check(n.far(key).values["name"] == "Releu" && n.chats.isEmpty()) { "${n.far(key).values} ${n.chats.keys}" }; n.command(c, "password secret1", true); check(n.far(key).console.none { "secret1" in it })
        reply(ok(32)); n.lookAround(); val near = MeshCoreProtocol.i32(sent.last(), 3); reply(h(0)); reply(h(0x8e, 12, 0xa0, 0, 0x92, 20) + le(near) + MeshFrames.bytes(key)); reply(h(0x8e, 12, 0xa0, 0, 0x92, 20) + le(near + 1) + MeshFrames.bytes("33".repeat(32))); check(n.near.values.single().let { it.type == 2 && it.here == 3.0 && it.there == 5.0 && it.rssi == -96 })
        // No answer is said plainly.
        n.askStatus(c); reply(ok(40)); t += 60_000; n.tick(); check(n.waiting(key).isEmpty() && said.any { "niciun răspuns" in it }); check((n.log + log).none { "Test Unu" in it || key.take(12) in it || "parola" in it }) { "private data in the log" }
        val rnd = java.util.Random(3); repeat(4000) { runCatching { reply(ByteArray(1 + rnd.nextInt(90)).also(rnd::nextBytes).also { b -> b[0] = listOf(0x85, 0x86, 0x87, 0x89, 0x8c, 0x8d, 0x8e, 24, 21).random().toByte() }) }.onFailure { x -> throw IllegalStateException("damaged answer: $x", x) } } }

    /** A cable with a node that ignores the first question, like a board that is still starting. */
    private class Wire(val kind: MeshKind?, val clock: LongArray) : CompanionWire { var asked = 0; val q = ArrayDeque<ByteArray>()
        override fun read(): ByteArray { clock[0] += 200; return q.removeFirstOrNull() ?: "boot…\n".toByteArray() }; override fun close() {}
        override fun write(b: ByteArray) { val tastic = b.size > 2 && b[0] == 0x94.toByte(); val core = b[0] == '<'.code.toByte(); if (kind == MeshKind.CORE && core && asked++ > 0) q += h(0x3e, 80, 0) + h(13, 3) + ByteArray(78); if (kind == MeshKind.TASTIC && tastic && asked++ > 0) q += MtFramer.frame(PbOut().msg(3, PbOut().int(1, 5)).done()) } }
    private fun together() {
        for (k in listOf(MeshKind.CORE, MeshKind.TASTIC, null)) { val clock = LongArray(1); same("probe", k, MeshProbe.which(Wire(k, clock), 14_000, { clock[0] })); check(clock[0] <= 14_400) }
        val t = 1_800_000_000_000L; val a = MeshNode({ t }, {}, {}); val b = MeshNode({ t }, {}, {}); for (x in listOf(a, b)) x.contacts[key] = MeshCoreProtocol.contact(contact(2, 1))!!; val m = MtNode({ t }, {}) {}; m.peer(ANA).also { it.name = "Test Doi"; it.heard = t }
        val seen = MeshAll.seen(listOf(0 to a, 1 to b), listOf(0 to m, 1 to m), t); check(seen.size == 2 && seen[0].kind == MeshKind.TASTIC && seen[1].relay && seen[1].place != null) { "${seen.map { it.name }}" }; check(MeshAll.talks(listOf(0 to a), listOf(0 to m)).isEmpty()) }
    private fun memory() {
        same("bands", listOf("433 MHz", "868 MHz", "915 MHz", "2,4 GHz", "144 MHz", ""), listOf(433.65, 869.618, 915.0, 2450.0, 144.8, 0.0).map(MeshBand::of))
        for ((region, want) in mapOf(2 to "433 MHz", 3 to "868 MHz", 13 to "2,4 GHz", 34 to "433 MHz", 27 to "144 MHz", 0 to "regiune nealeasă")) { val n = MtNode({ 1L }, {}) {}; n.frame(PbOut().msg(3, PbOut().int(1, ME)).done()); n.frame(PbOut().msg(5, PbOut().msg(6, PbOut().int(7, region))).done()); same("region $region", want, MeshBand.of(n)) }
        val m = MeshMemory(); fun k(kind: MeshKind, id: String, place: String, at: Long) = MeshKnown(kind, id, MeshBook.BLE, place, "Test $id", "433 MHz", at)
        val a = k(MeshKind.CORE, "a", "P1", 1); m.learn(a); m.learn(k(MeshKind.CORE, "b", "P2", 2)); m.learn(k(MeshKind.TASTIC, "a", "P3", 3)); same("nodes", 3, m.all.size)
        // A new address updates the node and keeps the choice of the owner; another node at an old address replaces it.
        m.auto(a, false); m.learn(k(MeshKind.CORE, "a", "P4", 4)); check(m.all.size == 3 && m.all.first().let { it.place == "P4" && !it.auto }); m.learn(k(MeshKind.TASTIC, "c", "P2", 5)); check(m.all.none { it.id == "b" })
        val copy = MeshMemory(); copy.load(m.save()); same("saved", m.all, copy.all); copy.load("damaged"); same("damaged list", m.all, copy.all); copy.forget(m.all[0]); same("forgotten", m.all.drop(1), copy.all); repeat(50) { m.learn(k(MeshKind.CORE, "n$it", "Q$it", 10L + it)) }; same("limit", 20, m.all.size) }

    @JvmStatic fun main(args: Array<String>) { settings(); meshtastic(); meshcore(); together(); memory(); println("Mesh: settings, administration, links, routes, rooms, repeaters, recognition, memory: OK") }
}
