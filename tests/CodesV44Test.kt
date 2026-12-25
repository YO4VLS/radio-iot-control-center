package ro.radioiot.control

import com.google.zxing.BarcodeFormat
import com.google.zxing.oned.Code128Writer
import com.google.zxing.oned.EAN13Writer
import kotlin.math.*

/** QR and bar codes: contents, reading of turned, noisy and blurred pictures, MeshCore links and the contact frame. */
object CodesV44Test {
    private fun <T> kind(s: String, c: Class<T>): T { val x = Codes.parse(s); check(c.isInstance(x)) { "$s -> ${x.javaClass.simpleName}" }; @Suppress("UNCHECKED_CAST") return x as T }
    /** Draws the squares turned by [deg] degrees, with blur and noise, as a camera would see them. */
    private fun shot(m: com.google.zxing.common.BitMatrix, w: Int, h: Int, scale: Double, deg: Double, noise: Double, light: Boolean = false, tall: Double = 1.0): ByteArray { val r = java.util.Random(4); val c = cos(Math.toRadians(deg)); val s = sin(Math.toRadians(deg)); val p = DoubleArray(w * h)
        for (y in 0 until h) for (x in 0 until w) { val dx = x - w / 2.0; val dy = y - h / 2.0; val u = floor((dx * c + dy * s) / scale + m.width / 2.0).toInt(); val v = floor((-dx * s + dy * c) / (scale * tall) + m.height / 2.0).toInt(); val dark = u in 0 until m.width && v in 0 until m.height && m[u, v]; p[y * w + x] = if (dark != light) 50.0 else 200.0 }
        return ByteArray(w * h) { i -> val x = i % w; val y = i / w; var t = 0.0; var n = 0; for (a in -1..1) for (b in -1..1) if (x + a in 0 until w && y + b in 0 until h) { t += p[(y + b) * w + x + a]; n++ }; (t / n + r.nextGaussian() * noise).roundToInt().coerceIn(0, 255).toByte() } }
    private fun see(l: ByteArray, w: Int, h: Int) = (0..3).firstNotNullOfOrNull { Codes.frame(l, w, h, it) }

