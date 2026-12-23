package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.ConnectivityManager
import android.widget.ScrollView
import org.json.JSONObject
import java.util.Locale

/** The same inventory as in "Echipamente", reachable from the scans. */
interface OwnInventory {
    fun name(address: String): String?
    fun save(name: String, type: String, address: String, notes: String)
    fun remove(address: String)
    object None : OwnInventory { override fun name(address: String): String? = null; override fun save(name: String, type: String, address: String, notes: String) {}; override fun remove(address: String) {} }
}
object OwnDialog {
    fun show(a: Activity, inv: OwnInventory, title: String, suggested: String, type: String, address: String, notes: String, warning: String = "", changed: () -> Unit) {
        val ui = PanelUi(a); val form = PanelForm(a, ui); val old = inv.name(address); val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }
        val n = form.field(old ?: suggested).apply { tag = "own:name" }; val t = form.field(type)
        ui.labeled(box, "Numele pe care îl vezi tu", n); ui.labeled(box, "Ce este", t); ui.put(box, ui.text("Adresă: $address", 12f), 4); if (warning.isNotBlank()) ui.put(box, ui.text(warning, 13f).apply { setTextColor(AppTheme.palette.warn) }, 4)
        ui.put(box, ui.text("Se păstrează numai pe telefon, în Echipamente.", 12f), 4)
        val b = AlertDialog.Builder(a).setTitle(title).setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Renunță", null)
            .setPositiveButton("Salvează") { _, _ -> inv.save(n.text.toString().trim().take(80).ifBlank { type }, t.text.toString().trim().take(80), address, notes); changed() }
        if (old != null) b.setNeutralButton("Nu este al meu") { _, _ -> inv.remove(address); changed() }
        b.show()
    }
}

/** Remembers what earlier scans found, so that something new stands out. The first scan of a place is the starting point. */
class SeenDevices(private val ids: MutableMap<String, Long> = linkedMapOf(), private val names: MutableMap<String, String> = linkedMapOf()) {
    val empty get() = ids.isEmpty() && names.isEmpty()
    data class Item(val ip: String, val name: String, val mac: String)
    private fun keys(i: Item) = listOfNotNull(i.mac.lowercase(Locale.ROOT).takeIf { it.isNotBlank() }?.let { "mac:$it" }, i.name.trim().lowercase(Locale.ROOT).takeIf { it.isNotBlank() }?.let { "name:$it" })
    /** A MAC or a name says more than an address, which the router may give to another device later. */
    fun known(i: Item): Boolean { if (keys(i).any { it in ids }) return true; val before = names[i.ip] ?: return false; return before.isBlank() || i.name.isBlank() || before.equals(i.name.trim(), true) }
    /** Stores a finished scan. New entries get [now], those of the first scan get zero. */
    fun learn(l: List<Item>, now: Long) { val first = empty
        for (i in l) { val old = known(i); val t = if (first) 0L else keys(i).mapNotNull { ids[it] }.minOrNull() ?: if (old) ids["ip:${i.ip}"] ?: 0L else now
            (keys(i).ifEmpty { listOf("ip:${i.ip}") }).forEach { ids.putIfAbsent(it, t) }; if (i.ip.isNotBlank() && (i.name.isNotBlank() || i.ip !in names)) names[i.ip] = i.name.trim() }
        while (ids.size > 3000) ids.remove(ids.keys.first()); while (names.size > 1000) names.remove(names.keys.first()) }
    /** When it was first seen, or null for anything known since the first scan. */
    fun since(i: Item): Long? = (keys(i).mapNotNull { ids[it] }.minOrNull() ?: ids["ip:${i.ip}"])?.takeIf { it > 0 }
    fun fresh(i: Item, now: Long) = since(i)?.let { now - it < 24 * 3_600_000L } == true
    fun encode(): String = JSONObject().put("ids", JSONObject(ids as Map<*, *>)).put("ips", JSONObject(names as Map<*, *>)).toString()
    companion object {
        const val PREFS = "seen-devices-v1"
        fun decode(s: String?): SeenDevices = runCatching { val o = JSONObject(s!!); val i = o.getJSONObject("ids"); val n = o.getJSONObject("ips"); SeenDevices(i.keys().asSequence().associateWithTo(linkedMapOf()) { i.getLong(it) }, n.keys().asSequence().associateWithTo(linkedMapOf()) { n.getString(it) }) }.getOrDefault(SeenDevices())
        fun load(c: Context, key: String) = decode(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null))
        fun save(c: Context, key: String, s: SeenDevices) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, s.encode()).apply()
        /** Bluetooth addresses that stay the same: a known maker prefix, or the "static random" type. Private ones change every few minutes. */
        fun lasting(address: String, maker: Boolean) = maker || (address.substringBefore(':').toIntOrNull(16) ?: 0) shr 6 == 3
    }
}

