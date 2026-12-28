package ro.radioiot.control

import com.jcraft.jsch.*
import java.security.MessageDigest
import java.util.Base64

/** Questions for a board that already runs Linux. Everything is read without administrator rights; no serial number, address or name is asked. */
object BoardRemote {
    private const val HEAD = "PATH=\$PATH:/usr/sbin:/sbin:/opt/vc/bin; LC_ALL=C; export LC_ALL; s(){ echo \"@@\$1\"; }; "
    val look = HEAD + """
s model; tr -d '\0' < /proc/device-tree/model 2>/dev/null; echo
s revision; sed -n 's/^Revision[^:]*: *//p' /proc/cpuinfo
s system; sed -n 's/^PRETTY_NAME=//p' /etc/os-release | tr -d '"'; uname -r
s cores; nproc
s memory; sed -n 's/^\(MemTotal\|MemAvailable\|SwapFree\|SwapTotal\): *//p' /proc/meminfo
s uptime; cut -d' ' -f1 /proc/uptime
s load; cut -d' ' -f1 /proc/loadavg
s throttled; vcgencmd get_throttled 2>/dev/null
s temps; cat /sys/class/thermal/thermal_zone*/temp 2>/dev/null
s root; df -Pk / | tail -1 | tr -s ' ' | cut -d' ' -f2,4; sed -n 's/^[^ ]* \/ [^ ]* \([^ ]*\) .*/\1/p' /proc/mounts | tail -1
s kernel; (dmesg 2>/dev/null || journalctl -k -b --no-pager 2>/dev/null) | grep -v '^Hint' | wc -l
s diskerr; (dmesg 2>/dev/null || journalctl -k -b --no-pager 2>/dev/null) | grep -ciE 'I/O error|EXT4-fs error|mmc[0-9]+:.*(error|timeout|timed out)'
s undervolt; (dmesg 2>/dev/null || journalctl -k -b --no-pager 2>/dev/null) | grep -ciE 'under-?voltage'
s net; for d in /sys/class/net/*; do n=${'$'}{d##*/}; [ -e ${'$'}d/device ] || continue; t=eth; [ -d ${'$'}d/wireless -o -e ${'$'}d/phy80211 ] && t=wifi; echo ${'$'}t ${'$'}(cat ${'$'}d/operstate) ${'$'}(cat ${'$'}d/speed 2>/dev/null); done
s wifi; sed -n '3,${'$'}p' /proc/net/wireless 2>/dev/null | tr -s ' ' | sed 's/^ //' | cut -d' ' -f4
s bluetooth; ls /sys/class/bluetooth 2>/dev/null | grep -c '^hci[0-9]*${'$'}'
s video; cat /sys/class/drm/card*-HDMI*/status 2>/dev/null
s usb; ls -d /sys/bus/usb/devices/[0-9]*-[0-9]* 2>/dev/null | grep -vc ':'
s gpio; ls /dev/gpiochip* 2>/dev/null | wc -l
s end
""".trim().replace("\n", "; ")
    const val SECONDS = 40
    /** Full processor load for 40 seconds and a copy test in free memory. The temporary files live in memory only and are removed. */
    val effort = HEAD + """
F=/dev/shm/radioiot.${'$'}${'$'}; trap 'rm -f ${'$'}F.a ${'$'}F.b; kill ${'$'}P 2>/dev/null' EXIT HUP INT TERM PIPE; P=
t(){ T=${'$'}(cat /sys/class/thermal/thermal_zone*/temp 2>/dev/null | sort -n | tail -1); echo ${'$'}{T:--} ${'$'}(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq 2>/dev/null) ${'$'}(vcgencmd get_throttled 2>/dev/null); }
s heat; t
s memtest; M=${'$'}(sed -n 's/^MemAvailable: *\([0-9]*\).*/\1/p' /proc/meminfo); D=${'$'}(df -Pk /dev/shm | tail -1 | tr -s ' ' | cut -d' ' -f4); [ "${'$'}D" -lt "${'$'}M" ] && M=${'$'}D; K=${'$'}((M/4)); [ ${'$'}K -gt 262144 ] && K=262144; head -c ${'$'}{K}k /dev/urandom > ${'$'}F.a; A=${'$'}(md5sum < ${'$'}F.a); E=0; for i in 1 2 3; do cp ${'$'}F.a ${'$'}F.b; B=${'$'}(md5sum < ${'$'}F.b); [ "${'$'}A" = "${'$'}B" ] || E=${'$'}((E+1)); done; echo ${'$'}K ${'$'}E; rm -f ${'$'}F.a ${'$'}F.b
s heat; for i in ${'$'}(seq ${'$'}(nproc)); do timeout 40 sh -c 'while :; do :; done' & P="${'$'}P ${'$'}!"; done; for i in 1 2 3 4 5 6 7 8; do sleep 5; t; done; wait
s end
""".trim().replace("\n", "; ").replace("&;", "&")

