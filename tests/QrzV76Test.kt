package ro.radioiot.control

import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder

object QrzV76Test {
    private fun same(a: Any?, b: Any?) = check(a == b) { "$a != $b" }
    private class Kept : Qrz.Memory { override var user = ""; override var password = ""; override var session = ""; override var until = ""; override var refused = false }
    private fun xml(session: String, call: String = "") = "<?xml version=\"1.0\" encoding=\"utf-8\" ?>\n<QRZDatabase version=\"1.34\" xmlns=\"http://xmldata.qrz.com\">\n$call<Session>$session</Session>\n</QRZDatabase>"
    private const val CARD = "<Callsign><call>N0CALL</call><fname>Ana &amp; Dan</fname><name>Test</name><addr1>Strada 1</addr1><addr2>Orașul</addr2><state>CT</state><country>Testland</country><lat>44.5</lat><lon>28.5</lon><grid>KN44fm</grid><geoloc>user</geoloc><class>1</class><lotw>1</lotw><eqsl>0</eqsl><mqsl>1</mqsl></Callsign>"
    /** A service that knows one account and forgets its sessions on demand. */
    private class Service { var valid = ""; var n = 0; val asked = ArrayList<Map<String, String>>(); var down = false; var free = true; val logins get() = asked.count { "username" in it }
        fun answer(f: Map<String, String>): String { asked += f; val end = if (free) "<SubExp>non-subscriber</SubExp>" else "<SubExp>Thu Dec 30 00:00:00 2027</SubExp>"
            if (down) return xml("<Error>Connection refused</Error>")
            if ("username" in f) return if (f["username"] == "n0call" && f["password"] == "p&=ă c") { valid = "key${++n}"; xml("<Key>$valid</Key><Count>1</Count>$end") } else xml("<Error>Username/password incorrect</Error>")
            if (f["s"] != valid) return xml("<Error>Session Timeout</Error>")
            return if (f["callsign"] == "N0CALL") xml("<Key>$valid</Key>$end", CARD) else xml("<Key>$valid</Key><Error>Not found: ${f["callsign"]}</Error>$end") } }
    private inline fun trouble(f: () -> Unit): Qrz.Trouble = try { f(); error("nothing thrown") } catch (e: Qrz.Trouble) { e }

    private fun session() { val s = Service(); val m = Kept(); val c = Qrz.Client(m, s::answer)
        check(trouble { c.lookup("N0CALL") }.login); same(s.asked.size, 0)
        check(trouble { c.connect("n0call", "wrong") }.login); same(m.user + m.password + m.session, ""); check(trouble { c.connect(" ", "x") }.login); same(s.logins, 1)
        same(c.connect(" n0call ", "p&=ă c").key, "key1"); same(listOf(m.user, m.session, Qrz.free(m.until)), listOf("n0call", "key1", true))
        val p = c.lookup("n0call-9")!!; same(listOf(p.name, p.place, p.country, p.grid, p.lat, p.lon, p.confirms), listOf("Ana & Dan Test", "Orașul, CT", "Testland", "KN44fm", 44.5, 28.5, "LoTW, poștă")); same(s.logins, 2)
        same(c.lookup("YO0XX"), null); same(c.lookup("F/N0CALL/P")?.call, "N0CALL"); same(s.logins, 2)
        // A lost session is renewed once, without asking the owner.
        s.valid = "other"; same(c.lookup("N0CALL")?.call, "N0CALL"); same(s.logins, 3); same(m.session, "key2"); m.session = ""; same(c.lookup("N0CALL")?.call, "N0CALL"); same(s.logins, 4)
        // The service is closed: nothing is forgotten and the account is not blamed.
        s.down = true; check(!trouble { c.lookup("N0CALL") }.login); check(!m.refused && m.user == "n0call"); s.down = false; s.free = false; same(c.lookup("N0CALL")?.call, "N0CALL"); check(!Qrz.free(m.until))
        // The password was changed on the site: one try, then silence until the owner writes it again.
        m.password = "old"; s.valid = "x"; val before = s.logins; check(trouble { c.lookup("N0CALL") }.login); same(s.logins, before + 1); val all = s.asked.size; repeat(3) { check(trouble { c.lookup("N0CALL") }.login) }; same(s.asked.size, all); c.connect("n0call", "p&=ă c"); check(!m.refused && c.lookup("N0CALL") != null)
        // An unknown callsign without a repeated key is not a lost session.
        var sent = 0; val k = Kept().apply { user = "n0call"; password = "x"; session = "k" }; same(Qrz.Client(k) { sent++; xml("<Error>Not found: YO0XX</Error>") }.lookup("YO0XX"), null); same(listOf(sent, k.session), listOf(1, "k"))
        check(s.asked.none { "password" in it && "callsign" in it }) { "the password goes only with the login" } }
    private fun parser() { check(runCatching { Qrz.parse("<!DOCTYPE a [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><a>&x;</a>") }.isFailure); trouble { Qrz.parse("<html><body>x</body></html>") }; check(runCatching { Qrz.parse("not xml") }.isFailure)
        val r = Qrz.parse(xml("<Key>k</Key>", "<Callsign><call>N0CALL</call><lat>0</lat><lon>0</lon><geoloc>dxcc</geoloc></Callsign>")).person!!; same(listOf(r.lat, r.lon, r.name), listOf(null, null, "")); for (x in listOf("", "A&B", "N0 CALL")) check(runCatching { Qrz.base(x) }.isFailure) { x }; same(Qrz.base("yo4vls/p"), "YO4VLS"); same(CallNet.why(Qrz.Trouble("text")), "text") }
    /** A real connection on this computer: the password is in the body, and a redirect is not followed with it. */
    private fun http() {
        val seen = java.util.Collections.synchronizedList(ArrayList<String>()); val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        Thread { runCatching { while (true) server.accept().use { x ->
            val input = x.getInputStream(); val head = StringBuilder(); while (!head.endsWith("\r\n\r\n")) { val b = input.read(); if (b < 0) break; head.append(b.toChar()) }
            val size = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0; val body = ByteArray(size); java.io.DataInputStream(input).readFully(body)
            val line = head.toString().substringBefore("\r\n"); seen += line + " " + String(body); val text = "ok ă".toByteArray()
            x.getOutputStream().apply { write((if ("/move" in line) "HTTP/1.1 307 Moved\r\nLocation: /xml/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" else "HTTP/1.1 200 OK\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n").toByteArray()); if ("/move" !in line) write(text); flush() } } } }.apply { isDaemon = true; start() }
        try {
            val u = "http://127.0.0.1:${server.localPort}"; same(Qrz.post("$u/xml/", mapOf("username" to "n0call", "password" to "p&=ă c"), "1"), "ok ă"); same(seen.size, 1)
            check(seen[0].startsWith("POST /xml/ HTTP")) { "password in the address" }; same(URLDecoder.decode(seen[0].substringAfter("password="), "UTF-8"), "p&=ă c")
            same((runCatching { Qrz.post("$u/move", mapOf("password" to "x"), "1") }.exceptionOrNull() as? CallNet.Refused)?.code, 307); same(seen.size, 2)
        } finally { server.close() }
        check(Qrz.URL_XML.startsWith("https://"))
    }
    @JvmStatic fun main(args: Array<String>) { parser(); session(); http() }
}
