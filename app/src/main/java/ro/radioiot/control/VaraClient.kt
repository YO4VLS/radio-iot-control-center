package ro.radioiot.control

import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale
import java.util.concurrent.Executors

/** TCP client for a VARA modem running on a computer. Follows "VARA Protocol Native TNC Commands" (EA5HVK, 13 Feb 2022).
 * VARA itself is a closed Windows modem and is not part of this app. The link is unencrypted: trusted local network only.
 */
class VaraClient(private val event: (String) -> Unit, private val data: (String) -> Unit) {
    enum class Kind(val label: String) { HF("VARA HF"), FM("VARA FM"), SAT("VARA SAT") }
    companion object {
        private val call = Regex("[A-Z0-9]{3,7}(-([1-9]|1[0-5]|T|R))?")
        fun validCall(s: String) = call.matches(s) && s.any { it.isDigit() } && s.any { it.isLetter() }
        private fun need(s: String): String { val c = s.trim().uppercase(Locale.ROOT); require(validCall(c)) { "Indicativ invalid: $s" }; return c }
        /** Setup sent after connecting. Listening is optional because LISTEN ON lets others start your transmitter. */
        fun setup(kind: Kind, own: String, bandwidth: Int, listen: Boolean) = buildList {
            add("MYCALL ${need(own)}"); add("COMPRESSION TEXT")
            if (kind == Kind.HF) { require(bandwidth in listOf(500, 2300, 2750)) { "Lățime de bandă 500, 2300 sau 2750 Hz" }; add("BW$bandwidth") }
            if (kind != Kind.FM) add("P2P SESSION")
            add(if (listen) "CHAT ON" else "CHAT OFF"); add(if (listen) "LISTEN ON" else "LISTEN OFF")
        }
        fun connect(kind: Kind, own: String, to: String, via: List<String> = emptyList()): String {
            require(via.isEmpty() || kind == Kind.FM && via.size <= 2) { "Digipeaterele (maximum 2) sunt disponibile numai la VARA FM" }
            return "CONNECT ${need(own)} ${need(to)}" + if (via.isEmpty()) "" else via.joinToString(" ", " via ") { need(it) }
        }
        fun explain(line: String): String? { val p = line.split(' '); return when {
            line == "IAMALIVE" || line == "OK" || p[0] == "BUFFER" -> null
            p[0] == "CONNECTED" -> "Legătură stabilită: ${p.drop(1).joinToString(" ")}"; line == "DISCONNECTED" -> "Legătură închisă"
            line == "PTT ON" -> "VARA emite"; line == "PTT OFF" -> "VARA a terminat emisia"; line == "BUSY ON" -> "Canal ocupat"; line == "BUSY OFF" -> "Canal liber"
            line == "PENDING" -> "Cerere de conectare detectată"; line == "CANCELPENDING" -> "Cererea de conectare nu s-a finalizat"; line == "WRONG" -> "VARA a refuzat comanda"
            line == "MISSING SOUNDCARD" -> "Placa de sunet a calculatorului nu mai răspunde; repornește calculatorul"; line == "LINK UNREGISTERED" -> "Corespondent fără licență VARA (viteză limitată)"; line == "LINK REGISTERED" -> "Corespondent cu licență VARA"
            p[0] == "SN" -> "Raport semnal/zgomot ${p.getOrElse(1) { "" }} dB"; p[0] == "CQFRAME" -> "CQ recepționat: ${p.drop(1).joinToString(" ")}"; else -> line } }
    }
    @Volatile private var closed = false
    val alive get() = !closed
    @Volatile var linked = false; private set
    @Volatile var ready = false; private set
    @Volatile var buffer = 0; private set
    private var command: Socket? = null; private var stream: Socket? = null
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "VARA-TX").apply { isDaemon = true } }

    fun open(host: String, port: Int, setup: List<String>) {
        require(host.isNotBlank() && port in 1..65534) { "Adresă sau port invalid" }
        Thread({
            try {
                val c = Socket(); command = c; c.connect(InetSocketAddress(host.trim(), port), 6000); if (closed) { c.close(); return@Thread }
                val d = Socket(); stream = d; d.connect(InetSocketAddress(host.trim(), port + 1), 6000); if (closed) { d.close(); return@Thread }
                c.tcpNoDelay = true; c.soTimeout = 150_000; ready = true; event("Conectat la modemul VARA"); setup.forEach { send(it) }
                Thread({ runCatching { val b = ByteArray(4096); while (!closed) { val n = d.getInputStream().read(b); if (n < 0) break; data(String(b, 0, n, Charsets.UTF_8)) } } }, "VARA-DATA").apply { isDaemon = true; start() }
                commands(c.getInputStream()); if (!closed) event("Modemul VARA a închis conexiunea")
            } catch (e: java.net.SocketTimeoutException) { if (!closed) event(if (ready) "Fără semnal de la VARA de peste 2 minute" else "VARA nu răspunde la această adresă") }
            catch (e: Exception) { if (!closed) event("VARA: ${e.message}") } finally { close() }
        }, "VARA-CMD").apply { isDaemon = true; start() }
    }
    private fun commands(input: InputStream) { val line = StringBuilder()
        while (!closed) { val b = input.read(); if (b < 0) return; if (b != 13) { if (b != 10) line.append(b.toChar()); require(line.length < 1000) { "Răspuns VARA invalid" }; continue }
            val s = line.toString().trim(); line.clear(); if (s.isEmpty()) continue
            if (s.startsWith("CONNECTED ")) linked = true; if (s == "DISCONNECTED") { linked = false; buffer = 0 }; if (s.startsWith("BUFFER ")) buffer = s.substring(7).trim().toIntOrNull() ?: 0
            explain(s)?.let { event(it) } } }
    fun send(cmd: String) { require(cmd.none { it == '\r' || it == '\n' }); val c = command; if (!ready || c == null) { event("Conectează întâi modemul VARA"); return }; write { c.getOutputStream().write("$cmd\r".toByteArray(Charsets.US_ASCII)) } }
    fun text(s: String) { val d = stream; if (!linked || d == null) { event("Nu există legătură radio"); return }; write { d.getOutputStream().write(s.toByteArray(Charsets.UTF_8)) } }
    private fun write(action: () -> Unit) { runCatching { writer.execute { runCatching(action).onFailure { if (!closed) { event("Trimitere eșuată: ${it.message}"); close() } } } } }
    fun close() { if (closed) return; closed = true; ready = false; linked = false; writer.shutdown(); listOf(stream, command).forEach { runCatching { it?.close() } } }
}
