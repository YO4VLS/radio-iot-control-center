package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** The callsign service of QRZ.com. The name and the password go only to it, in the body of an encrypted request, never in an address. */
object Qrz {
    const val URL_XML = "https://xmldata.qrz.com/xml/current/"
    class Trouble(m: String, val login: Boolean = false) : Exception(m)
    class Person(val call: String, val name: String, val place: String, val country: String, val grid: String, val lat: Double?, val lon: Double?, val level: String, val manager: String, val confirms: String)
    /** [key] is missing when the session is no longer valid. */
    class Reply(val key: String, val error: String, val until: String, val person: Person?)

    fun parse(xml: String): Reply { require("<!DOCTYPE" !in xml && "<!ENTITY" !in xml) { "răspuns neașteptat" }
        val d = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(org.xml.sax.InputSource(java.io.StringReader(xml)))
        fun part(n: String): Map<String, String>? { val l = d.getElementsByTagName("*"); for (i in 0 until l.length) { val e = l.item(i); if (e.nodeName.substringAfter(':') != n) continue; val m = HashMap<String, String>(); val c = e.childNodes; for (k in 0 until c.length) if (c.item(k).nodeType == org.w3c.dom.Node.ELEMENT_NODE) m[c.item(k).nodeName.substringAfter(':')] = c.item(k).textContent.trim().take(200); return m }; return null }
        val s = part("Session") ?: throw Trouble("QRZ.com a trimis un răspuns neașteptat."); val p = part("Callsign")?.let { c ->
            fun w(k: String) = c[k].orEmpty()
            fun n(k: String, r: Double) = c[k]?.toDoubleOrNull()?.takeIf { it.isFinite() && it in -r..r }
            // The position is only useful when it was given by the operator or found from the address, not guessed from the country.
            val sure = w("geoloc") !in setOf("dxcc", "none"); Person(w("call"), w("name_fmt").ifBlank { listOf(w("fname"), w("name")).filter { it.isNotBlank() }.joinToString(" ") }, listOf(w("addr2"), w("state")).filter { it.isNotBlank() }.joinToString(", "), w("country").ifBlank { w("land") }, w("grid"), if (sure) n("lat", 90.0) else null, if (sure) n("lon", 180.0) else null, w("class"), w("qslmgr"), listOf("lotw" to "LoTW", "eqsl" to "eQSL", "mqsl" to "poștă").filter { w(it.first) == "1" }.joinToString(", ") { it.second }) }
        return Reply(s["Key"].orEmpty(), s["Error"].orEmpty(), s["SubExp"].orEmpty(), p) }
    fun free(until: String) = until.isBlank() || "non" in until.lowercase(Locale.ROOT)
    /** QRZ does not know calls with a country or /P, so only the callsign itself is asked. */
    fun base(call: String): String { val p = call.trim().uppercase(Locale.ROOT).substringBefore('-').split('/'); val b = p.filter(CallLookup::looksLike).maxByOrNull { it.length } ?: p.maxByOrNull { it.length }!!; require(b.matches(Regex("[A-Z0-9]{3,12}"))) { "Indicativ invalid" }; return b }

    fun post(url: String, form: Map<String, String>, version: String, limit: Int = 200_000): String { val c = URL(url).openConnection() as HttpURLConnection
        try { c.requestMethod = "POST"; c.connectTimeout = 10_000; c.readTimeout = 15_000; c.instanceFollowRedirects = false; c.useCaches = false; c.doOutput = true; c.setRequestProperty("User-Agent", "RadioIoTControlCenter/$version"); c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { o -> o.write(form.entries.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }.toByteArray()) }; val code = c.responseCode; if (code != 200) throw CallNet.Refused(code, "răspuns $code")
            val out = java.io.ByteArrayOutputStream(); c.inputStream.use { i -> val b = ByteArray(8192); while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); require(out.size() <= limit) { "răspuns prea mare" } } }; return out.toString("UTF-8")
        } finally { c.disconnect() } }

    /** What is kept between two searches. */
    interface Memory { var user: String; var password: String; var session: String; var until: String; /** The account was refused; it is not tried again by itself, so that it does not get locked. */ var refused: Boolean }

    /** Logs in when needed and only then: once for a lost session, never again after a refused password. */
    class Client(private val m: Memory, private val send: (Map<String, String>) -> String) {
        /** Checks an account and keeps it only if it is accepted. */
        fun connect(user: String, password: String): Reply { if (user.isBlank() || password.isEmpty()) throw Trouble("Scrie numele și parola contului QRZ.com.", true); val r = login(user.trim(), password); m.user = user.trim(); m.password = password; keep(r); return r }
        private fun keep(r: Reply) { m.session = r.key; m.until = r.until; m.refused = false }
        private fun login(user: String, password: String): Reply { val r = parse(send(mapOf("username" to user, "password" to password, "agent" to "RadioIoT"))); if (r.key.isNotEmpty()) return r
            val e = r.error.lowercase(Locale.ROOT); if ("password" in e || "username" in e) throw Trouble("QRZ.com nu acceptă numele sau parola.", true); throw Trouble("QRZ.com a refuzat conectarea" + if (r.error.isBlank()) "." else ": ${r.error}") }
        fun lookup(call: String): Person? { if (m.user.isBlank()) throw Trouble("Nu ai pus un cont QRZ.com.", true); if (m.refused) throw Trouble("QRZ.com nu a acceptat contul păstrat. Pune din nou parola.", true); val b = base(call)
            fun again() { try { keep(login(m.user, m.password)) } catch (e: Trouble) { if (e.login) { m.refused = true; m.session = "" }; throw e } }
            var fresh = false; if (m.session.isEmpty()) { again(); fresh = true }; var r = ask(b); if (r.key.isEmpty() && !fresh && !unknown(r)) { again(); r = ask(b) }
            // An unknown callsign is an answer, even when the key is not repeated with it.
            if (unknown(r)) { if (r.key.isNotEmpty()) m.session = r.key; return null }
            if (r.key.isEmpty()) { m.session = ""; throw Trouble("QRZ.com a refuzat căutarea" + if (r.error.isBlank()) "." else ": ${r.error}") }
            m.session = r.key; if (r.until.isNotEmpty()) m.until = r.until
            if (r.person == null && r.error.isNotBlank()) throw Trouble("QRZ.com: ${r.error}"); return r.person }
        private fun unknown(r: Reply) = r.person == null && r.error.startsWith("Not found", true)
        private fun ask(call: String) = parse(send(mapOf("s" to m.session, "callsign" to call))) }
}

