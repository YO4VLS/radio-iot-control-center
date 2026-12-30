package ro.radioiot.control

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.concurrent.thread

object SessionsV73Test {
    @JvmStatic fun main(args: Array<String>) {
        val ui = Executors.newSingleThreadExecutor { Thread(it, "ui").apply { isDaemon = true } }; Sessions.post = { f -> ui.execute(f) }; Sessions.note = { _, _ -> }
        fun <T> on(f: () -> T): T = ui.submit(Callable { f() }).get()
        fun until(what: String, ok: () -> Boolean) { repeat(500) { if (on(ok)) return; Thread.sleep(10) }; error("$what: ${on { TcpSession.status + " | " + MqttSession.state }}") }
        fun server() = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        fun ids() = LinkBook.rows(emptyList()).joinToString(",") { it.link.id + if (it.on) "+" else "-" }
        val log = SessionLog(5); log.add("abcd"); log.add("efg"); check("$log" == "cdefg")

        // The console goes on without its page, and what came meanwhile is in the log.
        val tcp = server(); thread(isDaemon = true) { while (true) { val s = tcp.accept(); thread(isDaemon = true) { val r = s.getInputStream().bufferedReader(); while (true) { val l = r.readLine() ?: break; s.getOutputStream().write("eco $l\n".toByteArray()) } } } }
        var seen = 0; on { TcpSession.changed = { seen++ }; TcpSession.connect("127.0.0.1", tcp.localPort) }; until("TCP") { TcpSession.connected && TcpSession.status.startsWith("Conectat la") }
        on { TcpSession.changed = null; TcpSession.send("unu", "\n") }; until("Echo without a page") { "eco unu" in TcpSession.log.toString() }; check(seen > 0 && on(::ids) == "tcp+")
        // Stopped and opened again from the list; an ended socket does not disturb the new one.
        on { LinkBook.stop(emptyList(), LinkBook.rows(emptyList())[0].link) }; check(on(::ids) == "tcp-" && on { TcpSession.status } == "Neconectat")
        on { LinkBook.again(emptyList(), LinkBook.rows(emptyList())[0].link) }; until("TCP again") { TcpSession.connected && TcpSession.status.startsWith("Conectat la") }; Thread.sleep(100); check(on { TcpSession.live })
        check(on { runCatching { TcpSession.connect("", 1) }.isFailure && TcpSession.live }) { "A wrong address closed the connection" }

        // The broker: messages reach their readers with the page closed.
        val mq = server(); thread(isDaemon = true) { val s = mq.accept(); val i = s.getInputStream(); val o = s.getOutputStream(); fun send(h: Int, b: ByteArray) { o.write(MqttWire.packet(h, b)); o.flush() }
            MqttWire.read(i); send(0x20, byteArrayOf(0, 0)); val sub = MqttWire.read(i); send(0x90, sub.second.copyOfRange(0, 2) + 0.toByte()); send(0x30, MqttWire.utf("meshcore/x") + "salut".toByteArray()); runCatching { while (i.read() >= 0) Unit } }
        val got = ArrayList<String>(); on { MqttSession.received = { t, m -> got += "$t=$m" }; MqttSession.connect(MqttSession.Broker("127.0.0.1", mq.localPort, false, "", "", false)) }; until("MQTT") { MqttSession.state.startsWith("Conectat MQTT") }
        on { MqttSession.subscribe("meshcore/#", 0) }; until("MQTT message") { got == listOf("meshcore/x=salut") }; check(on { MqttSession.meshcoreAt > 0 && "salut" in MqttSession.log.toString() && MqttSession.live })
        check(on(::ids) == "tcp+,mqtt+"); on { MqttSession.disconnect() }; check(on(::ids) == "tcp+,mqtt-" && on { MqttSession.state } == "Deconectat"); on { MqttSession.publish("a", "b", 0) }; until("Refused publish") { MqttSession.state == "Neconectat" }
        on { Sessions.closeAll(); LinkBook.clear() }; check(!on { TcpSession.live || MqttSession.live }); println("PASS: sessions")
    }
}