/** Neighbour lists copied from a computer: Windows and macOS "arp -a", Linux "ip neigh". */
object BehindHost {
    data class Entry(val ip: String, val mac: String)
    private val ipRx = Regex("(?<![0-9.])([0-9]{1,3}(?:[.][0-9]{1,3}){3})(?![0-9.])"); private val macRx = Regex("(?<![0-9A-Fa-f:-])([0-9A-Fa-f]{1,2}(?:[:-][0-9A-Fa-f]{1,2}){5})(?![0-9A-Fa-f:-])")
    fun parse(text: String): List<Entry> = text.lines().mapNotNull { line -> val ip = ipRx.find(line)?.value ?: return@mapNotNull null; val m = macRx.find(line)?.value ?: return@mapNotNull null
        val mac = m.split(':', '-').joinToString(":") { it.padStart(2, '0') }.uppercase(Locale.ROOT); val n = LanDiscovery.ipValue(ip) ?: return@mapNotNull null
        // Group and broadcast addresses are not devices.
        if (!LanDiscovery.privateIp(n) || mac == "00:00:00:00:00:00" || mac.take(2).toInt(16) and 1 == 1) null else Entry(ip, mac) }.distinct().take(300)
    fun encode(l: List<Entry>) = l.joinToString("\n") { "${it.ip} ${it.mac}" }
    /** Only addresses outside the scanned network are behind that computer; the others are ordinary neighbours. */
    fun split(l: List<Entry>, scanned: Set<String>, host: String) = l.filter { it.ip != host }.partition { it.ip !in scanned }
}

/** One network the phone can scan, named the way the user knows it. */
data class LanChoice(val cidr: String, val title: String, val detail: String, val rank: Int)
object LanChoices {
    /** Interfaces that serve other devices have no Android network of their own, which tells them from a Wi-Fi connection. */
    fun shared(name: String) = when { name.startsWith("swlan") || name.startsWith("ap") || name.startsWith("softap") || name.startsWith("wlan") || name.startsWith("wifi_br") -> "Hotspotul creat de acest telefon"
        name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("ncm") -> "Internet dat prin cablu USB"; name.startsWith("bt-pan") || name.startsWith("bnep") -> "Internet dat prin Bluetooth"; else -> null }
    fun title(label: String, name: String, own: Boolean, ssid: String, hotspot: String): Pair<String, Int>? = when {
        own && label == "Wi-Fi client" -> ("Wi-Fi: " + ssid.ifBlank { "rețeaua la care ești conectat" }) to 0
        own && label == "Ethernet" -> "Cablu de rețea (Ethernet)" to 1
        own && label == "Bluetooth PAN" -> "Rețea prin Bluetooth" to 4
        own -> null
        else -> shared(name)?.let { if ("Hotspot" in it) (it + if (hotspot.isBlank()) "" else ": $hotspot") to 2 else it to 3 }
    }
    @Suppress("DEPRECATION")
    fun ssid(c: Context) = runCatching { c.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java).connectionInfo?.ssid.orEmpty().trim('"').takeIf { it.isNotBlank() && !it.equals("<unknown ssid>", true) && it != "0x" } }.getOrNull().orEmpty()
    fun hotspot(c: Context) = c.getSharedPreferences("network-labels", Context.MODE_PRIVATE).getString("hotspot-name", "").orEmpty()
    @Suppress("DEPRECATION")
    fun list(c: Context, cm: ConnectivityManager, l: List<LocalAddress>): List<LanChoice> { val owned = cm.allNetworks.mapNotNull { cm.getLinkProperties(it)?.interfaceName }.toSet(); val wifi = ssid(c); val hot = hotspot(c)
        return l.mapNotNull { a -> val cidr = LanDiscovery.suggested(a) ?: return@mapNotNull null; val (t, r) = title(InterfaceIdentity.describe(cm, a.name).label, a.name, a.name in owned, wifi, hot) ?: return@mapNotNull null
            LanChoice(cidr, t, "$cidr • telefonul are ${a.address}", r) }.distinctBy { it.cidr }.sortedBy { it.rank } }
}
