package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.tech.*
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.TextView

/** Reads tags while this page is open. It never writes, never tries keys and does not read the content of bank or identity cards. */
class NfcPanel(private val a: Activity, private val ui: PanelUi) : RfPage {
    private data class Seen(val at: Long, val family: String, val number: String, val facts: Map<String, String>, val items: List<NfcRead.Item>)
    private val look = ScanViews(a, ui); private val adapter = runCatching { NfcAdapter.getDefaultAdapter(a) }.getOrNull(); private val seen = ArrayList<Seen>()
    private var status: TextView? = null; private var list: LinearLayout? = null; private var settings: LinearLayout? = null; private var on = false; private var closed = false

    override fun render(c: LinearLayout) {
        ui.put(c, ui.text("Carduri și etichete NFC", 18f, true)); status = ui.text("", 15f).apply { tag = "nfc:status" }; ui.put(c, status!!)
        settings = ui.col(); ui.put(c, settings!!, 0); list = ui.col(); ui.put(c, list!!)
        ui.put(c, ui.text("Numai citire: tipul cardului, textul sau linkul de pe etichetă. Conținutul cardurilor bancare, al actelor de identitate și al cartelelor de acces nu este citit. Cât timp pagina este deschisă, plata fără contact a telefonului este oprită. Se citesc carduri de 13,56 MHz, nu și cele de 125 kHz.", 13f)); resume()
    }
    override fun resume() { if (closed || status == null) return; settings?.removeAllViews()
        val nfc = adapter; if (nfc == null) { status?.text = "Acest telefon nu are NFC."; return }
        if (!nfc.isEnabled) { status?.text = "NFC este oprit în telefon."; ui.put(settings!!, ui.button("Deschide setările NFC") { a.startActivity(Intent(Settings.ACTION_NFC_SETTINGS)) }); return }
        if (!on) runCatching { nfc.enableReaderMode(a, { t -> val s = runCatching { read(t) }.onFailure { AppLog.problem("NFC", "Citire eșuată: ${it.javaClass.simpleName}") }.getOrNull(); a.runOnUiThread { show(s) } },
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NFC_BARCODE, null); on = true; AppLog.note("NFC", "Citire pornită") }.onFailure { status?.text = "NFC indisponibil: ${it.message ?: it.javaClass.simpleName}"; return }
        status?.text = "Ține cardul sau eticheta lipită de spatele telefonului, în partea de sus."
    }
    private fun read(t: Tag): Seen { val tech = t.techList.map { it.substringAfterLast('.') }.toSet(); val nfcA = NfcA.get(t); val ndef = Ndef.get(t); val light = MifareUltralight.get(t)
        val family = NfcRead.family(tech, nfcA?.sak?.toInt(), when (light?.type) { MifareUltralight.TYPE_ULTRALIGHT_C -> "MIFARE Ultralight C"; else -> null })
        val facts = linkedMapOf<String, String>(); facts["Tehnologii"] = tech.joinToString()
        ndef?.let { facts["Format"] = when (it.type) { Ndef.NFC_FORUM_TYPE_1 -> "NFC Forum tip 1"; Ndef.NFC_FORUM_TYPE_2 -> "NFC Forum tip 2"; Ndef.NFC_FORUM_TYPE_3 -> "NFC Forum tip 3"; Ndef.NFC_FORUM_TYPE_4 -> "NFC Forum tip 4"; Ndef.MIFARE_CLASSIC -> "NDEF pe MIFARE Classic"; else -> "NDEF" }; facts["Capacitate"] = "${it.maxSize} octeți"; facts["Protejată la scriere"] = if (it.isWritable) "nu" else "da" }
        MifareClassic.get(t)?.let { facts["Memorie"] = "${it.size} octeți • ${it.sectorCount} sectoare" }
        val items = ndef?.cachedNdefMessage?.let { NfcRead.parse(it.toByteArray()) }.orEmpty()
        return Seen(System.currentTimeMillis(), family, t.id?.joinToString(":") { "%02X".format(it) }.orEmpty(), facts, items) }
    private fun show(s: Seen?) { if (closed) return; if (s == null) { status?.text = "Cardul s-a mișcat sau nu a putut fi citit. Încearcă din nou, ținându-l nemișcat."; return }
        AppLog.note("NFC", "Citit: ${s.family.substringBefore(" –")} • ${s.items.size} înregistrări"); seen.add(0, s); while (seen.size > 10) seen.removeAt(10); status?.text = "Citit. Poți apropia alt card."; draw() }
    private fun draw() { val out = list ?: return; out.removeAllViews()
        seen.forEachIndexed { n, s -> val c = ui.card(out, s.family); look.note(c, (if (n == 0) "Ultimul citit • " else "") + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(s.at)))
            if (s.items.isEmpty()) look.note(c, "Fără text sau link public. Este normal pentru carduri bancare, acte și cartele de acces.")
            for (i in s.items) { look.fact(c, i.kind, i.text); i.link?.let { l -> ui.put(c, ui.button("Deschide linkul") { AlertDialog.Builder(a).setTitle("Deschizi acest link?").setMessage("$l\n\nEtichetele pot fi înlocuite de oricine. Deschide numai dacă recunoști adresa.").setNegativeButton("Renunță", null).setPositiveButton("Deschide") { _, _ -> runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l))) }.onFailure { Notice.makeText(a, "Nicio aplicație nu poate deschide linkul", Notice.LENGTH_LONG).show() } }.show() }, 5) } }
            s.facts.forEach { (k, v) -> look.fact(c, k, v) }; look.fact(c, "Număr (UID)", s.number); if (s.number.startsWith("08:") && s.number.length == 11) look.note(c, "Numărul care începe cu 08 este ales la întâmplare la fiecare citire; nu identifică acest card.") } }
    override fun pause() { if (on) { on = false; runCatching { adapter?.disableReaderMode(a) } } }
    override fun close() { pause(); closed = true; seen.clear(); status = null; list = null; settings = null }
}
