package ro.radioiot.control

import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipInputStream

/** What a file says about itself, read only from its content. [chips] is empty when the file does not name its processor; [whole] is null when nothing in it can confirm that it is complete. */
class FirmwareInfo(val title: String, val chips: Set<String> = emptySet(), val name: String = "", val version: String = "", val built: String = "", val whole: Boolean? = null, val notes: List<String> = emptyList(), val facts: List<Pair<String, String>> = emptyList())

/** A device that answered. [chip] is empty when it did not say it; [how] tells where the data comes from. */
class FirmwareSeen(val name: String, val chip: String, val version: String, val how: String)

/** Recognises firmware files. It only reads: nothing here can write to a device. Formats: Espressif esp_app_format.h and esp_app_desc.h, Microsoft UF2, dfu-util, hackrf_spiflash, Nordic DFU packages, egzumer fw-pack.py. */
object FirmwareFile {
    /** Longer files are recognised from their beginning only. */
    const val MOST = 32 * 1024 * 1024
    const val K5 = "Quansheng UV-K5"
    private val esp = mapOf(0 to "ESP32", 2 to "ESP32-S2", 5 to "ESP32-C3", 9 to "ESP32-S3", 12 to "ESP32-C2", 13 to "ESP32-C6", 16 to "ESP32-H2", 18 to "ESP32-P4", 20 to "ESP32-C61", 23 to "ESP32-C5")
    private val uf2 = mapOf(0x1c5f21b0 to "ESP32", 0xbfdd4eee.toInt() to "ESP32-S2", 0xc47e5767.toInt() to "ESP32-S3", 0xd42ba06c.toInt() to "ESP32-C3", 0x2b88d29c to "ESP32-C2", 0x540ddf62 to "ESP32-C6", 0x332726f6 to "ESP32-H2", 0x3d308e94 to "ESP32-P4",
        0xada52840.toInt() to "nRF52840", 0x621e937a to "nRF52833", 0xe48bff56.toInt() to "RP2040", 0xe48bff59.toInt() to "RP2350", 0xe48bff5a.toInt() to "RP2350", 0xe48bff5b.toInt() to "RP2350")
    private val hackrf = listOf(1 to "HackRF Jawbreaker", 2 to "HackRF One", 4 to "rad1o", 8 to "HackRF One (r9)", 16 to "HackRF Pro")
    private val mask = ("4722c0525d574894b16060db6fe34c7cd84ad68b30ec25e04cd9007fbfe35405e93a976bb06e0cfbb11ae2c9c15647e9baf142b6675f0f96f7c93c841b26e14e" +
        "3b6f66e6a06ab0bfc6a5703aba189e271a535b71b1941e18f2d6810222fd5a2891dbba5d64c6fe86839c501c730311d6af30f42c77b27dbb3f29285722d6928b").chunked(2).map { it.toInt(16) }.toIntArray()

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 255
    private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun u32(b: ByteArray, i: Int) = u16(b, i) or (u16(b, i + 2) shl 16)
    private fun at(b: ByteArray, i: Int, s: String) = i >= 0 && i + s.length <= b.size && s.indices.all { b[i + it].toInt() == s[it].code }
    /** Text up to the first zero; anything unprintable is left out. */
    private fun text(b: ByteArray, i: Int, n: Int) = if (i < 0 || i + n > b.size) "" else (i until i + n).map { u8(b, it) }.takeWhile { it != 0 }.filter { it in 32..126 }.joinToString("") { it.toChar().toString() }.trim()
    private fun hex(v: Int) = "0x%08X".format(Locale.ROOT, v)

    /** [b] is the file, or its first [MOST] bytes when it is longer than that; [size] is its real length. */
    fun read(b: ByteArray, size: Long = b.size.toLong()): FirmwareInfo {
        if (b.size < 16) return FirmwareInfo("Fișier gol sau prea scurt", whole = false)
        val cut = size > b.size
        return web(b) ?: uf2(b, cut) ?: dfu(b, cut) ?: hack(b, 0) ?: espFile(b, cut) ?: zip(b, cut) ?: k5(b, cut) ?: intelHex(b, cut) ?: other(b)
            ?: FirmwareInfo("Format necunoscut", notes = listOf("Fișierul nu spune pentru ce aparat este. Poate fi criptat sau poate avea un format al producătorului, ca fișierele BTF pentru Radtel."))
    }

