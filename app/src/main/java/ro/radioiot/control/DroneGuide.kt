package ro.radioiot.control

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.LinearLayout

/** What a phone can and cannot learn about each kind of drone, and where the official warnings are. */
class DroneGuide(private val a: Activity, private val ui: PanelUi) {
    fun render(c: LinearLayout) {
        val war = ui.foldCard(c, "Drone militare și zone de conflict", "drone-war")
        ui.put(war, ui.text("Telefonul nu poate găsi drone militare: ele nu transmit Remote ID, iar un receptor obișnuit nu le poate deosebi de alte semnale. „Nicio dronă” în căutarea de sus nu înseamnă cer liber.", 14f).apply { setTextColor(ui.fg) }, 8)
        ui.put(war, ui.text("Te anunță autoritățile:\n• România: RO-Alert, direct pe telefon, prin rețeaua mobilă.\n• Ucraina: harta alertelor aeriene, mai jos.\n• Alte țări: alertele de urgență ale țării ajung pe telefon prin rețeaua mobilă, dacă sunt pornite și telefonul le suportă.\n\nDacă auzi sau vezi o dronă ori primești o alertă: intră într-un adăpost sau rămâi în casă, departe de geamuri. Nu te apropia de resturi și sună la 112.", 14f), 8)
        ui.rows(war, listOf(ui.button("Alertele din telefon", ButtonKind.NORMAL) { phoneAlerts() }.apply { tag = "drone:alerts" }, ui.button("Harta alertelor din Ucraina", ButtonKind.NORMAL) { web("https://alerts.in.ua/") }.apply { tag = "drone:ua" }), 2, 4)
        val kinds = ui.foldCard(c, "Ce fel de drone există și ce se vede", "drone-kinds")
        listOf("Drone comerciale cu Remote ID" to "Se văd aici, cu poziție, înălțime și pilot, dacă transmit prin Bluetooth sau balize Wi-Fi.",
            "Drone comerciale vechi sau foarte ușoare" to "De obicei nu transmit Remote ID. Unele au rețea Wi-Fi proprie, care poate apărea la scanarea Wi-Fi.",
            "Drone FPV și construite acasă" to "Comandă pe 868/915 MHz sau 2,4 GHz și imagine pe 5,8 GHz. Cu HackRF se poate vedea activitate în bandă, dar nu că este o dronă.",
            "Drone profesionale" to "Pot avea Remote ID, dar legăturile lor sunt criptate.",
            "Aeromodele" to "Pot fi scutite de Remote ID în locurile autorizate.",
            "Drone militare" to "Nu se pot identifica cu telefonul. Urmează alertele oficiale.").forEach { (n, t) -> ui.put(kinds, ui.text(n, 15f, true), 0); ui.put(kinds, ui.text(t, 13f), 8) }
    }
    private fun web(u: String) { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }.onFailure { Notice.makeText(a, "Browser absent", Notice.LENGTH_SHORT).show() } }
    /** The page has no public name in Android and differs between makers; when it is missing, the path is told. */
    private fun phoneAlerts() { val tries = listOf(Intent().setClassName("com.google.android.cellbroadcastreceiver", "com.android.cellbroadcastreceiver.CellBroadcastSettings"), Intent().setClassName("com.android.cellbroadcastreceiver", "com.android.cellbroadcastreceiver.CellBroadcastSettings"))
        if (tries.none { runCatching { a.startActivity(it) }.isSuccess }) Notice.makeText(a, "Caută „alerte de urgență” în Setările Android.", Notice.LENGTH_LONG).show() }
}
