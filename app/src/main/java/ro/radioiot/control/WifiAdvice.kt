package ro.radioiot.control

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Conclusions drawn from beacon data only: nothing is sent and no network is joined. */
object WifiAdvice {
    data class Ap(val ssid: String, val bssid: String, val freq: Int, val center: Int, val width: Int, val dbm: Int, val caps: String, val load: Load? = null)
    /** What the router itself reports in the BSS Load element. */
    data class Load(val clients: Int, val busyPercent: Int)
    data class Choice(val label: String, val center: Int, val width: Int, val score: Double, val radar: Boolean = false)
    fun load(b: ByteArray): Load? = if (b.size < 5) null else Load((b[0].toInt() and 255) or ((b[1].toInt() and 255) shl 8), (b[2].toInt() and 255) * 100 / 255).takeIf { it.clients <= 2007 }
    fun level(dbm: Int) = when { dbm >= -55 -> 4; dbm >= -67 -> 3; dbm >= -75 -> 2; dbm >= -85 -> 1; else -> 0 }
    fun word(dbm: Int) = listOf("Foarte slab", "Slab", "Acceptabil", "Bun", "Excelent")[level(dbm)]
    fun use(dbm: Int) = listOf("conexiunea se poate întrerupe", "merg mesajele și paginile simple", "merg paginile și muzica; video cu întreruperi", "merg video și apelurile", "merge orice")[level(dbm)]
    private fun choices(band: Int) = when (band) {
        2 -> listOf(1, 6, 11).map { Choice("$it", 2407 + it * 5, 20, 0.0) }
        // European 5 GHz blocks of 80 MHz; from channel 52 the router must listen for radar first.
        5 -> listOf(36 to 48, 52 to 64, 100 to 112, 116 to 128).map { (a, b) -> Choice("$a–$b", 5000 + (a + b) / 2 * 5, 80, 0.0, a >= 52) }
        6 -> listOf(1 to 13, 17 to 29, 33 to 45, 49 to 61, 65 to 77, 81 to 93).map { (a, b) -> Choice("$a–$b", 5950 + (a + b) / 2 * 5, 80, 0.0) }
        else -> emptyList()
    }
    private fun crowd(center: Int, width: Int, aps: List<Ap>) = aps.sumOf { a -> val w = max(a.width, 20); val o = (min(center + width / 2.0, a.center + w / 2.0) - max(center - width / 2.0, a.center - w / 2.0)).coerceAtLeast(0.0) / min(width, w); o * 10.0.pow((a.dbm.coerceIn(-100, -20) + 100) / 10.0) }
    /** Quietest first. The user's own network is left out, since it moves together with the choice. */
    fun rank(band: Int, aps: List<Ap>, own: String = ""): List<Choice> { val others = aps.filter { own.isBlank() || it.ssid != own }
        return choices(band).map { it.copy(score = crowd(it.center, it.width, others)) }.sortedWith(compareBy<Choice> { it.score }.thenBy { it.radar }.thenBy { it.center }) }
    fun channelAdvice(band: Int, aps: List<Ap>, own: Ap?): String { val r = rank(band, aps, own?.ssid.orEmpty()); val best = r.firstOrNull() ?: return ""
        val radar = if (best.radar) " Routerul trebuie să permită canalele cu detecție radar (DFS)." else ""
        if (own == null) return "Cel mai liber acum: canalul ${best.label}.$radar"
        val now = crowd(own.center, if (band == 2) 20 else min(80, max(own.width, 20)), aps.filter { it.ssid != own.ssid })
        return if (now <= best.score * 2 + 100) "Canalul tău este potrivit; nu merită schimbat." else "Canalul tău este aglomerat. Mai liber: canalul ${best.label}.$radar" }
    /** Short warning, or null when nothing stands out in the announced settings. */
    fun risk(a: Ap): String? { val c = a.caps; return when {
        "WEP" in c -> "Criptare WEP, ușor de spart. Schimb-o."
        "WPA3" in c || "SAE" in c || "OWE" in c || "EAP" in c -> null
        "WPA-" in c && "WPA2" !in c && "RSN" !in c -> "WPA vechi. Alege WPA2 sau WPA3 în router."
        "PSK" !in c -> "Rețea deschisă: traficul necriptat poate fi văzut de alții."
        "WPS" in c -> "WPS este pornit; mai sigur este oprit."
        else -> null } }
    fun serious(a: Ap) = risk(a)?.let { !it.startsWith("WPS") } == true
    /** Same name with both open and protected access points: may be a misconfigured extender or a copy. */
    fun mixed(aps: List<Ap>): Set<String> = aps.filter { it.ssid.isNotBlank() }.groupBy { it.ssid }.filterValues { g -> val open = g.map { "PSK" !in it.caps && "SAE" !in it.caps && "EAP" !in it.caps && "WEP" !in it.caps && "OWE" !in it.caps }; true in open && false in open }.keys
    /** Networks with several access points or bands become one entry, strongest first. */
    fun group(aps: List<Ap>): List<List<Ap>> = aps.groupBy { it.ssid.ifBlank { it.bssid } }.values.map { g -> g.sortedByDescending { it.dbm } }.sortedByDescending { it[0].dbm }
}
