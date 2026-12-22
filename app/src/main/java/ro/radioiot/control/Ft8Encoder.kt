package ro.radioiot.control

import java.math.BigInteger
import java.util.Locale
import kotlin.math.*

/** FT8/FT4 transmit side: 77-bit message packing, CRC-14, LDPC(174,91), Gray/Costas and GFSK.
 * Ported from ft8_lib (Karlis Goba YL3JG, MIT licence, native/ft8_lib/LICENSE), which also provides the receiver.
 */
object Ft8Encoder {
    private const val FULL = " 0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ+-./?"
    private const val GRID = 32400
    private val generator: List<IntArray> = (
        "8329ce11bf31eaf509f27fc0 761c264e25c2593354931320 dc265902fb277c6410a1bdc0 1b3f417858cd2dd33ec7f620 " +
        "09fda4fee04195fd034783a0 077cccc11b8873ed5c3d48a0 29b62afe3ca036f4fe1a9da0 6054faf5f35d96d3b0c8c3e0 " +
        "e20798e4310eed27884ae900 775c9c08e80e26ddae563180 b0b811028c2bf997213487c0 18a0c9231fc60adf5c5ea320 " +
        "76471e8302a0721e01b12b80 ffbccb80ca8341fafb47b2e0 66a72a158f9325a2bf671700 c4243689fe85b1c51363a180 " +
        "0dff739414d1a1b34b1c2700 15b48830636c8b99894972e0 29a89c0d3de81d665489b0e0 4f126f37fa51cbe61bd6b940 " +
        "99c47239d0d97d3c84e09400 1919b75119765621bb4f1e80 09db12d731faee0b86df6b80 488fc33df43fbdeea4eafb40 " +
        "827423ee40b675f756eb5fe0 abe197c484cb74757144a9a0 2b500e4bc0ec5a6d2bdbdd00 c474aa53d702187616693600 " +
        "8eba1a13db3390bd6718cec0 753844673a27782cc42012e0 06ff83a145c37035a5c12680 3b37417858cc2dd33ec3f620 " +
        "9a4a5a28ee17ca9c324842c0 bc29f465309c977e89610a40 2663ae6ddf8b5ce2bb294880 46f231efe457034c18144180 " +
        "3fb2ce85abe9b0c72e06fbe0 de87481f282c153971a0a2e0 fcd7ccf23c69fa99bba14120 f0261447e9490ca8e474cec0 " +
        "4410115818196f95cdd70120 088fc31df4bfbde2a4eafb40 b8fef1b6307729fb0a078c00 5afea7acccb77bbc9d99a900 " +
        "49a7016ac653f65ecdc90760 1944d085be4e7da8d6cc7d00 251f62adc4032f0ee7140020 56471f8702a0721e00b12b80 " +
        "2b8e4923f2dd51e2d537fa00 6b550a40a66f4755de95c260 a18ad28d4e27fe92a4f6c840 10c2e586388cb82a3d807580 " +
        "ef34a41817ee02133db2eb00 7e9c0c54325a9c15836e0000 3693e572d1fde4cdf079e860 bfb2cec5abe1b0c72e07fbe0 " +
        "7ee18230c583cccc57d4b080 a066cb2fedafc9f526641260 bb23725abc47cc5f4cc4cd20 ded9dba3bee40c59b5609b40 " +
        "d9a7016ac653e6decdc90360 9ad46aed5f707f280ab5fc40 e5921c77822587316d7d3c20 4f14da8242a8b86dca733520 " +
        "8b8b507ad467d4441df770e0 22831c9cf1169467ad04b680 213b838fe2ae54c38ee71800 5d926b6dd71f085181a4e120 " +
        "66ab79d4b29ee6e69509e560 958148682d748a38dd68baa0 b8ce020cf069c32a723ab140 f4331d6d461607e957527460 " +
        "6da23ba424b9596133cf9c80 a636bcbc7b30c5fbeae67fe0 5cb0d86a07df654a9089a200 f11f106848780fc9ecdd80a0 " +
        "1fbb5364fb8d2c9d730d5ba0 fcb86bc70a50c9d02a5d0340 a534433029eac15f322e34c0 c989d9c7c3d3b8c55d751300 " +
        "7bb38b2f0186d46643ae9620 2644ebadeb44b9467d1f42c0 608cc857594bfbb55d696000 " +
        "").trim().split(Regex(" +")).map { hex -> IntArray(12) { hex.substring(it * 2, it * 2 + 2).toInt(16) } }
    private val whitening = intArrayOf(0x4A, 0x5E, 0x89, 0xB4, 0xB0, 0x8A, 0x79, 0x55, 0xBE, 0x28)
    private val costas8 = intArrayOf(3, 1, 4, 0, 6, 5, 2)
    private val costas4 = arrayOf(intArrayOf(0, 1, 3, 2), intArrayOf(1, 0, 2, 3), intArrayOf(2, 3, 1, 0), intArrayOf(3, 2, 0, 1))
    private val gray8 = intArrayOf(0, 1, 3, 2, 5, 6, 4, 7)
    private val gray4 = intArrayOf(0, 1, 3, 2)

