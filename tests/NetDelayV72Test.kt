package ro.radioiot.control

import java.net.*

object NetDelayV72Test {
    @JvmStatic fun main(args: Array<String>) {
        NetDelay.clear(); check(NetDelay.rows(0).isEmpty())
        // Real sockets on this computer: opened, refused, stopped by the owner, unknown name.
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { srv -> val host = srv.inetAddress.hostAddress!!
            repeat(3) { Socket().use { s -> NetDelay.connect(s, "A", host, srv.localPort, 2000); check(s.isConnected) } }
            val r = NetDelay.rows(0).single(); check(r.opened == 3 && r.failed == 0 && r.median!! in 0.0..1500.0 && "mediană din 3" in r.text()) { r.text() }
            val p = NetDelay.probe(host, srv.localPort, 4, 1); check(p.good.size == 4 && p.jitter != null && "4 din 4" in p.text()) { p.text() }
            check(NetDelay.probe(host, srv.localPort, 4, 1) { false }.ms.isEmpty()) }
        val shut = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).let { val n = it.localPort; it.close(); n }
        repeat(3) { check(runCatching { NetDelay.connect(Socket(), "B", "127.0.0.1", shut, 1000) }.exceptionOrNull() is ConnectException) }
        check(runCatching { NetDelay.connect(Socket().apply { close() }, "C", "127.0.0.1", shut, 1000) }.isFailure)
        val rows = NetDelay.rows(0); check(rows.map { it.name } == listOf("A", "B") && rows[1].failed == 3 && rows[1].last == null) { "${rows.map { it.name }}" }
        check(NetDelay.advice(rows).single().title.startsWith("B: 3")); check(NetDelay.probe("127.0.0.1", shut, 8, 1).let { it.ms.size == 3 && it.good.isEmpty() && "din 3" in it.text() })

        // Slow answers, the reply of the protocol and the pauses of a stream, which are forgotten after a minute.
        NetDelay.clear(); listOf(320.0, 400.0, 350.0).forEach { NetDelay.opened("D", it) }; NetDelay.reply("D", 42.0); NetDelay.pause("D", 700.0, 1000); NetDelay.pause("D", 20.0, 1500); NetDelay.pause("D", -5.0, 5000)
        val d = NetDelay.rows(6000).single(); check(d.median == 350.0 && d.reply == 42.0 && d.pause == 700.0); check(NetDelay.advice(listOf(d)).size == 2); check(NetDelay.rows(64_000).single().pause == 0.0)
        // A good attempt after failures ends the warning; only the last twenty are kept.
        repeat(4) { NetDelay.opened("E", null) }; NetDelay.opened("E", 5.0); check(NetDelay.advice(NetDelay.rows(0).filter { it.name == "E" }).isEmpty()); repeat(30) { NetDelay.opened("E", 1.0) }; check(NetDelay.rows(0).last().let { it.opened == 20 && it.failed == 0 })
        check(NetDelay.ms(3.14159) == "3,1 ms" && NetDelay.ms(120.4) == "120 ms"); NetDelay.clear()
        println("PASS: TCP times")
    }
}
