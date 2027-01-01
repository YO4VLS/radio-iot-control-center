package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What public services say about one callsign. Reading only, at the owner's request; the parsers are pure, for tests. */
object CallNet {
    class Refused(val code: Int, m: String) : Exception(m)
    class Heard(val by: String, val khz: Double, val note: String, val at: Long, val skimmer: Boolean)
    class Contact(val with: String, val date: String, val band: String, val mode: String)
    class Activity(val heard: List<Heard>, val inLogs: List<Contact>, val own: List<Contact>)
    class Person(val name: String, val qth: String, val country: String, val grid: String, val since: String, val qsl: String, val lat: Double?, val lon: Double?)
    class Place(val name: String, val lat: Double, val lon: Double, val at: Long, val kmh: Double?, val altitude: Double?, val note: String, val symbol: String, val path: String)
    const val HAMQTH = "https://www.hamqth.com/api/v2/"
    /** A name made of letters, digits and one country or /P part; nothing else reaches an address. */
    fun safe(call: String): String { val c = call.trim().uppercase(Locale.ROOT); require(c.matches(Regex("[A-Z0-9]{1,10}(/[A-Z0-9]{1,10}){0,2}(-[A-Z0-9]{1,2})?"))) { "Indicativ invalid" }; return URLEncoder.encode(c, "UTF-8") }
    fun get(url: String, key: String?, version: String, limit: Int = 400_000): String { val c = URL(url).openConnection() as HttpURLConnection
        try { c.connectTimeout = 10_000; c.readTimeout = 15_000; c.instanceFollowRedirects = false; c.setRequestProperty("User-Agent", "RadioIoTControlCenter/$version (+https://github.com/YO4VLS/radio-iot-control-center)"); if (key != null) c.setRequestProperty("Authorization", "Bearer $key")
            val code = c.responseCode; if (code != 200) throw Refused(code, "răspuns $code"); val out = java.io.ByteArrayOutputStream(); c.inputStream.use { i -> val b = ByteArray(16384); while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); require(out.size() <= limit) { "răspuns prea mare" } } }; return out.toString("UTF-8")
        } finally { c.disconnect() } }
    private fun JSONObject.words(k: String) = if (isNull(k)) "" else optString(k).trim().take(200)
    private fun JSONObject.number(k: String) = if (isNull(k)) null else optString(k).toDoubleOrNull()?.takeIf { it.isFinite() }
    private fun <T> JSONArray?.each(f: (JSONObject) -> T?): List<T> = if (this == null) emptyList() else (0 until length()).mapNotNull { i -> runCatching { f(getJSONObject(i)) }.getOrNull() }
    private fun time(s: String) = Instant.parse(s).toEpochMilli()
    fun cluster(json: String) = JSONObject(json).getJSONArray("spots").each { Heard(it.words("spotter"), it.getDouble("freq"), listOf(it.words("mode"), it.words("comment")).filter { x -> x.isNotBlank() }.joinToString(" "), time(it.getString("time")), false) }
    fun skimmers(json: String, now: Long) = JSONObject(json).getJSONArray("spots").each { val l = it.getJSONArray("skimmers"); Heard(l.each { s -> s.words("call") + " (${s.optInt("snr")} dB)" }.take(4).joinToString(", ") + if (l.length() > 4) " și încă ${l.length() - 4}" else "", it.getDouble("freq"), it.words("mode"), now - it.getLong("age") * 1000, true) }
    fun activity(json: String): Activity { val o = JSONObject(json); fun log(k: String, who: String) = o.optJSONArray(k).each { Contact(it.words(who), it.words("date"), it.words("band").lowercase(Locale.ROOT), it.words("mode")) }
        return Activity(o.optJSONArray("spots").each { Heard(it.words("spotter"), it.getDouble("freq"), it.words("comment"), time(it.getString("time")), it.words("source") == "rbn") }, log("inLogs", "log"), log("log", "call")) }
    fun person(json: String): Person { val o = JSONObject(json); val p = o.optJSONObject("location"); val q = o.optJSONObject("qsl"); fun yes(k: String) = q != null && !q.isNull(k) && q.optBoolean(k)
        return Person(o.words("name").ifBlank { o.words("nick") }, o.words("qth"), o.words("country"), p?.words("grid").orEmpty(), o.words("licensedSince"), listOf("lotw" to "LoTW", "eqsl" to "eQSL", "bureau" to "birou", "direct" to "direct").filter { yes(it.first) }.joinToString(", ") { it.second }, p?.number("lat"), p?.number("lon")) }
    fun entity(json: String): String { val o = JSONObject(json); return listOf(o.words("details"), "zona CQ ${o.optInt("waz")}, ITU ${o.optInt("itu")}").filter { it.isNotBlank() }.joinToString(" • ") }
    /** Every APRS station name of a callsign, for one request: without a number and -1 to -15. */
    fun family(call: String): List<String> = if ('-' in call || !AprsProtocol.validCall(call)) listOf(call) else listOf(call) + (1..15).map { "$call-$it" }
    /** The answer of aprs.fi; a refusal arrives with code 200. */
    fun places(json: String): List<Place> { val o = JSONObject(json); if (o.optString("result") != "ok") throw Refused(if (o.optString("code").startsWith("apikey")) 401 else 400, o.words("description"))
        return o.optJSONArray("entries").each { val y = it.number("lat"); val x = it.number("lng"); if (y == null || x == null || y !in -90.0..90.0 || x !in -180.0..180.0) null else Place(it.words("name"), y, x, it.words("lasttime").toLong() * 1000, it.number("speed"), it.number("altitude"), it.words("comment"), it.words("symbol"), it.words("path")) } }
    fun line(h: Heard, zone: TimeZone, now: Long): String { val f = SimpleDateFormat(if (now - h.at < 20 * 3_600_000L) "HH:mm" else "dd.MM HH:mm", Locale.ROOT).apply { timeZone = zone }; val hz = (h.khz * 1000).toLong(); val band = HamBands.of(hz)?.name
        return "${f.format(Date(h.at))} • ${HamBands.mhz(hz).replace('.', ',')} MHz" + (if (band == null) "" else " ($band)") + " • ${if (h.skimmer) "auzit automat de" else "raportat de"} ${h.by}" + if (h.note.isBlank()) "" else " • ${h.note.take(70)}" }
    fun why(e: Throwable) = when { e is Qrz.Trouble -> e.message.orEmpty(); e is Refused && e.code == 401 -> "Cheia nu este acceptată. Verifică în contul tău dacă este bună."; e is Refused && e.code == 404 -> "Indicativul nu are fișă acolo."; e is Refused && e.code == 429 -> "Prea multe cereri. Încearcă mai târziu."; e is Refused -> "Serviciul a refuzat cererea (${e.code})."; else -> "Serviciul nu răspunde acum." }
}