    fun parse(text: String): Map<String, List<String>> { val m = LinkedHashMap<String, ArrayList<String>>(); var at = ""; text.lineSequence().forEach { val l = it.trim(); if (l.startsWith("@@")) { at = l.drop(2); m.getOrPut(at) { ArrayList() } } else if (l.isNotEmpty() && at.isNotEmpty()) m.getValue(at).add(l.take(200)) }; return m }
    private fun hex(s: String?) = s?.substringAfter("throttled=0x", "")?.trim()?.toLongOrNull(16)
    private fun degrees(l: List<String>) = l.mapNotNull { it.toDoubleOrNull() }.map { if (it > 1000) it / 1000 else it }.filter { it in 1.0..130.0 }.maxOrNull()
    private fun ro(x: Double) = "%.1f".format(java.util.Locale.ROOT, x).replace('.', ',')
    private fun kb(s: String?) = s?.substringBefore(' ')?.toLongOrNull()
    private fun gb(kb: Long) = if (kb >= 1 shl 20) ro(kb / 1048576.0) + " GB" else "${kb / 1024} MB"
    private fun power(b: Long?): List<Finding> = if (b == null) emptyList() else buildList {
        if (b and 1 != 0L) add(Finding(Level.BAD, "Tensiune prea mică chiar acum", "Folosește alimentatorul recomandat și un cablu scurt și gros.")) else if (b and 0x10000 != 0L) add(Finding(Level.CHECK, "Tensiunea a scăzut de la pornire", "Alimentatorul sau cablul nu face față la efort."))
        if (b and 0xe != 0L) add(Finding(Level.CHECK, "Procesorul este încetinit acum", "Din cauza temperaturii sau a tensiunii.")) else if (b and 0xe0000 != 0L) add(Finding(Level.INFO, "Procesorul a fost încetinit de la pornire", "Din cauza temperaturii sau a tensiunii."))
        if (b and 0xf000fL == 0L) add(Finding(Level.GOOD, "Alimentarea este bună", "Nicio cădere de tensiune și nicio încetinire de la pornire.")) }

    fun facts(m: Map<String, List<String>>): List<Pair<String, String>> { fun one(k: String): String { return m[k]?.firstOrNull().orEmpty() }; val mem = m["memory"].orEmpty()
        val up = one("uptime").toDoubleOrNull()?.toLong(); val root = one("root").split(' ').mapNotNull { it.toLongOrNull() }
        return listOf("Placa" to one("model"), "Revizie" to one("revision"), "Sistem" to one("system"), "Nucleu" to m["system"]?.getOrNull(1).orEmpty(), "Nuclee procesor" to one("cores"), "Memorie" to (kb(mem.getOrNull(0))?.let { t -> gb(t) + (kb(mem.getOrNull(1))?.let { ", liberă ${gb(it)}" } ?: "") } ?: ""),
            "Temperatură" to (degrees(m["temps"].orEmpty())?.let { ro(it) + " °C" } ?: ""), "Spațiu liber" to (if (root.size == 2) "${gb(root[1])} din ${gb(root[0])}" else ""), "Pornită de" to (up?.let { if (it < 7200) "${it / 60} minute" else if (it < 172800) "${it / 3600} ore" else "${it / 86400} zile" } ?: ""),
            "Dispozitive USB" to one("usb"), "Cipuri GPIO" to one("gpio")).filter { it.second.isNotEmpty() } }

