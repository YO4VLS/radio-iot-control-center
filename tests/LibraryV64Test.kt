package ro.radioiot.control

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs

object LibraryV64Test {
    private fun wav() { val f = File.createTempFile("lib", ".wav"); try {
        val a = ShortArray(100_000) { (it % 3000 - 1500).toShort() }; WavFile(f).use { w -> w.write(a, 60_000); w.write(a.copyOfRange(60_000, 100_000)); check(abs(w.seconds - 100_000 / 48000.0) < 1e-9) }
        f.inputStream().use { val (p, r) = AudioWav.read(it); check(r == 48000 && p.contentEquals(a)) }
        val back = ArrayList<Short>(); WavFile.stream(f, 7000) { back += it.toList(); true }; check(back.toShortArray().contentEquals(a)); check(!WavFile.repair(f))
        // Cut in the middle of a sample, with the header of a file just begun.
        RandomAccessFile(f, "rw").use { it.setLength(44 + 50_001L); it.seek(0); it.write(WavFile.header(0, 48000)) }; check(WavFile.repair(f)); f.inputStream().use { check(AudioWav.read(it).first.contentEquals(a.copyOf(25_000))) }
        f.writeText("altceva"); check(!WavFile.repair(f)) } finally { f.delete() } }

    private fun sstv() {
        val m = SstvRx.modes.first { it.label == "Robot 36" }; val m2 = SstvRx.modes.first { it.label == "Martin M2" }
        fun shot(x: SstvRx.Mode): ShortArray { val s = TxSignals.sstv(x, IntArray(x.width * x.height) { i -> val g = (i % x.width) * 255 / x.width; 0xff000000.toInt() or (g shl 16) or (g shl 8) or g }); return ShortArray(s.size) { (s[it] * 12000).toInt().toShort() } }
        val rnd = java.util.Random(3); fun noise(sec: Double) = ShortArray((sec * 48000).toInt()) { (rnd.nextGaussian() * 900).toInt().toShort() }
        // Two pictures one after the other, the second header at an awkward place, then one cut by the end of the pass.
        val all = noise(4.3) + shot(m) + noise(3.9) + shot(m2) + noise(7.7) + shot(m).let { it.copyOf(it.size / 2) }
        val got = ArrayList<Triple<SstvRx.Mode, ShortArray, Boolean>>(); val seen = ArrayList<SstvRx.Mode>(); val w = SstvWatch({ seen += it }) { x, s, whole -> got += Triple(x, s, whole) }
        var i = 0; while (i < all.size) { val n = minOf(1000 + rnd.nextInt(9000), all.size - i); w.feed(all.copyOfRange(i, i + n)); i += n }; w.finish()
        check(seen == listOf(m, m2, m)) { "$seen" }; check(got.map { it.first to it.third } == listOf(m to true, m2 to true, m to false)) { "${got.map { it.first.label to it.third }}" }
        for ((x, s, whole) in got) { val g = SstvRx.decode(s, 48000, null); check(g.mode == x && (if (whole) g.rows == x.height else g.rows in x.height / 3..x.height * 2 / 3)) { "${x.label} ${g.rows}" }
            var e = 0.0; var n = 0; for (r in 10 until g.rows - 10 step 7) for (c in 20 until x.width - 20 step 9) { e += abs((g.pixels[r * x.width + c] shr 8 and 255) - c * 255 / x.width); n++ }; check(e / n < 16) { "${x.label}: ${e / n}" } }
        w.feed(noise(20.0)); w.finish(); check(got.size == 3)
    }
    @JvmStatic fun main(args: Array<String>) {
        wav(); sstv()
        val n = Library.name(0, "SSTV PD120 • ISS / a:b", "png"); check(Regex("\\d{8}-\\d{6}_SSTV_PD120_ISS_a_b\\.png").matches(n)) { n }; check(Library.name(0, "//", "txt").endsWith("_captura.txt"))
        check(listOf(12L, 5000L, 7_340_032L, 3_221_225_472L).map(Stored::words) == listOf("12 B", "4 KB", "7,0 MB", "3,00 GB"))
        println("Library: long WAV, repair, SSTV found in a continuous sound, names: OK")
    }
}
