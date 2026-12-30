package ro.radioiot.control

import android.app.Activity
import android.content.Intent
import android.text.InputType
import android.widget.LinearLayout

/** Page of [HaSession]. Fields and the filter stay as they are while an answer arrives. */
class HaPanel(private val a: Activity, private val root: LinearLayout, private val redraw: () -> Unit) {
    companion object { fun url(a: android.content.Context, i: Int) = runCatching { a.getSharedPreferences("radio_iot", 0).getString("haUrl$i", null) }.getOrNull().orEmpty() }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", 0); private var closed = false; private var discovery: HaDiscovery? = null
    fun close() { closed = true; HaSession.changed = null; discovery?.close(); discovery = null }

    fun render() { val slot = HaSession.slot; val site = HaSession.sites[slot]
        ui.put(root, ui.text("Home Assistant", 26f, true), 4); ui.put(root, ui.text("Două locații • OAuth sau token manual • citire REST la cerere.", 14f), 12)
        ui.rows(root, listOf(0, 1).map { i -> ui.chip("Locația ${i + 1}", i == slot) { if (HaSession.slot != i) { HaSession.slot = i; redraw() } }.apply { tag = "ha:slot:$i" } }, 2)
        val c = ui.card(root, "Locația ${slot + 1}"); val state = ui.text("", 13f).apply { tag = "ha:state" }; ui.put(c, state)
        lateinit var token: android.widget.EditText
        val url = form.field(url(a, slot)) { if (it != url(a, slot)) { prefs.edit().putString("haUrl$slot", it).apply(); HaSession.address(slot); if (token.text.isNotEmpty()) token.setText("") } }.apply { tag = "ha:url"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        token = form.field(site.token) { HaSession.token(slot, it) }.apply { tag = "ha:token"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        ui.labeled(c, "URL LAN sau Tailscale (HTTP/HTTPS)", url)
        val found = ui.col(); ui.put(c, found); val search = ui.text("Descoperire mDNS numai pe LAN; pentru Tailscale introdu adresa manual.", 12f); ui.put(c, search)
        ui.put(c, ui.button("Descoperă Home Assistant în LAN") { discovery?.close(); found.removeAllViews(); search.text = "Caut servicii mDNS…"
            discovery = HaDiscovery(a, { name, address -> if (!closed) ui.put(found, ui.button("$name • $address") { url.setText(address) }) }, { if (!closed) search.text = "Descoperire încheiată. Verifică adresa și HTTPS înainte de conectare." }).also { it.start() } })
        fun withOrigin(action: (String) -> Unit) { val u = runCatching { HaOAuth.origin(url.text.toString()) }.getOrElse { url.error = Tr.of("Adresă HTTP(S) invalidă"); return }
            if (u.startsWith("http://")) TrDialog(a).setTitle("Conexiune HTTP").setMessage("Datele de autentificare nu sunt criptate la nivel HTTP. Folosește doar o rețea privată de încredere sau Tailscale.").setNegativeButton("Renunță", null).setPositiveButton("Continuă") { _, _ -> action(u) }.show() else action(u) }
        val signed = ui.text("", 15f, true).apply { setTextColor(ui.accent) }; ui.put(c, signed)
        ui.put(c, ui.button("Conectează prin OAuth2") { withOrigin { u -> val p = HaSession.begin(slot, u, a.packageName); try { a.startActivity(Intent(Intent.ACTION_VIEW, HaOAuth.authorize(p))) } catch (e: Exception) { HaSession.failed(slot, "Browser indisponibil") } } })
        ui.put(c, ui.button("Deconectează local OAuth / token") { HaSession.signOut(slot); token.setText("") })
        ui.labeled(c, "Token manual alternativ (doar în memorie)", token)
        ui.put(c, ui.text("OAuth folosește browserul, state și PKCE S256. Tokenurile sunt ținute în memorie, iar refresh-ul se face la citire. Deconectarea locală nu revocă sesiunea din HA; revocă accesul din profilul HA dacă este necesar.", 12f))
        ui.put(c, ui.button("Citește entitățile") { withOrigin { u -> if (!HaSession.read(slot, u)) token.error = Tr.of("Conectează OAuth sau introdu tokenul") } }.apply { tag = "ha:read" })

        val result = ui.col(); ui.put(root, result, 0); val list = ui.col()
        fun command(base: String, id: String, on: Boolean) { if (!HaSession.ready(slot, base)) { form.toast("Autentifică Home Assistant."); return }
            TrDialog(a).setTitle(if (on) "Pornești dispozitivul?" else "Oprești dispozitivul?").setMessage("Locația ${slot + 1}: $id. Verifică dacă acțiunea este sigură.").setNegativeButton("Renunță", null).setPositiveButton("Confirmă") { _, _ ->
                ui.action("Home Assistant") { HaSession.switch(slot, base, id, on) { ok -> if (!ok && !a.isDestroyed) form.toast("Comanda HA a eșuat.") } } }.show() }
        fun fill(q: String) { list.removeAllViews(); val data = site.data ?: return; var shown = 0; var matches = 0
            for (i in 0 until data.length()) { val d = data.optJSONObject(i) ?: continue; val id = d.optString("entity_id"); val at = d.optJSONObject("attributes"); val name = at?.optString("friendly_name", id) ?: id; val value = d.optString("state")
                if (!"$name $id $value".contains(q, ignoreCase = true)) continue; matches++; if (shown >= 120) continue; shown++
                val item = ui.card(list, name); ui.put(item, ui.text(id, 12f, raw = true), 2); ui.put(item, ui.text("$value ${at?.optString("unit_of_measurement").orEmpty()}", 20f, true, raw = true).apply { setTextColor(ui.accent) }, 0)
                if (HaSession.canSwitch(id) && value in setOf("on", "off")) ui.put(item, ui.button(if (value == "on") "Oprește" else "Pornește") { withOrigin { base -> command(base, id, value == "off") } }) }
            ui.put(list, ui.text("$shown din $matches rezultate • filtrează pentru a vedea altele", 12f)) }
        val filter = form.field { fill(it) }.apply { tag = "ha:filter" }; ui.labeled(result, "Filtrează entități", filter); ui.put(result, list.apply { tag = "ha:list" }, 0)
        var drawn: Any? = null
        fun draw() { state.text = site.status; signed.text = if (site.session != null) "Autorizat OAuth în sesiunea curentă" else "Autentificare OAuth2 în browser"
            result.visibility = if (site.data == null) android.view.View.GONE else android.view.View.VISIBLE; if (site.data !== drawn) { drawn = site.data; fill(filter.text.toString()) } }
        HaSession.changed = { i -> if (!closed && i == slot) draw() }; draw() }
}