/** Keys the owner has from free accounts. Encrypted on this phone, never in logs or backups. */
class CallKeys(c: Context) {
    private val safe = SafeStore(c, "call-keys", "call-keys-v1")
    val hamqth get() = safe.load("hamqth"); val aprsfi get() = safe.load("aprsfi")
    fun keep(id: String, s: String) = if (s.isBlank()) { safe.remove(id); true } else safe.store(id, s)
    companion object { fun valid(id: String, s: String) = s.isBlank() || if (id == "hamqth") s.matches(Regex("hqk_[0-9a-fA-F]{64}")) else s.matches(Regex("[A-Za-z0-9._-]{4,80}")) }
}

/** The page for looking up a callsign: field, last searches and the owner's keys. */
class CallPage(private val a: Activity, private val root: LinearLayout, private val find: (String) -> Unit) {
    private val ui = PanelUi(a); private val prefs = a.getSharedPreferences("call_lookup", Context.MODE_PRIVATE); private lateinit var last: LinearLayout
    companion object { fun recent(c: Context): List<String> = c.getSharedPreferences("call_lookup", Context.MODE_PRIVATE).getString("recent", "").orEmpty().split(' ').filter { it.isNotBlank() }
        fun note(c: Context, call: String) = c.getSharedPreferences("call_lookup", Context.MODE_PRIVATE).edit().putString("recent", (listOf(call) + recent(c)).distinct().take(12).joinToString(" ")).apply() }
    fun render() {
        ui.put(root, ui.text("Caută indicativ", 24f, true), 0); ui.put(root, ui.text("Unde este, cine îl aude acum, ce legături are și ce știe aplicația despre el.", 14f), 10)
        val c = ui.card(root, "Indicativul"); val f = EditText(a).apply { hint = "YO4VLS, YO4VLS-9 sau un link aprs.fi"; setSingleLine(true); setTextColor(ui.fg); setHintTextColor(ui.muted); tag = "call:field"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        fun go(s: String) { val link = AprsLink.parse(s); val call = link?.calls?.firstOrNull() ?: AprsProtocol.normalize(s); if (AprsProtocol.validCall(call)) { note(a, call); recents() }; find(if (link != null) s else call) }
        f.setOnEditorActionListener { _, _, _ -> go(f.text.toString()); true }; ui.put(c, f, 6); ui.put(c, ui.button("Caută", ButtonKind.PRIMARY) { go(f.text.toString()) }.apply { tag = "call:go" }, 6)
        ui.put(c, ui.text("Fără număr (YO4VLS) apar toate stațiile APRS ale indicativului. Un link aprs.fi pune stația la urmărite.", 13f), 4); ui.put(c, ui.text("La căutare, indicativul se trimite la HamQTH, wspr.live și, dacă ai pus cheia sau contul, la aprs.fi și QRZ.com.", 13f), 4); last = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(c, last, 0); tap = ::go; recents(); keys()
    }
    private var tap: (String) -> Unit = {}
    private fun recents() { last.removeAllViews(); val l = recent(a); if (l.isEmpty()) return; ui.put(last, ui.text("Ultimele căutări", 13f), 2); ui.rows(last, l.map { ui.chip(it) { tap(it) }.apply { tag = "call:recent:$it" } }, 3, 4)
        ui.put(last, ui.button("Șterge căutările", ButtonKind.NORMAL) { prefs.edit().remove("recent").apply(); recents() }.apply { tag = "call:forget" }, 0) }
    private fun keys() { val k = CallKeys(a); val c = ui.foldCard(root, "Mai multe date, cu conturile tale", "call-keys", "Fără cheie primești spoturile din DX cluster și RBN. Cheile rămân criptate în telefon și nu intră în copii.")
        fun one(id: String, name: String, gives: String, how: String, url: String, has: Boolean) { ui.put(c, ui.text(name + if (has) " • cheie pusă ✓" else "", 16f, true), 0); ui.put(c, ui.text("$gives\n$how", 13f), 4)
            val f = EditText(a).apply { hint = if (has) "Lasă gol și salvează ca să ștergi cheia" else "Lipește cheia aici"; setSingleLine(true); setTextColor(ui.fg); setHintTextColor(ui.muted); tag = "call:key:$id"; inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }; ui.put(c, f, 4)
            ui.rows(c, listOf(ui.button("Salvează cheia", ButtonKind.NORMAL) { val s = f.text.toString().trim(); if (!CallKeys.valid(id, s)) toast("Cheia nu are forma așteptată") else if (!k.keep(id, s)) toast("Cheia nu a putut fi păstrată criptat") else { toast(if (s.isEmpty()) "Cheie ștearsă" else "Cheie păstrată criptat"); root.removeAllViews(); render() } }.apply { tag = "call:save:$id" }, ui.button("Deschide contul", ButtonKind.NORMAL) { web(a, url) }), 2, 10) }
        one("hamqth", "HamQTH", "Dă numele, orașul, locatorul, cum confirmă QSL și ultimele legături din jurnalele încărcate acolo.", "În contul tău HamQTH: Modify profile → Account & privacy → Apps and API keys.", "https://www.hamqth.com/", k.hamqth != null)
        one("aprsfi", "aprs.fi", "Dă ultima poziție APRS din toată lumea. Traseul vechi se vede numai pe site.", "În contul tău aprs.fi: My account → API key.", "https://aprs.fi/account/", k.aprsfi != null)
        val q = QrzAccount(a); val on = q.kept; val name = if (on) q.user else ""
        ui.put(c, ui.text("QRZ.com" + if (!on) "" else if (q.refused) " • cont refuzat" else " • cont pus ✓", 16f, true).apply { tag = "call:qrz:state" }, 0)
        ui.put(c, ui.text("Dă numele, localitatea și locatorul. Te conectezi o singură dată; aplicația se reconectează singură." + (if (!on) "" else "\nCont: $name • " + if (Qrz.free(q.until)) "fără abonament XML, deci cu date reduse" else "abonament XML până la ${q.until}"), 13f), 4)
        val b = arrayListOf(ui.button(if (on) "Schimbă contul" else "Conectează contul", ButtonKind.NORMAL) { QrzAccount.ask(a) { root.removeAllViews(); render() } }.apply { tag = "call:qrz" })
        if (on) b += ui.button("Șterge contul", ButtonKind.NORMAL) { q.forget(); toast("Cont șters din telefon"); root.removeAllViews(); render() }.apply { tag = "call:qrz:forget" }; ui.rows(c, b, 2, 4) }
    private fun toast(s: String) = Notice.makeText(a, s, Notice.LENGTH_LONG).show()
}

private fun web(a: Activity, url: String) { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { Notice.makeText(a, "Browser absent", Notice.LENGTH_SHORT).show() } }

/** The part of the callsign sheet that comes from the internet. */
class CallNetView(private val a: Activity, private val ui: PanelUi, private val box: LinearLayout, private val call: String, private val run: (() -> Unit) -> Unit, private val later: (() -> Unit) -> Unit, private val other: (String) -> Unit = {}) {
    private val look = ScanViews(a, ui); private val base = call.substringBefore('-'); private val zone = TimeZone.getDefault(); private var map: AprsMapView? = null
    fun close() { map?.close(); map = null }
    private fun part(title: String, key: String): LinearLayout { ui.put(box, ui.text(title, 16f, true), 2); return LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = key }.also { ui.put(box, it, 12) } }
    private fun <T> ask(p: LinearLayout, from: () -> T, show: (T) -> Unit) { val wait = ui.text("Se caută…", 14f); ui.put(p, wait, 0); run { val r = runCatching(from); later { p.removeView(wait); r.onSuccess(show).onFailure { AppLog.note("INDICATIV", "${it.javaClass.simpleName} ${(it as? CallNet.Refused)?.code ?: ""}"); look.note(p, CallNet.why(it)) } } } }
    fun load() { val k = CallKeys(a); val v = appVersion(a); val safe = CallNet.safe(base); val now = System.currentTimeMillis()
        val where = part("Unde este acum", "call:where"); val fi = k.aprsfi
        if (fi == null) { look.note(where, "Pentru ultima poziție din toată lumea este nevoie de cheia ta aprs.fi. O pui o singură dată; rămâne criptată în telefon. Fără ea, apasă „aprs.fi: date”, mai jos; pagina arată și celelalte stații ale indicativului.")
            ui.put(where, ui.button("Pune cheia aprs.fi", ButtonKind.NORMAL) { askKey() }.apply { tag = "call:addkey" }, 4) } else ask(where, { CallNet.places(CallNet.get("https://api.aprs.fi/api/get?name=" + CallNet.family(call).joinToString(",") { CallNet.safe(it) } + "&what=loc&format=json&apikey=" + URLEncoder.encode(fi, "UTF-8"), null, v)).sortedByDescending { it.at } }) { l ->
            places(where, l)
            ui.put(where, link("Date de la aprs.fi", "https://aprs.fi/info/a/$call"), 0) }
        val hear = part("Auzit în benzi", "call:heard"); ask(hear, { val s = CallNet.cluster(CallNet.get(CallNet.HAMQTH + "spots?limit=20&calls=$safe", null, v)); s + CallNet.skimmers(CallNet.get(CallNet.HAMQTH + "rbn?maxAge=3600&calls=$safe", null, v), System.currentTimeMillis()) }) { l -> heard(hear, l, now) }
        val hq = k.hamqth; val logs = part("Legături și concursuri", "call:logs")
        if (hq == null) look.note(logs, "Legăturile din jurnalele încărcate la HamQTH apar după ce pui cheia ta gratuită în pagina „Caută indicativ”. Jurnalele Club Log și LoTW se văd pe site-urile lor.")
        else { ask(logs, { CallNet.activity(CallNet.get(CallNet.HAMQTH + "callbook/$safe/activity", hq, v)) }) { x -> fun list(t: String, l: List<CallNet.Contact>) { if (l.isEmpty()) return; ui.put(logs, ui.text(t, 14f, true), 0); l.take(10).forEach { ui.put(logs, ui.text("${it.date} • ${it.with} • ${it.band} • ${it.mode}", 14f), 0) } }
                if (x.inLogs.isEmpty() && x.own.isEmpty()) look.note(logs, "Nicio legătură în jurnalele încărcate la HamQTH."); list("În jurnalele altora", x.inLogs); list("În jurnalul lui", x.own) }
            val who = part("Cine este", "call:who"); ask(who, { CallNet.person(CallNet.get(CallNet.HAMQTH + "callbook/$safe?app=RadioIoT", hq, v)) }) { p -> look.fact(who, "Nume", p.name); look.fact(who, "Localitate", listOf(p.qth, p.country).filter { it.isNotBlank() }.joinToString(", ")); look.fact(who, "Locator", p.grid); look.fact(who, "Autorizat din", p.since); look.fact(who, "Confirmă prin", p.qsl) } }
        val card = part("QRZ.com", "call:qrz:card"); val qrz = QrzAccount(a)
        fun account(s: String) = ui.put(card, ui.button(s, ButtonKind.NORMAL) { QrzAccount.ask(a) { close(); box.removeAllViews(); load() } }.apply { tag = "call:qrz:add" }, 4)
        if (!qrz.kept) { look.note(card, "Numele și locatorul apar aici după ce te conectezi o singură dată la contul tău QRZ.com."); account("Conectează contul QRZ.com") }
        else ask(card, { runCatching { qrz.lookup(base) to Qrz.free(qrz.until) } }) { r -> r.onFailure { look.note(card, CallNet.why(it)); if (it is Qrz.Trouble && it.login) account("Pune din nou contul") }.onSuccess { (p, free) ->
            if (p == null) look.note(card, "Indicativul nu are fișă la QRZ.com.") else { look.fact(card, "Nume", p.name); look.fact(card, "Localitate", listOf(p.place, p.country).filter { it.isNotBlank() }.joinToString(", ")); look.fact(card, "Locator", p.grid)
                val me = HamMath.run { Station.locator(a).takeIf(::validLocator)?.let(::center) }; val to = if (p.lat != null && p.lon != null) p.lat to p.lon else HamMath.run { p.grid.takeIf(::validLocator)?.let(::center) }
                if (me != null && to != null) look.fact(card, "Față de mine", "${Math.round(AprsProtocol.distance(me.first, me.second, to.first, to.second))} km spre ${AprsGeo.compass(AprsGeo.bearing(me.first, me.second, to.first, to.second))}")
                look.fact(card, "Clasa", p.level); look.fact(card, "Manager QSL", p.manager); look.fact(card, "Confirmă prin", p.confirms); if (free) look.note(card, "Cont fără abonament XML: QRZ.com trimite doar o parte din date. Fișa întreagă se vede pe site.") } } }
        ui.put(box, link("Fișa de pe QRZ.com", "https://www.qrz.com/db/${base.substringBefore('/')}"), 4)
        ui.put(box, link("Date oferite de HamQTH.com", "https://www.hamqth.com/$base"), 12)
    }
    /** The newest position first; a callsign without a number shows every station it has. */
    internal fun places(where: LinearLayout, l: List<CallNet.Place>) {
        if (l.isEmpty()) look.note(where, if ('-' in call) "aprs.fi nu are o poziție pentru exact $call. Caută $base, fără număr, ca să vezi toate stațiile lui." else "aprs.fi nu are nicio poziție pentru $call, nici fără număr, nici de la -1 la -15.") else { val p = l.first(); if (l.size > 1) look.fact(where, "Cea mai recentă", p.name); val me = HamMath.run { Station.locator(a).takeIf(::validLocator)?.let(::center) }
            look.fact(where, "Ultima poziție", "acum ${AprsGeo.age(p.at, System.currentTimeMillis())}".replace("acum acum", "chiar acum")); me?.let { look.fact(where, "Față de mine", "${Math.round(AprsProtocol.distance(it.first, it.second, p.lat, p.lon))} km spre ${AprsGeo.compass(AprsGeo.bearing(it.first, it.second, p.lat, p.lon))}") }
            p.kmh?.takeIf { it > 0 }?.let { look.fact(where, "Viteză", "${Math.round(it)} km/h") }; p.altitude?.let { look.fact(where, "Altitudine", "${Math.round(it)} m") }; look.fact(where, "Mesaj", p.note); look.fact(where, "Calea", p.path)
            val m = AprsMapView(a, {}, a.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE).getBoolean("mapOnline", false)); map = m; where.addView(m, LinearLayout.LayoutParams(-1, ui.dp(220)).apply { bottomMargin = ui.dp(6) }); m.setPoints(l.asReversed().map { q -> AprsMapPoint(q.name, q.name, AprsPosition(q.lat, q.lon, q.symbol.getOrElse(0) { '/' }, q.symbol.getOrElse(1) { '.' }), "", q.at) })
            if (l.size > 1) { ui.put(where, ui.text("${l.size} stații cu poziție. Atinge una pentru fișa ei.", 14f, true), 4); val t = System.currentTimeMillis()
                l.forEach { q -> ui.put(where, ui.button(q.name + " • " + AprsSymbols.name(q.symbol.getOrElse(0) { '/' }, q.symbol.getOrElse(1) { '.' }) + " • " + AprsGeo.age(q.at, t).let { if (it == "acum") it else "acum $it" }, ButtonKind.NORMAL) { if (q.name != call) other(q.name) }.apply { tag = "call:station:${q.name}" }, 4) } } }
    }
    private fun askKey() { val f = EditText(a).apply { hint = "Lipește cheia aici"; setSingleLine(true); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD }
        TrDialog(a).setTitle("Cheia aprs.fi").setMessage("În contul tău aprs.fi: My account → API key.").setView(f).setNegativeButton("Renunță", null).setNeutralButton("Deschide contul") { _, _ -> web(a, "https://aprs.fi/account/") }
            .setPositiveButton("Salvează") { _, _ -> val s = f.text.toString().trim(); val ok = s.isNotEmpty() && CallKeys.valid("aprsfi", s) && CallKeys(a).keep("aprsfi", s)
                Notice.makeText(a, if (ok) "Cheie păstrată criptat" else "Cheia nu are forma așteptată", Notice.LENGTH_LONG).show(); if (ok) { close(); box.removeAllViews(); load() } }.show() }
    private fun heard(p: LinearLayout, l: List<CallNet.Heard>, now: Long) { if (l.isEmpty()) look.note(p, "Niciun raport recent în DX cluster și niciunul în ultima oră în RBN. Nu înseamnă că nu emite.") else l.sortedByDescending { it.at }.take(12).forEach { ui.put(p, ui.text(CallNet.line(it, zone, now), 14f), 3) } }
    private fun link(s: String, url: String) = ui.text(s, 13f, true).apply { setTextColor(ui.accent); isClickable = true; isFocusable = true; minHeight = ui.dp(44); gravity = android.view.Gravity.CENTER_VERTICAL; setOnClickListener { web(a, url) } }
}