    private fun web(b: ByteArray): FirmwareInfo? { val s = String(b, 0, minOf(b.size, 400), Charsets.ISO_8859_1).trimStart('\u00ef', '\u00bb', '\u00bf', ' ', '\r', '\n', '\t').lowercase(Locale.ROOT)
        return if (s.startsWith("<!doctype html") || s.startsWith("<html")) FirmwareInfo("Pagină web, nu firmware", whole = false, notes = listOf("Descărcarea a salvat pagina site-ului. Descarcă din nou fișierul.")) else null }

    private fun uf2(b: ByteArray, cut: Boolean): FirmwareInfo? { if (u32(b, 0) != 0x0a324655 || b.size < 512) return null
        val blocks = HashMap<Int, HashSet<Int>>(); val totals = HashMap<Int, Int>(); var bad = b.size % 512 != 0 && !cut; var low = Int.MAX_VALUE.toLong() * 4; var high = 0L
        for (i in 0..b.size - 512 step 512) { if (u32(b, i) != 0x0a324655 || u32(b, i + 4) != 0x9e5d5157.toInt() || u32(b, i + 508) != 0x0ab16f30) { bad = true; break }
            val flags = u32(b, i + 8); if (flags and 1 != 0) continue; val family = if (flags and 0x2000 != 0) u32(b, i + 28) else 0; val n = u32(b, i + 24); val no = u32(b, i + 20)
            if (no !in 0 until n || totals.getOrPut(family) { n } != n || !blocks.getOrPut(family) { HashSet() }.add(no)) bad = true
            // These two hold a block for the loader of the RP2350, not a program.
            if (family != 0xe48bff57.toInt() && family != 0xe48bff58.toInt()) { val a = u32(b, i + 12).toLong() and 0xffffffffL; low = minOf(low, a); high = maxOf(high, a + u32(b, i + 16)) } }
        if (!cut && totals.any { (f, n) -> blocks.getValue(f).size != n }) bad = true
        val own = totals.keys - setOf(0xe48bff57.toInt(), 0xe48bff58.toInt()); val chips = own.mapNotNull { uf2[it] }.toSet(); val strange = own.filter { it != 0 && it !in uf2 }
        return FirmwareInfo("Firmware UF2", chips, whole = if (bad) false else if (cut) null else true, facts = if (high > 0) listOf("Adrese" to "${hex(low.toInt())} – ${hex((high - 1).toInt())}") else emptyList(),
            notes = listOfNotNull("UF2 spune procesorul, nu și placa.".takeIf { chips.isNotEmpty() }, if (strange.isNotEmpty()) "Familie necunoscută aplicației: ${strange.joinToString { hex(it) }}." else if (chips.isEmpty()) "Fișierul nu spune pentru ce procesor este." else null)) }

    /** Reads the fields of the application description, which stands at the start of the first segment. */
    private fun app(b: ByteArray, at: Int): List<String>? = if (at + 176 > b.size || u32(b, at) != 0xabcd5432.toInt()) null else listOf(text(b, at + 48, 32), text(b, at + 16, 32), listOf(text(b, at + 96, 16), text(b, at + 80, 16)).filter { it.isNotEmpty() }.joinToString(" "), text(b, at + 112, 32))
    private fun espFile(b: ByteArray, cut: Boolean): FirmwareInfo? {
        val start = listOf(0, 0x1000, 0x2000).firstOrNull { k -> b.size > k + 24 && u8(b, k) == 0xe9 && u8(b, k + 1) in 1..16 && u16(b, k + 12).let { it in esp } && (0 until k).all { u8(b, it) == 255 } } ?: return null
        val chip = esp.getValue(u16(b, start + 12)); val parts = ArrayList<Triple<Int, Int, String>>()
        if (b.size > 0x8c00) for (i in 0x8000 until 0x8c00 step 32) { if (u16(b, i) != 0x50aa) break; if (u8(b, i + 2) == 0) parts += Triple(u32(b, i + 4), u32(b, i + 8), text(b, i + 12, 16)) }
        if (parts.isNotEmpty()) { val first = parts.first(); val d = app(b, first.first + 32); val got = first.first > 0 && first.first + 24 < b.size && u8(b, first.first) == 0xe9
            return FirmwareInfo("Imagine ESP completă: bootloader, partiții și aplicație", setOf(chip), d?.get(0).orEmpty(), d?.get(1).orEmpty(), d?.get(2).orEmpty(), if (got || cut) null else false, listOfNotNull("Scrierea ei înlocuiește tot, inclusiv setările plăcii.", "Aplicația lipsește din imagine.".takeIf { !got && !cut }), listOf("Partiții de aplicație" to parts.joinToString { "${it.third} la 0x%X".format(Locale.ROOT, it.first) })) }
        if (start != 0) return null
        val d = app(b, 32); val good = if (cut) null else runCatching { EspImage.validate(b) }.exceptionOrNull()
        val whole = if (cut) null else if (good == null) true else if (good.message?.contains("concatenat") == true) null else false
        return FirmwareInfo(if (d != null) "Aplicație ESP" else "Imagine ESP fără descriere: bootloader sau program vechi", setOf(chip), d?.get(0).orEmpty(), d?.get(1).orEmpty(), d?.get(2).orEmpty(), whole, listOfNotNull("Fișierul spune procesorul, nu și placa.", "Are date adăugate după imagine, de exemplu o semnătură.".takeIf { whole == null && !cut }), d?.get(3)?.takeIf { it.isNotEmpty() }?.let { listOf("Construit cu" to "ESP-IDF $it") }.orEmpty()) }

