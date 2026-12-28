package ro.radioiot.control

import java.nio.ByteBuffer
import java.nio.ByteOrder

object MeshNodeV36Test {
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    private fun le(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun h(vararg v: Int) = v.map { it.toByte() }.toByteArray()
    private val key = "ab".repeat(32)
    private fun self() = h(5, 1, 22, 22) + MeshFrames.bytes("11".repeat(32)) + le(0) + le(0) + h(0, 0, 0x15, 1) + le(869618) + le(62500) + h(8, 8) + "Nod".toByteArray()
    private fun contact(code: Int, path: Int) = h(code) + MeshFrames.bytes(key) + h(1, 0, path) + ByteArray(64) + "Ana".toByteArray().copyOf(32) + le(1000) + le(45_000_000) + le(25_000_000) + le(0)
    @JvmStatic fun main(args: Array<String>) {
        var t = 1_800_000_000_000L; val sent = ArrayList<ByteArray>(); val n = MeshNode({ t }, { sent += it }, {})
        n.begin(); same("one at a time", 1, sent.size); same("query first", 22, sent[0][0].toInt())
        n.frame(h(13, 14, 50, 2) + ByteArray(78)); same("then start", 1, sent.last()[0].toInt()); check(!n.ready)
        n.frame(self()); check(n.ready); val s = n.self!!
        same("frequency", 869618L, s.freqKhz); same("name", "Nod", s.name); same("bandwidth", 62500L, s.bandwidthHz); check(!s.placed)
        // clock, battery, two channels, contacts, messages, battery
        n.frame(h(9) + le((t / 1000).toInt() - 60)); same("clock", -60L, n.clockDrift)
        n.frame(h(12) + h(0x74, 0x0e)); same("battery", 3700, n.batteryMv); same("percent", 20, MeshFrames.battery(3700))
        same("channel 0", 31, sent.last()[0].toInt()); n.frame(h(18, 0) + "Public".toByteArray().copyOf(32) + ByteArray(16) { 1 }); n.frame(h(18, 1) + ByteArray(48)); same("named channels", 1, n.channels.size)
        same("contacts", 4, sent.last()[0].toInt()); n.frame(h(2) + le(1)); n.frame(contact(3, 0x42)); same("still waiting", 4, sent.last()[0].toInt()); n.frame(h(4) + le(0))
        same("path hash size is not a hop", 2, n.contacts[key]!!.hops)
        same("messages", 10, sent.last()[0].toInt()); n.frame(h(17, 20, 0, 0, 0, 1, 0) + le((t / 1000).toInt()) + "Ion: buna".toByteArray())
        val pub = n.chats["h:Public"]!!.single(); same("author", "Ion", pub.who); same("text", "buna", pub.text); same("snr", 5.0, pub.snr); same("unread", 1, n.unread["h:Public"])
        while (sent.last()[0].toInt() != 10) n.frame(h(12, 0, 0)); n.frame(h(10))
        // A room message carries the author's key before the text.
        same("room author", "abababab", MeshFrames.received(h(7) + MeshFrames.bytes("cd".repeat(6)) + h(255, 2) + le(1) + MeshFrames.bytes("ab".repeat(4)) + "x".toByteArray())!!.author)

        // Direct message: accepted, then confirmed or silent.
        val chat = n.chatId(key); same("title", "Ana", n.title(chat)); val before = sent.size
        same("empty", "Scrie un mesaj", n.say(chat, " ")); same("nothing sent", before, sent.size); same("ok", null, n.say(chat, "salut")); val m = n.chats[chat]!!.last()
        same("waiting", MeshMsg.WAITING, m.state); n.frame(h(6, 0) + h(1, 2, 3, 4) + le(5000)); same("sent", MeshMsg.SENT, m.state)
        n.frame(h(0x82, 9, 9, 9, 9) + le(1)); same("other ack", MeshMsg.SENT, m.state); t += 60_000; n.tick(); same("silent", MeshMsg.SILENT, m.state); n.frame(h(0x82, 1, 2, 3, 4) + le(1)); same("late ack", MeshMsg.DELIVERED, m.state)
        same("refused", null, n.say(chat, "a")); n.frame(h(1, 3)); same("failed", MeshMsg.FAILED, n.chats[chat]!!.last().state)
        check(n.say(chat, "x".repeat(161)) != null && n.say("h:Alt", "x") != null)
        // A command that gets no reply must not block the next one.
        var r: String? = "?"; n.change(MeshFrames.advert(true)) { r = it }; n.change(byteArrayOf(20)) {}; t += 9000; n.tick(); same("timeout", "Nodul nu a răspuns", r); same("continues", 20, sent.last()[0].toInt()); n.frame(h(12, 0, 0))

        // Position: exact bytes, and the other preferences of command 38 unchanged.
        same("lat/lon", "0e" + "40b2ae02" + "c0a3a801", MeshCoreProtocol.hex(MeshFrames.setPosition(45.003328, 27.829184)))
        same("share", listOf(38, 1, 0x15, 1, 0), MeshFrames.sharePosition(s, true).map { it.toInt() }); same("hide", 0, MeshFrames.sharePosition(s, false)[3].toInt()); same("flood", listOf(7, 1), MeshFrames.advert(true).map { it.toInt() })
        same("rounded", "Locația mea: 45.12,25.99", MeshPlace.text(45.12345, 25.98765, 2)); same("found", 45.12 to 25.99, MeshPlace.find("Locația mea: 45.12,25.99")); same("version", null, MeshPlace.find("v1.2,3"))
        // Documented key of the #test channel.
        same("hashtag", "9cd8fcf22a47333b591d96a2b848b73f", MeshCoreProtocol.hex(MeshFrames.hashtag(MeshFrames.topic("Test"))))
        check(runCatching { MeshFrames.setChannel(1, "x", ByteArray(16)) }.isFailure && MeshFrames.setChannel(1, "", ByteArray(16)).size == 50)
        check(runCatching { MeshFrames.radio(869618, 62500, 13, 8) }.isFailure && runCatching { MeshFrames.power(30, 22) }.isFailure)
        same("telemetry", listOf("Tensiune" to "3,7 V", "Temperatură" to "-1,5 °C", "Umiditate" to "50 %"), MeshFrames.telemetry(h(1, 116, 1, 0x72, 1, 103, 0xff, 0xf1, 1, 104, 100, 0, 0)))
        val copy = MeshNode({ t }, {}, {}); copy.restore(n.save()); same("restored", n.chats[chat]!!.size, copy.chats[chat]!!.size); same("order", n.chats.keys.toList(), copy.chats.keys.toList())
        println("MeshCore node, messages and position: OK")
    }
}
