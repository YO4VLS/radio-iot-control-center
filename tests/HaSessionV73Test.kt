package ro.radioiot.control

import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object HaSessionV73Test {
    @JvmStatic fun main(args: Array<String>) {
        val ui = Executors.newSingleThreadExecutor { Thread(it, "ui").apply { isDaemon = true } }; Sessions.post = { f -> ui.execute(f) }
        fun <T> on(f: () -> T): T = ui.submit(Callable { f() }).get()
        val site = HaSession.sites; fun until(what: String, ok: () -> Boolean) { repeat(600) { if (on(ok)) return; Thread.sleep(10) }; error("$what: ${on { site[0].status + " | " + site[1].status }}") }
        val server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1")); val routes = HashMap<String, (String, String) -> Pair<Int, String>>()
        val calls = java.util.Collections.synchronizedList(ArrayList<String>()); val hold = java.util.concurrent.atomic.AtomicReference<CountDownLatch?>()
        fun states(n: Int) = "[" + (1..n).joinToString(",") { """{"entity_id":"light.l$it","state":"off","attributes":{}}""" } + "," + """{"entity_id":"device_tracker.pc","state":"home","attributes":{"ip":"192.0.2.7","host_name":"pc-test"}}]"""
        fun serve(path: String, f: (String, String) -> Pair<Int, String>) { routes[path] = f }
        fun handle(x: java.net.Socket) = x.use { val input = x.getInputStream(); fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == 10) return b.toString().trim(); b.append(c.toChar()) } }
            val path = line().split(' ')[1]; var auth = ""; var size = 0; while (true) { val h = line(); if (h.isEmpty()) break; if (h.startsWith("Authorization:", true)) auth = h.substringAfter("Bearer "); if (h.startsWith("Content-Length:", true)) size = h.substringAfter(':').trim().toInt() }
            val body = ByteArray(size); var n = 0; while (n < size) { val k = input.read(body, n, size - n); if (k < 0) break; n += k }
            calls += "$path $auth"; val (code, text) = routes[path]?.invoke(auth, String(body)) ?: (404 to ""); x.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Length: ${text.toByteArray().size}\r\nConnection: close\r\n\r\n$text".toByteArray()); flush() } }
        serve("/api/states") { auth, _ -> hold.get()?.await(5, TimeUnit.SECONDS); if (auth in setOf("manual", "nou")) 200 to states(2) else 401 to "" }
        serve("/auth/token") { _, body -> if ("refresh_token=r1" in body) 200 to """{"access_token":"nou","expires_in":1800,"token_type":"Bearer"}""" else 400 to "" }
        val sent = ArrayList<JSONObject>(); serve("/api/services/light/turn_on") { auth, body -> if (auth == "manual") { synchronized(sent) { sent += JSONObject(body) }; 200 to "[]" } else 401 to "" }
        thread(isDaemon = true) { runCatching { while (true) { val x = server.accept(); thread(isDaemon = true) { runCatching { handle(x) } } } } }; val base = "http://127.0.0.1:${server.localPort}"; val got = ArrayList<Int>(); on { HaSession.received = { i, _ -> got += i } }

        // Nobody signed in: nothing is asked.
        check(!on { HaSession.read(0, base) } && on { HaSession.readAll { base } } == 0 && calls.isEmpty())
        on { HaSession.token(0, "manual"); check(HaSession.read(0, base)) }; until("Reading") { site[0].data?.length() == 3 }; check(on { got == listOf(0) && site[0].checkedAt > 0 && site[1].data == null })
        check(on { HaSession.inventory() }.single().let { it.ip == "192.0.2.7" && it.hostName == "pc-test" })
        // The address is allowed only while it is the one signed in by OAuth; a refused access is renewed once.
        on { site[1].session = HaOAuth.Session(base, "vechi", "r1", System.currentTimeMillis() + 600000) }; check(!on { HaSession.read(1, "http://127.0.0.1:1") })
        on { HaSession.read(1, base) }; until("Renewed session") { site[1].data != null }; check(on { site[1].session?.access == "nou" && site[1].session?.refresh == "r1" }); check(calls.takeLast(3) == listOf("/api/states vechi", "/auth/token ", "/api/states nou")) { "$calls" }
        // The same address in two places is not merged.
        check(on { HaSession.inventory() }.isEmpty())
        // A late answer after a sign-out is dropped, token included.
        val gate = CountDownLatch(1); hold.set(gate); on { HaSession.read(1, base); HaSession.signOut(1) }; gate.countDown(); hold.set(null); Thread.sleep(300); check(on { site[1].data == null && site[1].session == null && site[1].status == "Neverificat" && site[1].checkedAt == 0L })
        // Commands: only allowed kinds; the states are read again.
        check(on { runCatching { HaSession.switch(0, base, "lock.usa", true) {} }.isFailure && runCatching { HaSession.switch(0, base, "light.a/../x", true) {} }.isFailure && runCatching { HaSession.switch(1, base, "light.l1", true) {} }.isFailure })
        val answers = ArrayList<Boolean>(); on { got.clear(); HaSession.switch(0, base, "light.l1", true) { answers += it } }; until("Command") { answers == listOf(true) && got == listOf(0) }; check(synchronized(sent) { sent.single().getString("entity_id") } == "light.l1")
        // Another address forgets the token; a wrong token is an error, not old data.
        on { HaSession.address(0) }; check(on { site[0].token.isEmpty() && site[0].data == null && !HaSession.read(0, base) })
        on { HaSession.token(0, "gresit"); HaSession.read(0, base) }; until("Refused token") { site[0].status.startsWith("Citirea a eșuat") }; check(on { site[0].data == null && site[0].checkedAt > 0 })
        on { HaSession.clear() }; server.close(); check(on { site.none { it.token.isNotEmpty() || it.session != null } }); println("PASS: home assistant session")
    }
}