    private fun baseCall(call: String): Long? {
        val c = when { call.length in 3..6 && call[2].isDigit() -> call; call.length in 3..5 && call[1].isDigit() -> " $call"; else -> return null }.padEnd(6)
        val alnum = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"; val letters = " ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val v = intArrayOf((" $alnum").indexOf(c[0]), alnum.indexOf(c[1]), "0123456789".indexOf(c[2]), letters.indexOf(c[3]), letters.indexOf(c[4]), letters.indexOf(c[5]))
        if (v.any { it < 0 }) return null
        return ((((v[0] * 36L + v[1]) * 10 + v[2]) * 27 + v[3]) * 27 + v[4]) * 27 + v[5]
    }
    /** 28 bits plus the /P flag. */
    private fun call29(s: String): Long? {
        when (s) { "DE" -> return 0; "QRZ" -> return 2; "CQ" -> return 4 }
        val portable = s.endsWith("/P"); val n = baseCall(s.removeSuffix("/P")) ?: return null
        return ((2063592L + 4194304L + n) shl 1) or (if (portable) 1 else 0)
    }
    private fun report(s: String): Int? = when {
        s.isEmpty() -> GRID + 1; s == "RRR" -> GRID + 2; s == "RR73" -> GRID + 3; s == "73" -> GRID + 4
        Regex("[A-R]{2}[0-9]{2}").matches(s) -> ((s[0] - 'A') * 18 + (s[1] - 'A')) * 100 + s.substring(2).toInt()
        Regex("R?[+-][0-9]{2}").matches(s) -> { val dd = s.removePrefix("R").toInt(); if (dd !in -30..32) null else (GRID + 35 + dd) or (if (s[0] == 'R') 0x8000 else 0) }
        else -> null
    }
    /** Ten bytes holding 77 bits, most significant first. */
    fun pack(message: String): IntArray {
        val text = message.trim().uppercase(Locale.ROOT).replace(Regex(" +"), " "); require(text.isNotEmpty()) { "Mesaj gol" }
        val t = text.split(' ')
        if (t.size in 2..3) {
            val to = call29(t[0]); val de = call29(t[1]); val extra = report(t.getOrElse(2) { "" })
            if (to != null && de != null && de > 4 && extra != null) {
                val type = if (t[0].endsWith("/P") || t[1].endsWith("/P")) 2 else 1
                return bytes(BigInteger.valueOf(to).shiftLeft(29).add(BigInteger.valueOf(de)).shiftLeft(16).add(BigInteger.valueOf(extra.toLong())).shiftLeft(3).add(BigInteger.valueOf(type.toLong())))
            }
        }
        require(text.length <= 13 && text.all { it in FULL }) { "Mesaj FT8/FT4 invalid: «CQ YO4XYZ KN44», «DL1ABC YO4XYZ -10» sau text liber de maximum 13 caractere" }
        var n = BigInteger.ZERO
        // ft8_lib and WSJT-X right-align free text; trailing blanks are trimmed by receivers either way.
        text.padEnd(13).forEach { n = n.multiply(BigInteger.valueOf(42)).add(BigInteger.valueOf(FULL.indexOf(it).toLong())) }
        return bytes(n.shiftLeft(6))
    }
    private fun bytes(bits77: BigInteger): IntArray { val v = bits77.shiftLeft(3); return IntArray(10) { v.shiftRight(8 * (9 - it)).toInt() and 255 } }