    fun findings(m: Map<String, List<String>>): List<Finding> { fun num(k: String): Long? { return m[k]?.firstOrNull()?.toLongOrNull() }; return buildList {
        add(Finding(Level.GOOD, "Procesorul și rețeaua funcționează", "Placa a pornit sistemul și răspunde prin rețea."))
        val bits = hex(m["throttled"]?.firstOrNull()); addAll(power(bits)); if (bits == null && (num("undervolt") ?: 0) > 0) add(Finding(Level.CHECK, "Sistemul a notat tensiune scăzută", "Încearcă alt alimentator și alt cablu."))
        degrees(m["temps"].orEmpty())?.let { if (it >= 80) add(Finding(Level.CHECK, "Se încălzește mult: ${ro(it)} °C", "Verifică radiatorul și aerisirea.")) }
        val root = m["root"].orEmpty(); if (root.getOrNull(1)?.split(',')?.contains("ro") == true) add(Finding(Level.CHECK, "Sistemul este numai pentru citire", "Se întâmplă după erori pe card. Unele sisteme sunt făcute special așa."))
        root.firstOrNull()?.split(' ')?.mapNotNull { it.toLongOrNull() }?.let { if (it.size == 2 && it[0] > 0 && it[1] * 100 / it[0] < 5) add(Finding(Level.CHECK, "Cardul este aproape plin", "Eliberează spațiu; sistemul poate să nu mai pornească.")) }
        if ((num("kernel") ?: 0) < 50) add(Finding(Level.INFO, "Jurnalul sistemului nu poate fi citit", "Contul folosit nu are voie. Erorile cardului nu au putut fi căutate."))
        else if ((num("diskerr") ?: 0) > 0) add(Finding(Level.BAD, "Erori la card sau disc: ${num("diskerr")}", "Copiază datele importante și încearcă alt card. Dacă erorile rămân cu un card bun, problema poate fi în mufă sau în placă.")) else add(Finding(Level.GOOD, "Nicio eroare la card de la pornire", ""))
        val net = m["net"].orEmpty().map { it.split(' ') }; val eth = net.filter { it[0] == "eth" }; val wifi = net.filter { it[0] == "wifi" }
        if (eth.isNotEmpty()) { val on = eth.firstOrNull { it.getOrNull(1) == "up" }; add(if (on != null) Finding(Level.GOOD, "Rețeaua prin cablu merge", on.getOrNull(2)?.toIntOrNull()?.takeIf { it > 0 }?.let { "Viteză: $it Mbit/s." } ?: "") else Finding(Level.INFO, "Placa de rețea există, dar cablul nu este legat", "")) }
        if (wifi.isNotEmpty()) { val on = wifi.any { it.getOrNull(1) == "up" }; val q = m["wifi"]?.firstOrNull()?.trimEnd('.')?.toIntOrNull(); add(if (on) Finding(Level.GOOD, "Wi-Fi merge", q?.takeIf { it in -110..-1 }?.let { "Semnal: $it dBm." } ?: "") else Finding(Level.INFO, "Wi-Fi există, dar nu este conectat", "")) } else add(Finding(Level.INFO, "Sistemul nu vede Wi-Fi", "Normal dacă modelul nu are Wi-Fi sau este oprit din configurare."))
        add(if ((num("bluetooth") ?: 0) > 0) Finding(Level.GOOD, "Sistemul vede cipul Bluetooth", "") else Finding(Level.INFO, "Sistemul nu vede Bluetooth", "Normal dacă modelul nu are Bluetooth sau este oprit din configurare."))
        m["video"]?.takeIf { it.isNotEmpty() }?.let { add(if ("connected" in it) Finding(Level.GOOD, "HDMI vede un ecran", "") else Finding(Level.INFO, "HDMI: niciun ecran legat", "")) }
    } }
    fun effortFindings(m: Map<String, List<String>>): List<Finding> { val rows = m["heat"].orEmpty().map { it.split(' ') }; val heat = rows.mapNotNull { it.firstOrNull()?.let { x -> degrees(listOf(x)) } }; return buildList {
        m["memtest"]?.firstOrNull()?.split(' ')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 2 && it[0] > 0 }?.let { (k, e) -> add(if (e == 0L) Finding(Level.GOOD, "Memoria încercată este bună: ${gb(k)}", "Am scris și comparat de trei ori o parte din memoria liberă, nu toată memoria.") else Finding(Level.BAD, "Memoria a dat valori greșite", "$e din 3 comparații au ieșit diferit. Repetă cu alt alimentator; dacă rămâne, memoria plăcii este defectă.")) }
        val done = "end" in m; if (heat.size >= 2) { val top = heat.max(); add(Finding(if (top >= 80) Level.CHECK else Level.GOOD, "La efort: ${ro(heat.first())} → ${ro(top)} °C", if (top >= 80) "Are nevoie de radiator sau ventilator." else "Temperatura este în limite normale.")) }
        addAll(power(hex(rows.lastOrNull()?.lastOrNull())).filter { it.level != Level.GOOD }); add(if (done) Finding(Level.GOOD, "A rezistat la efort $SECONDS de secunde", "") else Finding(Level.CHECK, "Proba de efort nu s-a terminat", "Placa a încetat să răspundă sau legătura s-a pierdut."))
    } }
}

class BoardKeyException(val fingerprint: String, val changed: Boolean) : Exception(if (changed) "Cheia plăcii s-a schimbat" else "Placă nouă")

