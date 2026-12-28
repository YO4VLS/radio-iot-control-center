package ro.radioiot.control

import com.google.zxing.*
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/** What a QR code or a bar code says. Reading a code never does anything by itself. */
sealed class CodeContent {
    data class MeshChannel(val name: String, val secret: String, val region: String) : CodeContent()
    data class MeshContact(val name: String, val key: String, val type: Int) : CodeContent()
    data class MeshtasticChannels(val url: String) : CodeContent()
    data class MeshtasticContact(val url: String) : CodeContent()
    data class Wifi(val name: String, val password: String, val security: String, val hidden: Boolean) : CodeContent()
    data class Link(val url: String, val host: String) : CodeContent()
    data class Place(val lat: Double, val lon: Double) : CodeContent()
    data class Product(val number: String) : CodeContent()
    /** Two-step sign-in secrets are recognised only to keep them out of the inventory. */
    object SignIn : CodeContent()
    data class Plain(val text: String) : CodeContent()
}
data class ReadCode(val text: String, val format: String, val content: CodeContent) {
    /** A MAC address printed on the label, so that the inventory entry matches the network scan. */
    val mac: String? get() = (Regex("(?<![0-9A-Za-z])(?<!(?<![0-9A-Za-z])[0-9A-Fa-f]{2}[:-])(?:[0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}(?![0-9A-Fa-f:-])").find(text)?.value
        ?: Regex("(?i)\\bmac\\W{0,3}([0-9a-f]{12})(?![0-9a-z])").find(text)?.groupValues?.get(1)?.chunked(2)?.joinToString(":"))?.replace('-', ':')?.uppercase(Locale.ROOT)
}