    private fun codeword(payload: IntArray): BooleanArray {
        val a = IntArray(12); for (i in 0..9) a[i] = payload[i]; a[9] = a[9] and 0xf8
        var crc = 0
        for (i in 0 until 82) { if (i % 8 == 0) crc = crc xor (a[i / 8] shl 6); crc = if (crc and 0x2000 != 0) (crc shl 1) xor 0x2757 else crc shl 1; crc = crc and 0xffff }
        crc = crc and 0x3fff
        a[9] = a[9] or (crc shr 11); a[10] = (crc shr 3) and 255; a[11] = (crc shl 5) and 255
        return BooleanArray(174) { i -> if (i < 91) (a[i / 8] shr (7 - i % 8)) and 1 == 1 else { var p = 0; for (j in 0..11) p += Integer.bitCount(a[j] and generator[i - 91][j]); p % 2 == 1 } }
    }
    fun tones(message: String, ft4: Boolean): IntArray {
        val p = pack(message); var at = 0
        if (ft4) {
            val c = codeword(IntArray(10) { p[it] xor whitening[it] })
            return IntArray(105) { i -> when (i) {
                0, 104 -> 0; in 1..4 -> costas4[0][i - 1]; in 34..37 -> costas4[1][i - 34]; in 67..70 -> costas4[2][i - 67]; in 100..103 -> costas4[3][i - 100]
                else -> { val v = (if (c[at]) 2 else 0) + (if (c[at + 1]) 1 else 0); at += 2; gray4[v] } } }
        }
        val c = codeword(p)
        return IntArray(79) { i -> when (i) {
            in 0..6 -> costas8[i]; in 36..42 -> costas8[i - 36]; in 72..78 -> costas8[i - 72]
            else -> { val v = (if (c[at]) 4 else 0) + (if (c[at + 1]) 2 else 0) + (if (c[at + 2]) 1 else 0); at += 3; gray8[v] } } }
    }

    private fun erf(x: Double): Double { // Abramowitz-Stegun 7.1.26, error below 1.5e-7
        val t = 1 / (1 + 0.3275911 * abs(x)); val y = 1 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-x * x)
        return if (x < 0) -y else y
    }
    /** GFSK audio at 48 kHz with [hz] as the lowest tone. */
    fun audio(message: String, ft4: Boolean, hz: Double): FloatArray {
        require(hz in 200.0..2800.0) { "Tonul audio trebuie să fie între 200 și 2800 Hz" }
        val s = tones(message, ft4); val n = if (ft4) 2304 else 7680; val bt = if (ft4) 1.0 else 2.0; val k = PI * sqrt(2 / ln(2.0))
        val pulse = DoubleArray(3 * n) { val t = it.toDouble() / n - 1.5; (erf(k * bt * (t + .5)) - erf(k * bt * (t - .5))) / 2 }
        val step = DoubleArray((s.size + 2) * n)
        val spacing = 2 * PI / n
        for (i in -1..s.size) { val tone = s[i.coerceIn(s.indices)]; for (j in pulse.indices) { val at = i * n + j; if (at in step.indices) step[at] += spacing * tone * pulse[j] } }
        val out = FloatArray(s.size * n); var phase = 0.0; val ramp = n / 8
        for (i in out.indices) {
            phase += 2 * PI * hz / 48000 + step[i + n]
            val edge = min(i, out.size - 1 - i); val g = if (edge < ramp) (1 - cos(PI * edge / ramp)) / 2 else 1.0
            out[i] = (sin(phase) * g * .9).toFloat()
        }
        return out
    }
}