/** The account, encrypted on this phone. */
class QrzAccount(c: Context) : Qrz.Memory {
    private val safe = SafeStore(c, "call-keys", "call-keys-v1"); private val version = appVersion(c)
    private fun put(id: String, s: String) { if (s.isEmpty()) safe.remove(id) else check(safe.store(id, s)) { "Contul nu a putut fi păstrat criptat" } }
    override var user get() = safe.load("qrz-user").orEmpty(); set(v) = put("qrz-user", v)
    override var password get() = safe.load("qrz-password").orEmpty(); set(v) = put("qrz-password", v)
    override var session get() = safe.load("qrz-session").orEmpty(); set(v) = put("qrz-session", v)
    override var until get() = safe.load("qrz-until").orEmpty(); set(v) = put("qrz-until", v)
    override var refused get() = safe.has("qrz-refused"); set(v) = put("qrz-refused", if (v) "1" else "")
    val kept get() = safe.has("qrz-user")
    fun forget() = synchronized(lock) { listOf("qrz-user", "qrz-password", "qrz-session", "qrz-until", "qrz-refused").forEach(safe::remove) }
    private val client = Qrz.Client(this) { Qrz.post(Qrz.URL_XML, it, version) }
    fun connect(user: String, password: String) = synchronized(lock) { try { client.connect(user, password) } catch (e: IllegalStateException) { forget(); throw Qrz.Trouble(e.message.orEmpty()) } }
    fun lookup(call: String) = synchronized(lock) { client.lookup(call) }
    companion object { private val lock = Any()
        /** Asks for the account, tries it and keeps it only if QRZ accepts it. */
        fun ask(a: Activity, done: () -> Unit) { val ui = PanelUi(a); val k = QrzAccount(a); val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0) }
            fun field(h: String, t: String, type: Int) = EditText(a).apply { hint = h; tag = t; setSingleLine(true); setTextColor(ui.fg); setHintTextColor(ui.muted); inputType = InputType.TYPE_CLASS_TEXT or type }
            val user = field("Numele contului, de obicei indicativul", "qrz:user", InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).apply { setText(k.user) }; val pass = field("Parola QRZ.com", "qrz:password", InputType.TYPE_TEXT_VARIATION_PASSWORD); val says = ui.text("Merge și contul gratuit, dar fără abonament XML QRZ.com trimite doar o parte din date. Numele și parola se trimit numai la QRZ.com și rămân criptate în telefon.", 13f).apply { tag = "qrz:says" }
            ui.put(box, user, 4); ui.put(box, pass, 6); ui.put(box, says, 0); val d = TrDialog(a).setTitle("Contul QRZ.com").setView(box).setNegativeButton("Renunță", null).setPositiveButton("Conectează", null).create(); d.show()
            val go = d.getButton(AlertDialog.BUTTON_POSITIVE); go.setOnClickListener { val u = user.text.toString(); val p = pass.text.toString(); go.isEnabled = false; says.text = "Mă conectez…"
                Thread({ val r = runCatching { k.connect(u, p) }; a.runOnUiThread { if (!d.isShowing) { if (r.isSuccess && !a.isDestroyed) done() } else { go.isEnabled = true; r.onSuccess { Notice.makeText(a, "Conectat la QRZ.com. Contul este păstrat criptat.", Notice.LENGTH_LONG).show(); d.dismiss(); done() }.onFailure { AppLog.note("INDICATIV", "QRZ: ${it.javaClass.simpleName}"); says.text = CallNet.why(it) } } } }, "RadioIoT-qrz").start() } }
    }
}
