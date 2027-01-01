package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.*
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

/** Everything the application knows about one callsign, from sources that really report it. */
class CallLookup(private val a: Activity, private val onMap: ((String) -> Unit)? = null, private val onMessage: ((String) -> Unit)? = null, private val changed: () -> Unit = {}) {
    companion object {
        private val shape = Regex("(?=.*[A-Z])[A-Z0-9]{1,3}[0-9][A-Z]{1,4}(-[A-Z0-9]{1,2})?")
        fun looksLike(s: String) = shape.matches(AprsProtocol.normalize(s))
        fun wspr(call: String): String { require(call.matches(Regex("[A-Z0-9]{3,10}"))) { "Indicativ invalid" }
            return "SELECT band, count() AS n, max(distance) AS km, toUnixTimestamp(max(time)) AS t FROM wspr.rx WHERE time > now() - INTERVAL 1 DAY AND tx_sign = '$call' GROUP BY band ORDER BY t DESC LIMIT 12 FORMAT JSON" }
        fun wsprLines(json: String, zone: TimeZone): List<String> { val d = JSONObject(json).getJSONArray("data"); val f = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = zone }
            return (0 until d.length()).map { i -> val o = d.getJSONObject(i); val b = o.getInt("band"); "${HfLive.bands[b] ?: "$b MHz"}: auzit de ${o.getInt("n")} ori, până la ${o.getInt("km")} km, ultima dată la ${f.format(Date(o.getLong("t") * 1000))}" } }
    }
    private val ui = PanelUi(a); private val look = ScanViews(a, ui); private val main = Handler(Looper.getMainLooper())
    /** [net] asks the public services at once; otherwise a button does. */
    fun open(text: String, net: Boolean = false): AlertDialog? {
        AprsLink.parse(text)?.let { l -> if (l.calls.isEmpty()) { Notice.makeText(a, "Linkul aprs.fi nu duce la o stație APRS cu indicativ.", Notice.LENGTH_LONG).show(); return null }
            var all = AprsBuddies.load(a); l.calls.forEach { c -> all = AprsBuddies.put(all, (all.firstOrNull { it.call == c } ?: AprsBuddy(c)).copy(follow = true)) }; l.hours?.let { AprsTrack.keepHours(a, it) }; AprsBuddies.save(a, all); changed()
            Notice.makeText(a, l.calls.joinToString(", ") + ": " + AprsBuddies.told(), Notice.LENGTH_LONG).show(); return open(l.calls.first(), net) }
        val call = AprsProtocol.normalize(text); if (!AprsProtocol.validCall(call)) { Notice.makeText(a, "Scrie un indicativ, de exemplu YO4VLS", Notice.LENGTH_LONG).show(); return null }
        val base = call.substringBefore('-'); val whole = '-' !in call; AprsStore.open(a); val now = System.currentTimeMillis(); val box = ui.col().apply { setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(4)); tag = "call:sheet" }; var closed = false; val io = Executors.newSingleThreadExecutor(); var rolink: RoLinkLive? = null; lateinit var dialog: AlertDialog
        fun part(title: String): LinearLayout { ui.put(box, ui.text(title, 16f, true), 2); return ui.col().also { ui.put(box, it, 10) } }
        fun later(f: () -> Unit) { main.post { if (!closed) f() } }
        var buddies = AprsBuddies.load(a); fun mine() = buddies.firstOrNull { it.call == call }
        val heard = AprsStore.book.stations.entries.filter { AprsBuddy(base).matches(it.value.packet.source) }.sortedByDescending { it.value.time }

        CallCountry.of(base).let { if (it.isNotEmpty()) ui.put(box, ui.text("$it • după prefixul indicativului", 14f).apply { tag = "call:country" }, 10) }
        val cloud = ui.col(); ui.put(box, cloud, 0); val online = CallNetView(a, ui, cloud, call, { f -> io.execute(f) }, ::later) { other -> if (!closed) { dialog.dismiss(); open(other, true) } }
        if (net) online.load() else { val b = ui.button("Caută și pe internet", ButtonKind.PRIMARY) {}; b.tag = "call:net"; b.setOnClickListener { cloud.removeAllViews(); online.load() }; ui.put(cloud, b, 2); ui.put(cloud, ui.text("Poziția, cine îl aude acum și legăturile. Indicativul se trimite la HamQTH și, cu cheia sau contul tău, la aprs.fi și QRZ.com.", 13f), 12) }
        val aprs = part("APRS"); if (heard.isEmpty()) look.note(aprs, "Neauzit în ultimele 7 zile de acest telefon. Apar aici numai stațiile primite prin radio sau din zona cerută serverului.")
        heard.take(if (whole) 20 else 6).forEach { (key, s) -> look.fact(aprs, AprsMapPoint.label(s.packet), AprsBuddies.status(s, now)); s.position?.let { q -> look.note(aprs, AprsSymbols.name(q.table, q.symbol) + (if (q.comment.isBlank()) "" else " • " + AprsText.show(q.comment).take(80))); if (onMap != null) ui.put(aprs, ui.button("Arată pe hartă") { dialog.dismiss(); onMap.invoke(key) }, 4) } }

        val follow = ui.button("") {}; val keep = ui.button("") {}
        fun buttons() { follow.text = if (mine()?.follow == true) "Nu mai urmări" else "Urmărește"; keep.text = if (mine() == null) "Adaugă în agendă" else "Scoate din agendă" }
        fun store(l: List<AprsBuddy>) { buddies = l; AprsBuddies.save(a, l); buttons(); changed() }
        follow.tag = "call:follow"; follow.setOnClickListener { val b = mine() ?: AprsBuddy(call); store(AprsBuddies.put(buddies, b.copy(follow = !b.follow))); if (!b.follow) Notice.makeText(a, AprsBuddies.told(), Notice.LENGTH_LONG).show() }
        keep.tag = "call:keep"; keep.setOnClickListener { if (mine() != null) store(buddies.filter { it.call != call }) else { val f = EditText(a).apply { hint = "Nume (opțional)"; setSingleLine(true) }; TrDialog(a).setTitle("Adaugă $call în agendă").setView(LinearLayout(a).apply { setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0); addView(f, LinearLayout.LayoutParams(-1, -2)) })
            .setNegativeButton("Renunță", null).setPositiveButton("Adaugă") { _, _ -> store(AprsBuddies.put(buddies, AprsBuddy(call, f.text.toString().trim().take(40)))) }.show() } }
        buttons(); ui.rows(box, listOf(follow, keep), 2, 12)

        val talk = part("RoLink"); val said = ui.text("Se citește lista ultimelor emisii…", 14f); ui.put(talk, said, 0)
        rolink = RoLinkLive { l -> later { if (l == null) { if (said.text.startsWith("Se citește")) said.text = "RoLink nu răspunde acum." } else { val r = l.firstOrNull { base in it.node.uppercase(Locale.ROOT) }; said.text = if (r == null) "Nu este printre ultimele emisii." else if (r.live) "● În emisie acum: ${r.node}" else "A emis la ${r.time}: ${r.node}" }; rolink?.close() } }.also { it.start() }

        val own = part("La mine în aplicație"); val lines = ui.text("Se caută…", 14f); ui.put(own, lines, 0)
        io.execute { val q = runCatching { QsoStore(File(a.filesDir, "qso/log.adi")).load().filter { it.call.substringBefore('/') == base || it.call == base } }.getOrDefault(emptyList()); val r = runCatching { Repeater.load(a).filter { it.call.equals(base, true) } }.getOrDefault(emptyList())
            later { lines.text = listOfNotNull(if (q.isEmpty()) "Niciun QSO în jurnal." else "${q.size} QSO în jurnal. Ultimul: ${QsoEdit.date(q[0])} ${QsoEdit.time(q[0])} UTC, ${q[0]["BAND"]}, ${q[0].modeName}" + q[0]["NAME"].let { if (it.isBlank()) "." else ", $it." }, r.takeIf { it.isNotEmpty() }?.joinToString("\n") { "În lista ANCOM: ${it.title}, ${it.kind.title}" }).joinToString("\n") } }

        val hf = part("Unde scurte, ultimele 24 h"); val spots = ui.text("Caută dacă semnalul WSPR al indicativului a fost auzit. Indicativul se trimite la wspr.live.", 14f); ui.put(hf, spots, 4)
        fun wsprNow() { spots.text = "Se caută…"; io.execute { val r = runCatching { wsprLines(PanelForm.download("https://db1.wspr.live/?query=" + URLEncoder.encode(wspr(base), "UTF-8"), 100_000), TimeZone.getDefault()) }; later { spots.text = r.fold({ if (it.isEmpty()) "Nu a fost auzit prin WSPR în ultimele 24 h. Asta nu înseamnă că nu emite în alte moduri." else it.joinToString("\n") }, { "wspr.live nu răspunde acum." }) } } }
        val ask = ui.button("Caută în WSPR") { wsprNow() }; ui.put(hf, ask, 0); if (net) { ask.visibility = android.view.View.GONE; wsprNow() }

        val web = part("Pe internet"); look.note(web, "Se deschid în browser și văd indicativul căutat.")
        fun page(name: String, url: String) = ui.chip(name) { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { Notice.makeText(a, "Browser absent", Notice.LENGTH_SHORT).show() } }
        ui.rows(web, listOf(page("aprs.fi: date", "https://aprs.fi/info/a/$call"), page("aprs.fi: traseu 7 zile", "https://aprs.fi/#!call=a%2F$call&timerange=604800&tail=604800"), page("QRZ.com", "https://www.qrz.com/db/$base"), page("HamQTH", "https://www.hamqth.com/$base"),
            page("PSK Reporter", "https://pskreporter.info/pskmap.html?preset&callsign=$base&txrx=tx&timerange=86400"), page("Club Log", "https://clublog.org/logsearch/$base")), 3, 0)

        val b = TrDialog(a).setTitle(call).setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Închide", null)
        if (onMessage != null) b.setPositiveButton("Scrie mesaj") { _, _ -> onMessage.invoke(heard.firstOrNull()?.value?.packet?.source?.takeIf { '-' !in call } ?: call) }
        dialog = b.create(); dialog.setOnDismissListener { closed = true; online.close(); rolink?.close(); io.shutdownNow() }; dialog.show(); return dialog
    }
}