object Codes {
    private val linear = setOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E, BarcodeFormat.CODE_128, BarcodeFormat.CODE_39)
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE, BarcodeFormat.DATA_MATRIX, BarcodeFormat.AZTEC) + linear)
    private fun result(r: Result): ReadCode? { val t = r.text?.trimEnd('\u0000') ?: return null; return if (t.isBlank()) null else ReadCode(t, name(r.barcodeFormat), parse(t, r.barcodeFormat)) }
    private fun name(f: BarcodeFormat) = when (f) { BarcodeFormat.QR_CODE -> "Cod QR"; BarcodeFormat.DATA_MATRIX -> "Data Matrix"; BarcodeFormat.AZTEC -> "Aztec"; else -> "Cod de bare " + f.name.replace('_', '-') }
    fun isBars(c: ReadCode) = c.format.startsWith("Cod de bare")
    private fun read(s: LuminanceSource): ReadCode? = try { result(MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(s)), hints)) } catch (e: ReaderException) { null }
    /** One camera frame. [attempt] alternates the picture, the picture turned for bar codes, and light codes on dark. */
    fun frame(luma: ByteArray, w: Int, h: Int, attempt: Int): ReadCode? = when (attempt % 4) {
        1 -> { val t = ByteArray(w * h); for (y in 0 until h) for (x in 0 until w) t[x * h + h - 1 - y] = luma[y * w + x]; read(PlanarYUVLuminanceSource(t, h, w, 0, 0, h, w, false)) }
        3 -> read(PlanarYUVLuminanceSource(luma, w, h, 0, 0, w, h, false).invert())
        else -> read(PlanarYUVLuminanceSource(luma, w, h, 0, 0, w, h, false)) }
    /** A photo or a screenshot: every orientation and, for large pictures, also a smaller copy. */
    fun picture(argb: IntArray, w: Int, h: Int): ReadCode? { var p = ByteArray(w * h) { val c = argb[it]; ((((c shr 16) and 255) + 2 * ((c shr 8) and 255) + (c and 255)) / 4).toByte() }; var pw = w; var ph = h
        while (true) { for (k in 0..3) frame(p, pw, ph, k)?.let { return it }; if (minOf(pw, ph) < 500) return null
            val nw = pw / 2; val nh = ph / 2; val q = ByteArray(nw * nh); for (y in 0 until nh) for (x in 0 until nw) { val i = 2 * y * pw + 2 * x; q[y * nw + x] = (((p[i].toInt() and 255) + (p[i + 1].toInt() and 255) + (p[i + pw].toInt() and 255) + (p[i + pw + 1].toInt() and 255)) / 4).toByte() }; p = q; pw = nw; ph = nh } }

    fun parse(t: String, f: BarcodeFormat = BarcodeFormat.QR_CODE): CodeContent {
        if (f in setOf(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E)) return CodeContent.Product(t)
        val s = t.trim(); val low = s.lowercase(Locale.ROOT)
        return runCatching { when {
            low.startsWith("meshcore://channel/add?") -> { val q = query(s); val k = q.getValue("secret").lowercase(Locale.ROOT); require(k.matches(Regex("[0-9a-f]{32}")) && k.any { it != '0' }); CodeContent.MeshChannel(title(q.getValue("name")), k, q["region_scope"].orEmpty().take(40)) }
            low.startsWith("meshcore://contact/add?") -> { val q = query(s); val k = q.getValue("public_key").lowercase(Locale.ROOT); require(k.matches(Regex("[0-9a-f]{64}"))); val type = q["type"]?.toInt() ?: 1; require(type in 1..4); CodeContent.MeshContact(title(q.getValue("name")), k, type) }
            MtLink.readChannels(s) != null -> CodeContent.MeshtasticChannels(s)
            MtLink.readContact(s) != null -> CodeContent.MeshtasticContact(s)
            low.startsWith("wifi:") -> wifi(s)
            low.startsWith("otpauth:") || low.startsWith("otpauth-migration:") -> CodeContent.SignIn
            low.startsWith("geo:") -> { val (a, b) = s.substring(4).substringBefore('?').substringBefore(';').split(",").map { it.toDouble() }; require(a in -90.0..90.0 && b in -180.0..180.0); CodeContent.Place(a, b) }
            low.startsWith("http://") || low.startsWith("https://") -> { val u = java.net.URI(s); CodeContent.Link(s, u.host!!) }
            else -> CodeContent.Plain(t) } }.getOrDefault(CodeContent.Plain(t))
    }
    private fun query(s: String) = s.substringAfter('?').substringBefore('#').split('&').filter { '=' in it }.associate { it.substringBefore('=').lowercase(Locale.ROOT) to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
    /** The node keeps 31 bytes; a longer name would be refused later. */
    private fun title(n: String) = n.filter { it >= ' ' }.trim().also { require(it.isNotEmpty() && it.toByteArray().size <= 31) }
    private fun wifi(s: String): CodeContent { val f = HashMap<String, String>(); var i = 5
        while (i < s.length) { val e = s.indexOf(':', i); if (e < 0) break; val v = StringBuilder(); var k = e + 1; while (k < s.length && s[k] != ';') { if (s[k] == '\\' && k + 1 < s.length) k++; v.append(s[k]); k++ }; f.putIfAbsent(s.substring(i, e).trim().uppercase(Locale.ROOT), v.toString()); i = k + 1 }
        fun plain(v: String) = if (v.length > 1 && v.startsWith('"') && v.endsWith('"')) v.substring(1, v.length - 1) else v
        val name = plain(f["S"].orEmpty()); require(name.isNotEmpty()); val pass = plain(f["P"].orEmpty()); val kind = f["T"].orEmpty().uppercase(Locale.ROOT)
        return CodeContent.Wifi(name, pass, when { pass.isEmpty() || kind == "NOPASS" -> ""; kind.isEmpty() -> "WPA"; else -> kind }, f["H"].equals("true", true)) }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    fun channel(name: String, secret: String) = "meshcore://channel/add?name=${enc(name)}&secret=$secret"
    fun contact(name: String, key: String, type: Int) = "meshcore://contact/add?name=${enc(name)}&public_key=$key&type=$type"
    fun wifi(name: String, password: String): String { fun e(s: String) = s.replace(Regex("([\\\\;,:\"])"), "\\\\$1")
        return "WIFI:T:${if (password.isEmpty()) "nopass" else "WPA"};S:${e(name)};" + (if (password.isEmpty()) "" else "P:${e(password)};") + ";" }
    /** Black squares with the quiet border required by readers; scaled when drawn. */
    fun matrix(text: String): BitMatrix { require(text.toByteArray().size in 1..1500) { "Textul este gol sau prea lung pentru un cod ușor de citit" }
        return QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 1, 1, mapOf<EncodeHintType, Any>(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 4) +
            // The UTF-8 mark confuses some readers, so it is written only when the text needs it.
            (if (text.all { it.code < 128 }) emptyMap() else mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))) }
}