    private fun hack(b: ByteArray, skip: Int): FirmwareInfo? { val i = skip + 0x400; if (!at(b, i, "HACKRFFW") || i + 48 > b.size) return null
        if (u16(b, i + 8) != 1) return FirmwareInfo("Firmware HackRF", notes = listOf("Descrierea din fișier are un format mai nou decât cel cunoscut."))
        val p = u32(b, i + 12); return FirmwareInfo("Firmware HackRF", hackrf.filter { p and it.first != 0 }.map { it.second }.toSet(), version = text(b, i + 16, 32), notes = listOfNotNull("Varianta pentru pornire prin DFU; nu se scrie în memorie.".takeIf { u16(b, i + 10) != 0 })) }

    private fun dfu(b: ByteArray, cut: Boolean): FirmwareInfo? { val st = at(b, 0, "DfuSe"); val e = b.size - 16; val tail = !cut && at(b, e + 8, "UFD") && u8(b, e + 11) >= 16
        if (!st && !tail) return null
        // The stored value is the usual checksum without its last inversion.
        val ok = tail && CRC32().apply { update(b, 0, b.size - 4) }.value.toInt().inv() == u32(b, e + 12)
        if (ok) for (k in listOf(0, 16)) hack(b, k)?.let { return FirmwareInfo(it.title, it.chips, it.name, it.version, it.built, true, it.notes, it.facts) }
        val vid = if (tail) u16(b, e + 4) else 0xffff; val pid = if (tail) u16(b, e + 2) else 0xffff; val target = if (st && at(b, 11, "Target")) text(b, 22, 255.coerceAtMost(b.size - 22)) else ""
        return FirmwareInfo(if (st) "Firmware DFU pentru STM32 (DfuSe)" else "Firmware DFU", name = target, whole = if (cut) null else ok, facts = if (tail && vid != 0xffff) listOf("Cod USB cerut" to "%04X:%04X".format(Locale.ROOT, vid, pid)) else emptyList(),
            notes = listOfNotNull(if (vid == 0x0483 && pid == 0xdf11) "Codul USB este comun multor plăci cu STM32 și compatibile, ca NanoVNA și tinySA. Nu arată modelul." else null)) }

    private fun zip(b: ByteArray, cut: Boolean): FirmwareInfo? { if (!at(b, 0, "PK\u0003\u0004")) return null; var manifest = ""; val files = ArrayList<String>(); var n = 0
        val failed = runCatching { ZipInputStream(ByteArrayInputStream(b)).use { z -> while (n++ < 2000) { val e = z.nextEntry ?: break; if (e.isDirectory) continue; val name = e.name.substringAfterLast('/')
            if (name == "manifest.json" && manifest.isEmpty()) { val o = ByteArray(65536); var k = 0; while (k < o.size) { val r = z.read(o, k, o.size - k); if (r < 0) break; k += r }; manifest = String(o, 0, k, Charsets.UTF_8) }
            else if (name.substringAfterLast('.', "").lowercase(Locale.ROOT) in setOf("bin", "uf2", "hex", "dfu", "img", "btf", "elf")) files += name.take(80) } } }.isFailure
        val m = runCatching { org.json.JSONObject(manifest).getJSONObject("manifest") }.getOrNull(); val app = m?.optJSONObject("application")
        if (app != null) { val missing = listOf("bin_file", "dat_file").map { app.optString(it) }.filter { it.isEmpty() || it !in files && !it.endsWith(".dat") }
            val p = app.optJSONObject("init_packet_data"); return FirmwareInfo("Pachet DFU pentru nRF5x", name = app.optString("bin_file").take(80), whole = if (missing.isNotEmpty() || failed && !cut) false else null, facts = listOfNotNull(p?.opt("device_type")?.let { "Tip de aparat" to it.toString().take(20) }), notes = listOf("Pachetul se trimite prin Bluetooth sau USB unui nRF52. Nu spune placa; verifică numele de pe site.")) }
        return FirmwareInfo("Arhivă ZIP", whole = if (failed && !cut) false else null, notes = listOf("Dezarhivează și alege fișierul potrivit plăcii tale."), facts = if (files.isEmpty()) emptyList() else listOf("Conține" to files.take(12).joinToString() + if (files.size > 12) " și încă ${files.size - 12}" else "")) }

