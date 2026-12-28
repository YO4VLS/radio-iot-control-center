package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.*
import java.util.Locale

/** What the owner can do with a code. Every action starts from a button. */
object CodeActions {
    private fun toast(a: Activity, s: String) = Notice.makeText(a, s, Notice.LENGTH_LONG).show()
    fun copy(a: Activity, s: String, secret: Boolean = false) { val c = ClipData.newPlainText("Cod", s); if (secret && Build.VERSION.SDK_INT >= 33) c.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }; a.getSystemService(ClipboardManager::class.java).setPrimaryClip(c); toast(a, "Copiat") }
    private fun open(a: Activity, i: Intent, none: String) = runCatching { a.startActivity(i) }.onFailure { toast(a, none) }
    private fun kind(t: Int) = when (t) { 1 -> "Persoană"; 2 -> "Repetor"; 3 -> "Cameră de discuții"; else -> "Senzor" }

    fun show(a: Activity, inv: OwnInventory, c: ReadCode) { AppLog.event(a, "COD", "Citit: ${c.format} • ${c.content.javaClass.simpleName}")
        val ui = PanelUi(a); val look = ScanViews(a, ui); val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0); tag = "code:result" }; lateinit var dialog: AlertDialog
        fun fact(n: String, v: String) = look.fact(box, n, v)
        fun act(s: String, main: Boolean = false, op: () -> Unit) = ui.put(box, ui.button(s, if (main) ButtonKind.PRIMARY else ButtonKind.NORMAL) { dialog.dismiss(); op() }, 6)
        fun raw() { ui.put(box, ui.text(c.text.take(1200), 14f).apply { setTextIsSelectable(true) }, 8) }
        fun mine() = act("Adaugă la echipamentele mele") { val code = c.text.trim(); OwnDialog.show(a, inv, "Echipament nou", "", "Echipament", c.mac ?: code.take(120), "Eticheta: " + code.take(400)) { toast(a, "Salvat în Echipamente") } }
        val title = when (val x = c.content) {
            is CodeContent.MeshChannel -> { fact("Canal", x.name); if (x.region.isNotEmpty()) fact("Regiune", x.region); ui.put(box, ui.text("Cine are acest cod poate citi și scrie pe canal. Adăugarea scrie canalul în nodul tău, fără să emită.", 13f), 8); act("Adaugă în nod", true) { node(a) { addChannel(a, it, x) } }; "Canal MeshCore" }
            is CodeContent.MeshtasticChannels -> { val l = MtLink.readChannels(x.url)!!; fact("Canale", l.names.joinToString(", ") { it.ifBlank { "cel obișnuit" } }); l.region?.let { fact("Regiune", MtFacts.region(it)) }; l.preset?.let { fact("Reglaj", MtFacts.preset(it)) }; ui.put(box, ui.text("Cine are acest cod poate citi și scrie pe aceste canale.", 13f), 8)
                fun use(all: Boolean) = tastic(a) { n -> fun go() { val why = n.useChannels(l, all); toast(a, why ?: "Canalele au fost scrise în nod") }
                    if (all) AlertDialog.Builder(a).setTitle("Înlocuiești toate canalele nodului?").setMessage("Canalele de acum și setările radio ale nodului se pierd. Nodul repornește.").setNegativeButton("Renunță", null).setPositiveButton("Înlocuiește") { _, _ -> if (MeshtasticHub.slots.any { it.node === n }) go() }.show() else go() }
                act("Adaugă la canalele mele", true) { use(false) }; if (!l.add) act("Înlocuiește toate canalele") { use(true) }; "Canale Meshtastic" }
            is CodeContent.MeshtasticContact -> { val p = MtLink.readContact(x.url)!!; fact("Nume", p.name); fact("Număr", MtFacts.id(p.num)); act("Adaugă în nod", true) { tastic(a) { n -> toast(a, n.addContact(p) ?: "Contactul a fost adăugat") } }; "Contact Meshtastic" }
            is CodeContent.MeshContact -> { fact("Nume", x.name); fact("Tip", kind(x.type)); fact("Cheie publică", x.key.take(8) + "…" + x.key.takeLast(8)); act("Adaugă în nod", true) { node(a) { addContact(a, it, x) } }; "Contact MeshCore" }
            is CodeContent.Wifi -> { fact("Rețea", x.name); fact("Protecție", x.security.ifEmpty { "fără parolă" }); if (x.hidden) fact("Rețea ascunsă", "da")
                if (Build.VERSION.SDK_INT >= 30 && x.security in setOf("", "WPA", "WPA2", "SAE", "WPA3")) act("Salvează rețeaua în telefon", true) { join(a, x) } else act("Deschide setările Wi-Fi", true) { open(a, Intent(Settings.ACTION_WIFI_SETTINGS), "Setările Wi-Fi nu pot fi deschise") }
                if (x.password.isNotEmpty()) act("Copiază parola") { copy(a, x.password, true) }; "Rețea Wi-Fi" }
            is CodeContent.Link -> { fact("Site", x.host); raw(); ui.put(box, ui.text("Verifică adresa înainte să o deschizi. Un cod lipit peste altul poate duce la un site fals.", 13f), 8); act("Deschide în browser") { open(a, Intent(Intent.ACTION_VIEW, Uri.parse(x.url)), "Nu există browser instalat") }; mine(); "Adresă web" }
            is CodeContent.Place -> { val p = String.format(Locale.US, "%.6f,%.6f", x.lat, x.lon); fact("Poziție", p); act("Arată pe hartă", true) { open(a, Intent(Intent.ACTION_VIEW, Uri.parse("geo:$p?q=$p")), "Nu există o aplicație de hărți instalată") }; "Loc" }
            is CodeContent.Product -> { fact("Cod produs", x.number); ui.put(box, ui.text("Numărul arată produsul, nu exemplarul tău. Seria se află de obicei pe alt cod de pe etichetă.", 13f), 8); mine(); "Produs" }
            is CodeContent.SignIn -> { ui.put(box, ui.text("Este un cod pentru autentificarea în doi pași. Citește-l cu aplicația ta de autentificare. Nu îl arăta nimănui; aici nu este afișat și nu este salvat.", 14f), 8); "Cod secret" }
            is CodeContent.Plain -> { c.mac?.let { fact("Adresă MAC", it) }; raw(); mine(); c.format } }
        if (c.content !is CodeContent.SignIn && c.content !is CodeContent.Wifi) act("Copiază textul") { copy(a, c.text, c.content is CodeContent.MeshChannel) }
        dialog = AlertDialog.Builder(a).setTitle(title).setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Închide", null).show()
    }
    private fun join(a: Activity, x: CodeContent.Wifi) { if (Build.VERSION.SDK_INT < 30) return
        runCatching { val b = WifiNetworkSuggestion.Builder().setSsid(x.name).setIsHiddenSsid(x.hidden); if (x.password.isNotEmpty()) { if (x.security in setOf("SAE", "WPA3")) b.setWpa3Passphrase(x.password) else b.setWpa2Passphrase(x.password) }
            a.startActivity(Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(b.build()))) }.onFailure { toast(a, "Android nu acceptă această rețea. Copiază parola și adaug-o din setările Wi-Fi.") } }

    /** The connected Meshtastic node, or the one chosen by the owner when there are two. */
    private fun tastic(a: Activity, then: (MtNode) -> Unit) { val l = MeshtasticHub.slots.filter { it.loaded }.map { it.node }; when (l.size) { 0 -> toast(a, "Conectează întâi nodul Meshtastic"); 1 -> then(l[0])
        else -> AlertDialog.Builder(a).setTitle("În care nod?").setItems(l.map { "${it.peers[it.me]?.title.orEmpty()} • ${MeshBand.of(it)}" }.toTypedArray()) { _, i -> if (l[i].ready) then(l[i]) }.show() } }
    private fun node(a: Activity, then: (MeshNode) -> Unit) { val l = MeshHub.slots.filter { it.node.ready }
        when (l.size) { 0 -> toast(a, "Conectează întâi nodul în MeshCore Companion, apoi citește codul din nou."); 1 -> then(l[0].node)
            else -> AlertDialog.Builder(a).setTitle("În care nod?").setItems(l.map { it.node.self?.name.orEmpty().ifBlank { "Nodul ${it.index + 1}" } }.toTypedArray()) { _, i -> if (l[i].node.ready) then(l[i].node) else toast(a, "Nodul s-a deconectat") }.show() } }
    /** Null when it may be added, otherwise the reason. */
    fun refuse(n: MeshNode, x: CodeContent.MeshChannel) = when { n.loading -> "Nodul își citește încă lista. Încearcă din nou peste câteva secunde."; n.channels.values.any { it.secret == x.secret } -> "Canalul este deja în nod"; n.channels.values.any { it.name == x.name } -> "Nodul are deja alt canal cu numele ${x.name}"; free(n) == null -> "Nodul nu mai are loc pentru canale"; else -> null }
    fun refuse(n: MeshNode, x: CodeContent.MeshContact) = when { n.loading -> "Nodul își citește încă lista. Încearcă din nou peste câteva secunde."; n.self?.key == x.key -> "Este codul nodului tău"; x.key in n.contacts && x.key !in n.discovered -> "Contactul este deja în nod"; else -> null }
    private fun free(n: MeshNode) = (0 until (n.device?.channels ?: 8)).firstOrNull { it !in n.channels }
    private fun addChannel(a: Activity, n: MeshNode, x: CodeContent.MeshChannel) { refuse(n, x)?.let { toast(a, it); return }; n.change(MeshFrames.setChannel(free(n)!!, x.name, MeshFrames.bytes(x.secret))) { why -> if (why == null && x.region.isNotBlank()) runCatching { n.scopes["h:" + x.name] = MeshMore.region(x.region) }; toast(a, why ?: "Canalul ${x.name} a fost adăugat"); n.loadChannels() } }
    private fun addContact(a: Activity, n: MeshNode, x: CodeContent.MeshContact) { refuse(n, x)?.let { toast(a, it); return }; n.change(MeshFrames.addContact(x.key, x.type, x.name)) { why -> toast(a, why ?: "Contactul ${x.name} a fost adăugat"); n.loadContacts() } }

    /** Shows a code for somebody else to scan. Black on white in every theme. */
    fun share(a: Activity, title: String, text: String, note: String) { val m = runCatching { Codes.matrix(text) }.getOrElse { toast(a, it.message ?: "Codul nu poate fi creat"); return }; val ui = PanelUi(a)
        val b = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888); for (y in 0 until m.height) for (x in 0 until m.width) b.setPixel(x, y, if (m[x, y]) -0x1000000 else -1)
        val side = (minOf(a.resources.displayMetrics.widthPixels, a.resources.displayMetrics.heightPixels) * .62f).toInt(); val pic = Bitmap.createScaledBitmap(b, (side / m.width).coerceAtLeast(1) * m.width, (side / m.width).coerceAtLeast(1) * m.width, false)
        val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(10), ui.dp(20), 0) }; ui.put(box, ImageView(a).apply { setImageBitmap(pic); contentDescription = title; tag = "code:image"; adjustViewBounds = true }, 8); if (note.isNotEmpty()) ui.put(box, ui.text(note, 13f), 4)
        AlertDialog.Builder(a).setTitle(title).setView(ScrollView(a).apply { addView(box) }).setPositiveButton("Închide", null).show() }
    fun shareChannel(a: Activity, name: String, secret: String) = share(a, "Canalul $name", Codes.channel(name, secret), "Codul conține cheia canalului. Arată-l numai celor pe care îi vrei pe canal.")
    fun shareContact(a: Activity, name: String, key: String, type: Int) = share(a, name, Codes.contact(name, key, type), "Codul conține numele și cheia publică, fără poziție.")
}

