package ro.radioiot.control

/** What a mesh node says about its radio, in one form for MeshCore and Meshtastic. Only numbers: no names, texts, keys or places. */
internal class MeshHealth(
    /** Radio noise in dBm. */
    val noise: Int? = null,
    /** Median SNR in dB of what is heard, and how many values it comes from. */
    val snr: Double? = null, val heard: Int = 0,
    /** Occupied channel and own transmission, percent; [txHour] tells that the second one is for the last hour, otherwise since the start. */
    val busy: Double? = null, val tx: Double? = null, val txHour: Boolean = false,
    /** Every packet received, the broken ones included. */
    val received: Long? = null, val broken: Long? = null, val sent: Long? = null, val double: Long? = null, val relayed: Long? = null, val dropped: Long? = null,
    /** Own direct messages of the last day with a known end, and those without a confirmation. */
    val asked: Int = 0, val silent: Int = 0,
    val drift: Long? = null, val battery: Int? = null
) {
    val brokenPct get() = if (received != null && broken != null && received > 0) broken * 100.0 / received else null

    fun text(): String { fun n(v: Double, d: Int = 1) = DiagText.n(v, d)
        return listOfNotNull(
            battery?.let { "baterie ≈$it%" }, noise?.let { "zgomot $it dBm" }, snr?.let { "SNR median ${n(it)} dB din $heard" }, busy?.let { "canal ocupat ${n(it)}%" },
            tx?.let { "emisie ${n(it)}% " + if (txHour) "în ultima oră" else "de la pornire" }, received?.let { "primite $it" + (brokenPct?.let { p -> ", stricate ${n(p)}%" } ?: "") }, sent?.let { "emise $it" },
            double?.let { "duble $it" }, relayed?.let { "repetate pentru alții $it" }, dropped?.takeIf { it > 0 }?.let { "aruncate $it" }, if (asked > 0) "mesaje directe neconfirmate $silent din $asked" else null,
            drift?.takeIf { kotlin.math.abs(it) >= 60 }?.let { "ceas decalat cu ${DiagText.duration(kotlin.math.abs(it))}" }).joinToString(" • ") }

    fun advice(name: String): List<Finding> { val f = ArrayList<Finding>(); fun n(v: Double) = DiagText.n(v, 0)
        // The limits of the channel are those of the Meshtastic firmware (airtime.h); MeshCore does not report this value.
        if (busy != null && busy >= 40) f += Finding(Level.CHECK, "$name: canal foarte ocupat, ${n(busy)}%", "Peste 40% firmware-ul Meshtastic amână și anunțul numelui, nu numai poziția și telemetria. Folosește o presetare mai rapidă sau rărește pachetele automate.")
        else if (busy != null && busy >= 25) f += Finding(Level.INFO, "$name: canal ocupat ${n(busy)}%", "Peste 25% firmware-ul Meshtastic amână de obicei poziția și telemetria automată.")
        if (tx != null && tx >= 10) f += Finding(Level.CHECK, "$name: emite ${n(tx)}% din timp", "În 869,4–869,65 MHz limita europeană este 10% dintr-o oră; în alte subbenzi este mai mică. Rărește mesajele automate.")
        brokenPct?.takeIf { received!! >= 50 && it >= 20 }?.let { f += Finding(Level.CHECK, "$name: ${n(it)}% dintre pachete sunt stricate", "Pot fi coliziuni, perturbații sau noduri cu alte setări radio. Încearcă antena în alt loc.") }
        if (dropped != null && dropped > 0) f += Finding(Level.CHECK, "$name: $dropped pachete aruncate", "Coada de emisie a nodului s-a umplut. Rărește mesajele.")
        if (asked >= 4 && silent * 2 >= asked) f += Finding(Level.CHECK, "$name: $silent din $asked mesaje directe fără confirmare", if (snr != null && snr < -10) "Semnalul auzit este slab. Mută antena mai sus sau caută un repetor mai apropiat." else "Destinatarul poate fi oprit sau drumul s-a schimbat. Caută din nou drumul până la el.")
        if (noise != null && noise > -95) f += Finding(Level.CHECK, "$name: zgomot radio mare, $noise dBm", "Îndepărtează nodul de surse de perturbații: încărcătoare, calculatoare, alte emițătoare.")
        if (drift != null && kotlin.math.abs(drift) >= 300) f += Finding(Level.CHECK, "$name: ceasul este decalat cu ${DiagText.duration(kotlin.math.abs(drift))}", if (drift < 0) "Mesajele pot apărea cu ora greșită. Potrivește ceasul din setările nodului." else "Ceasul nodului este înainte, deci mesajele pot apărea cu ora greșită.")
        if (battery != null && battery in 1..20) f += Finding(Level.CHECK, "Baterie slabă la un nod mesh: ≈$battery%", "Valoare estimată din tensiunea raportată de nod.")
        return f }

    companion object {
        const val DAY = 86_400_000L
        fun median(l: List<Double>): Double? = l.sorted().let { if (it.isEmpty()) null else (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

        fun of(n: MeshNode, now: Long): MeshHealth { val c = n.counters; val snr = n.chats.values.flatten().filter { !it.mine && now - it.at in 0..DAY }.mapNotNull { it.snr }
            val own = n.chats.filterKeys { it.startsWith("c:") }.values.flatten().filter { it.mine && now - it.at in 0..DAY && it.state in setOf(MeshMsg.DELIVERED, MeshMsg.SILENT) }
            val up = c["up"]?.takeIf { it >= 600 }; val bad = c["bad"]
            // MeshCore counts broken packets apart from the received ones.
            return MeshHealth(noise = c["noise"]?.toInt()?.takeIf { it != 0 }, snr = median(snr), heard = snr.size, tx = up?.let { u -> c["air"]?.let { it * 100.0 / u } }, received = c["rx"]?.let { it + (bad ?: 0) }, broken = bad, sent = c["tx"],
                asked = own.size, silent = own.count { it.state == MeshMsg.SILENT }, drift = n.clockDrift, battery = n.batteryMv.takeIf { it > 0 }?.let(MeshFrames::battery)) }

        fun of(n: MtNode, now: Long): MeshHealth { val me = n.peers[n.me]; val v = me?.numbers.orEmpty(); fun l(k: String) = v[k]?.toLong()
            val snr = n.peers.values.filter { it.num != n.me && it.hops == 0 && !it.mqtt && now - it.heard in 0..DAY }.mapNotNull { it.snr?.toDouble() }
            val own = n.chats.filterKeys { it.startsWith("n:") }.values.flatten().filter { it.mine && now - it.at in 0..DAY && (it.state == MtMsg.DELIVERED || it.state >= MtMsg.RELAYED && now - it.at > 120_000) }
            return MeshHealth(noise = v["noise"]?.toInt()?.takeIf { it != 0 }, snr = median(snr), heard = snr.size, busy = v["busy"], tx = v["air"], txHour = true, received = l("rx"), broken = l("bad"), sent = l("tx"), double = l("double"), relayed = l("relay"), dropped = l("dropped"),
                asked = own.size, silent = own.count { it.state != MtMsg.DELIVERED }, battery = me?.battery?.takeIf { it in 1..100 }) }
    }
}