    /** The form in which UV-K5 firmware is published: the version is put inside, all is masked and a checksum follows. */
    private fun k5(b: ByteArray, cut: Boolean): FirmwareInfo? { if (cut || b.size > 0x10012 || b.size < 0x2100) return null
        runCatching { K5Firmware.inspect(b) }.getOrNull()?.let { return FirmwareInfo("Firmware UV-K5, neîmpachetat (RAW)", setOf(K5), version = it.version, notes = listOf(K5_NOTE)) }
        if (K5Protocol.crc(b.copyOf(b.size - 2)) != u16(b, b.size - 2)) return null
        val p = ByteArray(b.size - 2) { (u8(b, it) xor mask[it and 127]).toByte() }; val stack = u32(p, 0).toLong() and 0xffffffffL; val reset = u32(p, 4)
        if (stack !in 0x20000000L..0x20010000L || reset and 1 != 1 || reset !in 1..0xffff) return null
        return FirmwareInfo("Firmware UV-K5, împachetat", setOf(K5), version = text(p, 0x2000, 16).removePrefix("*"), whole = true, notes = listOf(K5_NOTE)) }
    private const val K5_NOTE = "Pentru UV-K5 original, cu procesor DP32G030. Nu pentru UV-K5 V3, TK11 sau alte stații care arată la fel."

    private fun intelHex(b: ByteArray, cut: Boolean): FirmwareInfo? { if (b[0] != ':'.code.toByte() || (1..10).any { Character.digit(u8(b, it), 16) < 0 }) return null
        var base = 0L; var low = Long.MAX_VALUE; var high = 0L; var end = false; var bad = false
        for (line in String(b, Charsets.ISO_8859_1).lineSequence()) { val s = line.trim(); if (s.isEmpty()) continue; if (end || s.length < 11 || s[0] != ':' || s.length % 2 == 0) { bad = true; break }
            val v = runCatching { IntArray(s.length / 2) { s.substring(1 + 2 * it, 3 + 2 * it).toInt(16) } }.getOrNull(); if (v == null || v.sum() and 255 != 0 || v[0] != v.size - 5) { bad = true; break }
            val a = v[1] * 256 + v[2]; when (v[3]) { 0 -> { low = minOf(low, base + a); high = maxOf(high, base + a + v[0]) }; 1 -> end = true; 2 -> if (v[0] == 2) base = (v[4] * 256L + v[5]) * 16; 4 -> if (v[0] == 2) base = (v[4] * 256L + v[5]) shl 16 } }
        return FirmwareInfo("Firmware Intel HEX", whole = if (cut) null else !bad && end, notes = listOf("Fișierul are numai adrese; nu spune procesorul sau placa."), facts = if (high > 0) listOf("Adrese" to "${hex(low.toInt())} – ${hex((high - 1).toInt())}") else emptyList()) }