    @JvmStatic fun main(args: Array<String>) {
        // The two examples of the official MeshCore document.
        kind("meshcore://channel/add?name=Public&secret=8b3387e9c5cdea6ac9e5edbaa115cd72", CodeContent.MeshChannel::class.java).let { check(it.name == "Public" && it.secret == "8b3387e9c5cdea6ac9e5edbaa115cd72") }
        val key = "9cd8fcf22a47333b591d96a2b848b73f457b1bb1a3ea2453a885f9e5787765b1"
        kind("meshcore://contact/add?name=Example+Contact&public_key=$key&type=1", CodeContent.MeshContact::class.java).let { check(it.name == "Example Contact" && it.key == key && it.type == 1) }
        check(Codes.parse(Codes.contact("Ștefan & Co 100%", key, 2)) == CodeContent.MeshContact("Ștefan & Co 100%", key, 2)); check(Codes.parse(Codes.channel("#test=1", "0123456789abcdef0123456789abcdef")) == CodeContent.MeshChannel("#test=1", "0123456789abcdef0123456789abcdef", ""))
        // Damaged links stay plain text and can never reach the node.
        for (bad in listOf("meshcore://channel/add?name=X&secret=123", "meshcore://channel/add?name=X&secret=" + "0".repeat(32), "meshcore://contact/add?name=X&public_key=$key&type=9", "meshcore://contact/add?name=&public_key=$key", "meshcore://contact/add?name=${"a".repeat(32)}&public_key=$key", "geo:95,10", "WIFI:T:WPA;P:x;;", "http://")) kind(bad, CodeContent.Plain::class.java)
        check(Codes.parse("""WIFI:T:WPA;S:Casa\;mea;P:a\\b\:c\,1;H:true;;""") == CodeContent.Wifi("Casa;mea", "a\\b:c,1", "WPA", true)); check(Codes.parse("WIFI:S:Liber;T:nopass;;") == CodeContent.Wifi("Liber", "", "", false))
        for ((n, p) in listOf("Rețea; \"A\"" to "p:a,s\\s;1", "X" to "")) check(Codes.parse(Codes.wifi(n, p)) == CodeContent.Wifi(n, p, if (p.isEmpty()) "" else "WPA", false)) { Codes.wifi(n, p) }
        check(kind("https://example.org@evil.example/x", CodeContent.Link::class.java).host == "evil.example"); check(kind("geo:45.5,25.25?q=x", CodeContent.Place::class.java) == CodeContent.Place(45.5, 25.25)); check(Codes.parse("otpauth://totp/x?secret=ABC") === CodeContent.SignIn)
        for (l in listOf("SN:12345 MAC:AA:BB:CC:00:11:22", "MAC:aabbcc001122;SN:1", "aa:bb:cc:00:11:22")) check(ReadCode(l, "", CodeContent.Plain("")).mac == "AA:BB:CC:00:11:22") { l }; check(ReadCode("MAC: aa-bb-cc-00-11-22 SN 5", "", CodeContent.Plain("")).mac == "AA:BB:CC:00:11:22" && ReadCode("aa:bb:cc:00:11:22:33", "", CodeContent.Plain("")).mac == null)

        // Reading: turned, blurred and noisy, light on dark, and small in a photo.
        val link = Codes.contact("Example Contact", key, 1); val m = Codes.matrix(link)
        for (deg in listOf(0.0, 17.0, 45.0, 90.0, 200.0)) check(see(shot(m, 640, 480, 6.0, deg, 12.0), 640, 480)?.text == link) { "QR at $deg" }
        check(see(shot(m, 640, 480, 6.0, 5.0, 8.0, light = true), 640, 480)?.text == link) { "light QR" }
        val photo = shot(m, 1500, 1100, 14.0, 8.0, 25.0); check(Codes.picture(IntArray(photo.size) { val v = photo[it].toInt() and 255; (255 shl 24) or (v shl 16) or (v shl 8) or v }, 1500, 1100)?.text == link) { "photo" }
        for (t in listOf("Rețeaua mea: ăîșț 73", "plain")) check(see(shot(Codes.matrix(t), 480, 480, 8.0, 3.0, 5.0), 480, 480)?.text == t) { t }
        val ean = EAN13Writer().encode("4006381333931", BarcodeFormat.EAN_13, 1, 1); val code = Code128Writer().encode("SN-12345", BarcodeFormat.CODE_128, 1, 1)
        for (deg in listOf(0.0, 90.0)) { check(see(shot(ean, 640, 640, 4.0, deg, 6.0, tall = 40.0), 640, 640)?.content == CodeContent.Product("4006381333931")) { "EAN at $deg" }; val c = see(shot(code, 640, 640, 4.0, deg, 6.0, tall = 40.0), 640, 640); check(c?.text == "SN-12345" && Codes.isBars(c)) { "Code 128 at $deg" } }
        // Noise must not become a code; only 2D and checked formats are trusted at the first reading.
        val r = java.util.Random(9); for (k in 0 until 12) { val x = ByteArray(320 * 240) { (128 + r.nextGaussian() * 60).toInt().coerceIn(0, 255).toByte() }; val c = see(x, 320, 240); check(c == null || Codes.isBars(c)) { "noise read as ${c?.format}" } }
        check(runCatching { Codes.matrix("") }.isFailure && runCatching { Codes.matrix("x".repeat(1501)) }.isFailure)

        // Frame read by updateContactFromFrame in the companion firmware.
        val f = MeshFrames.addContact(key, 2, "Repetor Ș"); check(f.size == 136 && f[0].toInt() == 9 && MeshCoreProtocol.hex(f.copyOfRange(1, 33)) == key && f[33].toInt() == 2 && f[34].toInt() == 0 && f[35].toInt() == -1 && f.copyOfRange(36, 100).all { it.toInt() == 0 } && MeshCoreProtocol.str(f, 100, 132) == "Repetor Ș" && f.copyOfRange(132, 136).all { it.toInt() == 0 })
        check(runCatching { MeshFrames.addContact(key, 1, "a".repeat(32)) }.isFailure)
        val sent = ArrayList<ByteArray>(); val n = MeshNode({ 1000L }, { sent += it }) {}; n.contacts[key] = MeshCoreProtocol.Contact(key, 1, "Example", 0, 0, 0.0, 0.0)
        check(CodeActions.refuse(n, CodeContent.MeshContact("Example", key, 1)) == "Contactul este deja în nod"); n.discovered += key; check(CodeActions.refuse(n, CodeContent.MeshContact("Example", key, 1)) == null)
        n.channels[0] = MeshFrames.Channel(0, "Public", "8b3387e9c5cdea6ac9e5edbaa115cd72"); check(CodeActions.refuse(n, CodeContent.MeshChannel("Alt", "8b3387e9c5cdea6ac9e5edbaa115cd72", "")) != null && CodeActions.refuse(n, CodeContent.MeshChannel("Public", "0123456789abcdef0123456789abcdef", "")) != null && CodeActions.refuse(n, CodeContent.MeshChannel("Nou", "0123456789abcdef0123456789abcdef", "")) == null); check(sent.isEmpty())
        println("CodesV44Test PASSED")
    }
}