class CodesPanel(private val a: Activity, private val root: LinearLayout, private val inv: OwnInventory) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui)
    fun render() {
        ui.put(root, ui.text("Coduri QR și de bare", 26f, true), 4); ui.put(root, ui.text("Citește eticheta unui echipament, un contact sau canal MeshCore, o rețea Wi-Fi sau o adresă.", 14f), 10)
        val s = ui.card(root, "Citește un cod"); ui.put(s, ui.button("Scanează cu camera", ButtonKind.PRIMARY) { CodeScanner.open(a) { CodeActions.show(a, inv, it) } }.apply { tag = "code:scan" }, 6)
        ui.put(s, ui.button("Citește din imagine") { CodeScanner.picture(a) { CodeActions.show(a, inv, it) } }, 6)
        ui.explained(s, "Ce se întâmplă cu imaginea", "Camera pornește numai cât este deschis ecranul de scanare. Imaginile rămân în memoria telefonului cât sunt citite; nu sunt salvate și nu sunt trimise.\n\nCitirea unui cod nu face nimic singură: vezi conținutul și alegi tu.\n\nSe citesc: QR, Data Matrix, Aztec, EAN, UPC, Code 128 și Code 39.")
        val g = ui.card(root, "Creează un cod"); val text = form.field().apply { tag = "code:text" }; ui.labeled(g, "Text sau adresă web", text); ui.put(g, ui.button("Arată codul") { CodeActions.share(a, "Cod QR", text.text.toString().trim(), "") }.apply { tag = "code:make" }, 10)
        val name = form.field(); val pass = form.field().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }; form.pair(g, "Rețea Wi-Fi", name, "Parola", pass)
        ui.put(g, ui.button("Arată codul Wi-Fi") { val n = name.text.toString(); val p = pass.text.toString(); if (n.isBlank()) form.toast("Scrie numele rețelei") else if (p.isNotEmpty() && p.length < 8) form.toast("Parola Wi-Fi are cel puțin 8 caractere") else CodeActions.share(a, "Wi-Fi $n", Codes.wifi(n, p), if (p.isEmpty()) "Rețea fără parolă." else "Codul conține parola. Nu este salvată în aplicație.") }, 6)
        val mesh = MeshHub.slots.mapNotNull { it.node.self?.takeIf { s -> s.name.isNotBlank() } }
        if (mesh.isEmpty()) ui.put(g, ui.text("Codul nodului tău MeshCore apare aici când nodul este conectat. Codurile canalelor sunt în MeshCore, la „Canale”.", 12f), 0) else mesh.forEach { n -> ui.put(g, ui.button("Codul nodului ${n.name}") { CodeActions.shareContact(a, n.name, n.key, 1) }, 4) }
    }
}