/** One SSH command with the password typed now. The key of the board must be accepted by the owner before the password is sent. */
class BoardSsh(private val host: String, private val port: Int, private val user: String, private val password: ByteArray, private val known: String?) {
    @Volatile private var session: Session? = null; @Volatile private var stopped = false
    fun stop() { stopped = true; runCatching { session?.disconnect() } }
    private inner class Keys : HostKeyRepository { var seen = ""; var type = ""
        override fun check(h: String?, key: ByteArray): Int { seen = fingerprint(key); return if (known == null) HostKeyRepository.NOT_INCLUDED else if (known == seen) HostKeyRepository.OK else HostKeyRepository.CHANGED }
        override fun add(k: HostKey?, ui: UserInfo?) {}; override fun remove(h: String?, t: String?) {}; override fun remove(h: String?, t: String?, k: ByteArray?) {}
        override fun getKnownHostsRepositoryID() = "radio-iot"; override fun getHostKey(): Array<HostKey> = emptyArray(); override fun getHostKey(h: String?, t: String?): Array<HostKey> = emptyArray() }
    fun run(command: String, seconds: Int, progress: (String) -> Unit = {}): String {
        val j = JSch(); val keys = Keys(); j.hostKeyRepository = keys; val s = j.getSession(user, host, port); session = s
        try { s.setPassword(password); s.setConfig("StrictHostKeyChecking", "yes"); s.setConfig("PreferredAuthentications", "password,keyboard-interactive"); s.setConfig("MaxAuthTries", "1"); s.userInfo = Typed(password)
            try { s.connect(8000) } catch (e: JSchException) { if (keys.seen.isNotEmpty() && keys.seen != known) throw BoardKeyException(keys.seen, known != null); throw e }
            if (stopped) error("Oprit"); s.timeout = 15000; s.serverAliveInterval = 5000
            val c = s.openChannel("exec") as ChannelExec; c.setCommand("sh -c " + quote(command)); c.setInputStream(null); val input = c.inputStream; c.connect(8000); val out = StringBuilder(); val b = ByteArray(4096); val end = System.nanoTime() + seconds * 1_000_000_000L
            while (true) { while (input.available() > 0) { val n = input.read(b); if (n < 0) break; out.append(String(b, 0, n, Charsets.UTF_8)); progress(out.toString()); check(out.length < 200_000) { "Răspuns prea lung" } }
                if (c.isClosed && input.available() == 0) break; if (stopped) error("Oprit"); check(s.isConnected) { "Legătura s-a întrerupt" }; check(System.nanoTime() < end) { "Placa nu a terminat la timp" }; Thread.sleep(80) }
            return out.toString()
        } finally { runCatching { s.disconnect() }; session = null }
    }
    private class Typed(val p: ByteArray) : UserInfo, UIKeyboardInteractive { override fun getPassphrase(): String? = null; override fun getPassword() = String(p, Charsets.UTF_8); override fun promptPassword(m: String?) = true; override fun promptPassphrase(m: String?) = false; override fun promptYesNo(m: String?) = false; override fun showMessage(m: String?) {}
        override fun promptKeyboardInteractive(d: String?, n: String?, i: String?, prompt: Array<String>, echo: BooleanArray): Array<String>? = if (prompt.size == 1 && !echo[0]) arrayOf(String(p, Charsets.UTF_8)) else null }
    companion object {
        fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
        fun fingerprint(key: ByteArray) = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))
        fun target(text: String): Pair<String, Int>? { val t = text.trim(); val m = Regex("([A-Za-z0-9][A-Za-z0-9.-]{0,252})(?::([0-9]{1,5}))?").matchEntire(t) ?: return null; val p = m.groupValues[2].ifEmpty { "22" }.toInt(); return if (p in 1..65535) m.groupValues[1] to p else null }
        fun explain(e: Throwable): String { val t = (e.message.orEmpty() + " " + e.cause?.message.orEmpty()).lowercase(); return when {
            "auth" in t -> "Utilizatorul sau parola nu sunt bune, ori placa acceptă numai cheie SSH."
            "refused" in t -> "Placa răspunde, dar SSH este oprit. Pe Raspberry Pi OS se pornește din raspi-config sau din Raspberry Pi Imager."
            "timeout" in t || "timed out" in t || "socket is not established" in t -> "Nu răspunde nimeni la această adresă. Verifică adresa și dacă telefonul este în aceeași rețea."
            "unknownhost" in t || "resolve" in t || "no address" in t || "name or service" in t -> "Numele nu a fost găsit în rețea. Scrie adresa IP."
            "unreachable" in t || "no route" in t -> "Nu există drum până la această adresă."
            "algorithm negotiation" in t -> "Placa folosește o variantă SSH pe care aplicația nu o are."
            else -> e.message?.take(160) ?: "Eroare necunoscută" } }
    }
}
