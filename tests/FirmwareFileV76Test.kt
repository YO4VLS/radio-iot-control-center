package ro.radioiot.control

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object FirmwareFileV76Test {
    private fun same(a: Any?, b: Any?) = check(a == b) { "$a != $b" }
    private fun le(n: Int, f: ByteBuffer.() -> Unit): ByteArray = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN).apply(f).array()
    private fun ByteBuffer.text(at: Int, s: String) { s.forEachIndexed { i, c -> put(at + i, c.code.toByte()) } }

    private fun esp(chip: Int, project: String): ByteArray { val seg = le(512) { putInt(0, 0xabcd5432.toInt()); text(16, "v2.5.1"); text(48, project); text(80, "10:20:30"); text(96, "Dec 30 2026"); text(112, "v5.1.2") }
        val head = le(32) { put(0, 0xe9.toByte()); put(1, 1); putShort(12, chip.toShort()); put(23, 1); putInt(24, 0x3c000020); putInt(28, seg.size) }; var b = head + seg; var sum = 0xef; seg.forEach { sum = sum xor (it.toInt() and 255) }
        b += ByteArray(15 - b.size % 16) + sum.toByte(); return b + MessageDigest.getInstance("SHA-256").digest(b) }
    private fun espressif() { val b = esp(9, "meshtastic"); val f = FirmwareFile.read(b); same(listOf(f.title, f.chips, f.name, f.version, f.built, f.whole), listOf("Aplicație ESP", setOf("ESP32-S3"), "meshtastic", "v2.5.1", "Dec 30 2026 10:20:30", true)); same(f.facts, listOf("Construit cu" to "ESP-IDF v5.1.2"))
        same(FirmwareFile.read(b.copyOf().also { it[300] = 9 }).whole, false); same(FirmwareFile.read(b.copyOf(b.size - 40)).whole, false); same(FirmwareFile.read(b + ByteArray(64)).whole, null); same(FirmwareFile.read(b, 90_000_000L).whole, null)
        val full = ByteArray(0x10000) { 255.toByte() }; b.copyInto(full, 0); le(32) { putShort(0, 0x50aa); put(2, 0); put(3, 16); putInt(4, 0x10000); putInt(8, 0x200000); text(12, "ota_0") }.copyInto(full, 0x8000)
        val m = FirmwareFile.read(full + esp(9, "MeshCore")); check("completă" in m.title && m.name == "MeshCore" && m.chips == setOf("ESP32-S3") && m.facts[0].second == "ota_0 la 0x10000"); same(FirmwareFile.read(full).whole, false)
        check(FirmwareFile.read(ByteArray(64) { if (it == 0) 0xe9.toByte() else 0x77 }).chips.isEmpty()) }
    private fun uf2Block(no: Int, n: Int, family: Int, addr: Int) = le(512) { putInt(0, 0x0a324655); putInt(4, 0x9e5d5157.toInt()); putInt(8, 0x2000); putInt(12, addr); putInt(16, 256); putInt(20, no); putInt(24, n); putInt(28, family); putInt(508, 0x0ab16f30) }
    private fun uf2() {
        fun all(f: Int, n: Int) = (0 until n).map { uf2Block(it, n, f, 0x26000 + 256 * it) };
        fun join(l: List<ByteArray>) = l.reduce { a, b -> a + b }
        val nrf = 0xada52840.toInt()
        val f = FirmwareFile.read(join(all(nrf, 4))); same(listOf(f.chips, f.whole, f.facts[0].second), listOf(setOf("nRF52840"), true, "0x00026000 – 0x000263FF")); same(FirmwareFile.read(join(all(nrf, 4).drop(1))).whole, false); same(FirmwareFile.read(join(all(nrf, 4)).copyOf(1900)).whole, false); same(FirmwareFile.read(join(all(nrf, 4)).copyOf(1024), 2048).whole, null)
        // The extra block of the RP2350 is not a second processor.
        same(FirmwareFile.read(uf2Block(0, 2, 0xe48bff57.toInt(), 0x10ffff00) + uf2Block(1, 2, 0xe48bff57.toInt(), 0x10ffff00) + join(all(0xe48bff59.toInt(), 3))).chips, setOf("RP2350")); val odd = FirmwareFile.read(join(all(0x12345678, 2))); check(odd.chips.isEmpty() && "0x12345678" in odd.notes[0]) }
    private fun hackrf() { val b = ByteArray(4096).also { le(48) { text(0, "HACKRFFW"); putShort(8, 1); putInt(12, 10); text(16, "2026.01.1") }.copyInto(it, 0x400) }; val f = FirmwareFile.read(b); same(listOf(f.chips, f.version), listOf(setOf("HackRF One", "HackRF One (r9)"), "2026.01.1"))
        val body = ByteArray(16) + b.also { it[0x40a] = 1 } + le(12) { putShort(2, 0x000c); putShort(4, 0x1fc9); putShort(6, 0x100); text(8, "UFD"); put(11, 16) }; val whole = body + le(4) { putInt(CRC32().apply { update(body) }.value.toInt().inv()) }; val d = FirmwareFile.read(whole); check(d.whole == true && d.version == "2026.01.1" && "DFU" in d.notes[0])
        same(FirmwareFile.read(whole.also { it[5] = 1 }).whole, false)
        val st = ByteArray(700).also { "DfuSe".toByteArray().copyInto(it); "Target".toByteArray().copyInto(it, 11); "ST...".toByteArray().copyInto(it, 22) } + le(12) { putShort(2, 0xdf11.toShort()); putShort(4, 0x0483); putShort(6, 0x11a); text(8, "UFD"); put(11, 16) }; val s = FirmwareFile.read(st + le(4) { putInt(CRC32().apply { update(st) }.value.toInt().inv()) }); check(s.whole == true && s.name == "ST..." && s.facts[0].second == "0483:DF11" && s.chips.isEmpty()) }
    private val table = intArrayOf(0x47, 0x22, 0xC0, 0x52, 0x5D, 0x57, 0x48, 0x94)
    private fun k5() { val raw = ByteArray(0xe600) { 0x55 }.also { le(8) { putInt(0, 0x20001388); putInt(4, 0xd5) }.copyInto(it) }
        // The start of a packed file shows the published mask; the rest is checked by the sum inside the file.
        val plain = raw.copyOf(0x2000) + "*OEFW-0.22".toByteArray().copyOf(16) + raw.copyOfRange(0x2000, raw.size); val mask = FirmwareFile::class.java.getDeclaredField("mask").let { it.isAccessible = true; it.get(FirmwareFile) as IntArray }; same(mask.size, 128); same(mask.take(8), table.toList())
        val p = ByteArray(plain.size) { (plain[it].toInt() xor mask[it % 128]).toByte() }; val crc = K5Protocol.crc(p); val b = p + byteArrayOf(crc.toByte(), (crc ushr 8).toByte()); val f = FirmwareFile.read(b); same(listOf(f.chips, f.version, f.whole), listOf(setOf(FirmwareFile.K5), "OEFW-0.22", true)); check(FirmwareFile.read(b.also { it[900] = 0 }).chips.isEmpty())
        "2.01.23".toByteArray().copyOf(16).copyInto(raw, 0x2000); same(FirmwareFile.read(raw).version, "2.01.23") }
    private fun others() {
        fun zip(vararg e: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> e.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
        val man = "{\"manifest\":{\"application\":{\"bin_file\":\"firmware.bin\",\"dat_file\":\"firmware.dat\",\"init_packet_data\":{\"device_type\":82}}}}"
        val d = FirmwareFile.read(zip("manifest.json" to man, "firmware.bin" to "x", "firmware.dat" to "y")); check("nRF5x" in d.title && d.whole == null && d.facts[0].second == "82"); same(FirmwareFile.read(zip("manifest.json" to man)).whole, false); same(FirmwareFile.read(zip("a/heltec-v3.bin" to "x", "readme.txt" to "y")).facts, listOf("Conține" to "heltec-v3.bin"))
        val h = FirmwareFile.read(":020000040002F8\r\n:0410000001020304E2\r\n:00000001FF\r\n".toByteArray()); same(listOf(h.whole, h.facts[0].second), listOf(true, "0x00021000 – 0x00021003")); same(FirmwareFile.read(":020000040002F8\n:0410000001020305E2\n:00000001FF\n".toByteArray()).whole, false); same(FirmwareFile.read(":020000040002F8\n:0410000001020304E2\n".toByteArray()).whole, false)
        check("Pagină web" in FirmwareFile.read("\n<!DOCTYPE html><html>404</html>".toByteArray()).title); val disk = ByteArray(1024).also { le(16) { put(4, 0x0c); putInt(8, 8192); putInt(12, 99) }.copyInto(it, 446); it[510] = 0x55; it[511] = 0xaa.toByte() }; same(FirmwareFile.read(disk, 4_000_000_000L).title, "Imagine de card")
        same(FirmwareFile.read(ByteArray(900) { (it * 37 + 11).toByte() }).title, "Format necunoscut"); same(FirmwareFile.read(ByteArray(3)).whole, false); val r = java.util.Random(4); repeat(3000) { val b = ByteArray(16 + r.nextInt(1500)).also(r::nextBytes); if (it % 3 == 0) "PK\u0003\u0004".toByteArray().copyInto(b); if (it % 3 == 1) le(8) { putInt(0, 0x0a324655); putInt(4, 0x9e5d5157.toInt()) }.copyInto(b); if (it % 7 == 0) "DfuSe".toByteArray().copyInto(b); if (it % 11 == 0) b[0] = 0xe9.toByte(); check(FirmwareFile.read(b).chips.size <= 5) } }
    private fun fit() { val s3 = FirmwareFile.read(esp(9, "x"));
        fun v(f: FirmwareInfo, chip: String, ver: String = "") = FirmwareFile.compare(f, FirmwareSeen("A", chip, ver, ""))
        same(v(s3, "ESP32-S3").fit, FirmwareFile.Fit.CHIP); check("Placa poate fi alta" in v(s3, "ESP32-S3").text && "deja" in v(s3, "ESP32-S3", "2.5.1").text); same(v(s3, "nRF52840").fit, FirmwareFile.Fit.NO); same(v(s3, "").fit, FirmwareFile.Fit.UNKNOWN); same(v(FirmwareInfo("x"), "ESP32").fit, FirmwareFile.Fit.UNKNOWN)
        same(v(FirmwareInfo("x", setOf("ESP32-S3"), whole = false), "ESP32-S3").fit, FirmwareFile.Fit.NO); same(v(FirmwareInfo("x", setOf("HackRF One")), "HackRF One").fit, FirmwareFile.Fit.MODEL); same(v(FirmwareInfo("x", setOf("HackRF One")), "HackRF Pro").fit, FirmwareFile.Fit.NO)
        same(listOf("Heltec V3", "Heltec T114", "RAK 4631", "T-Beam", "T-Beam S3", "model 999").map(FirmwareFile::chipOf), listOf("ESP32-S3", "nRF52840", "nRF52840", "ESP32", "ESP32-S3", ""))
        FirmwareKnown.clear(); repeat(20) { FirmwareKnown.keep("$it", FirmwareSeen("$it", "", "", "")) }; FirmwareKnown.keep("12", FirmwareSeen("nou", "", "", "")); same(listOf(FirmwareKnown.all().size, FirmwareKnown.all()[0].name), listOf(12, "nou")); FirmwareKnown.clear() }
    @JvmStatic fun main(args: Array<String>) { espressif(); uf2(); hackrf(); k5(); others(); fit() }
}