    private fun other(b: ByteArray): FirmwareInfo? = when {
        u32(b, 0) == 0x464c457f -> FirmwareInfo("Program ELF", notes = listOf("Folosit la depanare. De obicei nu acest fișier se scrie în aparat."), facts = when (u16(b, 18)) { 0x28 -> "ARM"; 0x5e -> "Xtensa (ESP32)"; 0xf3 -> "RISC-V"; 0xb7 -> "ARM 64"; else -> "" }.takeIf { it.isNotEmpty() }?.let { listOf("Arhitectură" to it) }.orEmpty())
        u16(b, 0) == 0x8b1f || at(b, 1, "7zXZ") || at(b, 0, "7z") && u8(b, 2) == 0xbc || at(b, 0, "Rar!") || at(b, 257, "ustar") -> FirmwareInfo("Arhivă", notes = listOf("Dezarhivează și alege fișierul potrivit plăcii tale."))
        b.size > 520 && (at(b, 512, "EFI PART") || u16(b, 510) == 0xaa55 && (0..3).any { k -> u8(b, 446 + 16 * k + 4) != 0 && u8(b, 446 + 16 * k) in setOf(0, 128) && u32(b, 446 + 16 * k + 12) != 0 }) -> FirmwareInfo("Imagine de card", notes = listOf("Se scrie pe un card microSD, nu în memoria plăcii."))
        u32(b, 0).toLong().and(0xffffffffL).let { it in 0x10000000L..0x10100000L || it in 0x20000000L..0x20100000L } && u32(b, 4) and 1 == 1 && u32(b, 4) ushr 24 in setOf(0, 8, 0x14, 0x10) -> FirmwareInfo("Program pentru un procesor ARM Cortex-M", notes = listOf("Fișierul nu spune modelul. Poate fi pentru multe stații și instrumente diferite."), facts = listOf("Adresă de pornire" to hex(u32(b, 4) and 1.inv())))
        else -> null }

    /** Processor of a mesh node, known from the name it reports. */
    fun chipOf(model: String): String { val m = model.lowercase(Locale.ROOT).replace(Regex("[ _-]+"), " "); fun has(vararg s: String) = s.any { it in m }
        return when { has("t114", "rak4631", "rak 4631", "t echo", "t1000") -> "nRF52840"; has("heltec v3", "heltec v4", "lite v3", "wireless tracker", "wireless paper", "vision master", "t deck", "t watch s3", "t3 s3", "t beam s3", "t beam supreme", "station g2") -> "ESP32-S3"; has("t beam", "heltec v2", "station g1") -> "ESP32"; else -> "" } }

    enum class Fit { NO, MODEL, CHIP, UNKNOWN }
    class Verdict(val fit: Fit, val text: String)
    /** Never says that a file is safe to write: the content names at most the processor or the model family. */
    fun compare(f: FirmwareInfo, d: FirmwareSeen): Verdict { val same = f.version.isNotEmpty() && d.version.isNotEmpty() && plain(f.version) == plain(d.version)
        val more = if (same) " Aparatul are deja această versiune." else ""
        return when { f.whole == false -> Verdict(Fit.NO, "Fișierul este deteriorat sau incomplet. Nu îl folosi.")
            f.chips.isEmpty() -> Verdict(Fit.UNKNOWN, "Nu pot compara: fișierul nu spune pentru ce aparat este.")
            d.chip.isEmpty() -> Verdict(Fit.UNKNOWN, "Nu pot compara: aparatul nu și-a spus procesorul.")
            d.chip !in f.chips -> Verdict(Fit.NO, "Nu se potrivește. Fișierul este pentru ${f.chips.joinToString(" sau ")}, iar aparatul are ${d.chip}.")
            d.chip == K5 || d.chip in hackrf.map { it.second } -> Verdict(Fit.MODEL, "Modelul se potrivește: ${d.chip}.$more")
            else -> Verdict(Fit.CHIP, "Procesorul se potrivește: ${d.chip}. Placa poate fi alta; verifică numele ei pe site.$more") } }
    private fun plain(v: String) = v.trim().lowercase(Locale.ROOT).removePrefix("v")
}

/** Devices that answered since the application started. Nothing is stored. */
object FirmwareKnown {
    private val list = LinkedHashMap<String, FirmwareSeen>()
    @Synchronized fun keep(key: String, d: FirmwareSeen) { list.remove(key); list[key] = d; while (list.size > 12) list.remove(list.keys.first()) }
    @Synchronized fun all(): List<FirmwareSeen> = list.values.reversed()
    @Synchronized fun clear() = list.clear()
    /** With the mesh nodes connected now. */
    fun now(): List<FirmwareSeen> = MeshHub.slots.mapNotNull { s -> s.node.device?.takeIf { s.node.ready }?.let { FirmwareSeen(it.model.ifBlank { "Nod MeshCore" }, FirmwareFile.chipOf(it.model), it.version, "MeshCore, conectat acum") } } +
        MeshtasticHub.slots.mapNotNull { s -> s.node.takeIf { it.ready }?.let { n -> val b = MtFacts.board(n.board); FirmwareSeen(b.ifBlank { "Nod Meshtastic" }, FirmwareFile.chipOf(b), n.firmware, "Meshtastic, conectat acum") } } + all()
}
