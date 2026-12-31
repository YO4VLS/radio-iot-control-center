package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** Raw compact position of an aircraft; it becomes a place only together with a second message or a known earlier place. */
data class CprPart(val odd: Boolean, val lat: Int, val lon: Int, val surface: Boolean)

/** What one ship or aircraft said in one message. A field that was not transmitted is null or empty; [facts] are label and value, ready to be shown. */
data class TrafficNews(val ship: Boolean, val id: String, val name: String = "", val kind: String = "", val glyph: Char? = null, val lat: Double? = null, val lon: Double? = null, val speed: Double? = null, val course: Double? = null,
    val altitude: Int? = null, val ground: Boolean = false, val alarm: String? = null, val facts: List<Pair<String, String>> = emptyList(), val cpr: CprPart? = null) {
    fun words() = (listOf(name, kind, alarm.orEmpty()).filter { it.isNotBlank() } + facts.map { "${it.first}: ${it.second}" }).joinToString(" • ")
}

private fun num(v: Double, d: Int = 1) = String.format(Locale.US, "%.${d}f", v).replace('.', ',')
private class Bits(val b: ByteArray) {
    val size = b.size * 8
    fun get(at: Int, n: Int): Long { require(at + n <= size); var v = 0L; for (i in at until at + n) v = (v shl 1) or ((b[i / 8].toInt() ushr (7 - i % 8)) and 1).toLong(); return v }
    fun int(at: Int, n: Int) = get(at, n).toInt()
    fun signed(at: Int, n: Int): Long { val v = get(at, n); return if (v and (1L shl (n - 1)) != 0L) v - (1L shl n) else v }
    fun text(at: Int, n: Int): String { val s = StringBuilder(); for (k in 0 until min(n, size - at) / 6) { val v = int(at + k * 6, 6); if (v == 0) break; s.append(if (v < 32) (v + 64).toChar() else v.toChar()) }; return s.toString().trim() }
}

/** AIS messages in words. Layouts: ITU-R M.1371, as described field by field in the public gpsd AIVDM document. */
object AisWords {
    private val status = listOf("în mers, cu motorul", "la ancoră", "fără comandă", "manevră limitată", "limitată de pescaj", "acostată", "eșuată", "pescuiește", "în mers, cu vele")
    private val aids = mapOf(1 to "punct de referință", 2 to "RACON", 3 to "structură fixă în larg", 5 to "lumină", 6 to "lumină cu sectoare", 7 to "aliniament, lumina din față", 8 to "aliniament, lumina din spate", 9 to "baliză cardinală nord", 10 to "baliză cardinală est", 11 to "baliză cardinală sud", 12 to "baliză cardinală vest",
        13 to "baliză babord", 14 to "baliză tribord", 15 to "baliză șenal preferat, babord", 16 to "baliză șenal preferat, tribord", 17 to "baliză pericol izolat", 18 to "baliză ape sigure", 19 to "baliză marcaj special", 20 to "geamandură cardinală nord", 21 to "geamandură cardinală est", 22 to "geamandură cardinală sud", 23 to "geamandură cardinală vest",
        24 to "geamandură babord", 25 to "geamandură tribord", 26 to "geamandură șenal preferat, babord", 27 to "geamandură șenal preferat, tribord", 28 to "geamandură pericol izolat", 29 to "geamandură ape sigure", 30 to "geamandură marcaj special", 31 to "navă-far sau platformă")
    /** Country codes on which two independent public tables, pyais and OpenCPN, agree. */
    private const val COUNTRIES = "AL:201 AD:202 AT:203 PT:204,255,263 BE:205 BY:206 BG:207 VA:208 CY:209-210,212 DE:211,218 GE:213 MD:214 MT:215,229,248-249,256 AM:216 DK:219-220 ES:224-225 FR:226-228 FI:230 FO:231 GB:232-235 GI:236 GR:237,239-241 HR:238 MA:242 HU:243 NL:244-246 IT:247 IE:250 IS:251 LI:252 LU:253 MC:254 NO:257-259 PL:261 ME:262 RO:264 SE:265-266 SK:267 SM:268 CH:269 CZ:270 TR:271 UA:272 RU:273 MK:274 LV:275 EE:276 LT:277 SI:278 RS:279 AI:301 US:303,338,366-369 AG:304-305 AW:307 BS:308-309,311 BM:310 BZ:312 BB:314 CA:316 KY:319 CR:321 CU:323 DM:325 GP:329 GD:330 GL:331 GT:332 HN:334 HT:336 JM:339 KN:341 LC:343 MX:345 MQ:347 MS:348 NI:350 PA:351-357,370-374 PR:358 SV:359 PM:361 TT:362 TC:364 VC:375-377 VG:378 AF:401 SA:403 BD:405 BH:408 BT:410 CN:412-414 TW:416 LK:417 IN:419 IR:422 AZ:423 IQ:425 IL:428 JP:431-432 TM:434 KZ:436 UZ:437 JO:438 KR:440-441 PS:443 KP:445 KW:447 LB:450 KG:451 MO:453 MV:455 MN:457 NP:459 OM:461 PK:463 QA:466 SY:468 AE:470-471 TJ:472 YE:473,475 HK:477 BA:478 AU:503 MM:506 BN:508 FM:510 PW:511 NZ:512 KH:514-515 CX:516 CK:518 FJ:520 CC:523 ID:525 KI:529 LA:531 MY:533 MP:536 MH:538 NC:540 NU:542 NR:544 PF:546 PH:548 PG:553 PN:555 SB:557 AS:559 WS:561 SG:563-566 TH:567 TO:570 TV:572 VN:574 VU:576-577 WF:578 ZA:601 AO:603 DZ:605 TF:607 BI:609 BJ:610 BW:611 CF:612 CM:613 KM:616,620 CV:617 CI:619 DJ:621 EG:622 ET:624 ER:625 GA:626 GH:627 GM:629 GW:630 GQ:631 GN:632 BF:633 KE:634 LR:636-637 LY:642 LS:644 MU:645 MG:647 ML:649 MZ:650 MR:654 MW:655 NE:656 NG:657 NA:659 RE:660 RW:661 SD:662 SN:663 SC:664 SH:665 SO:666 SL:667 ST:668 SZ:669 TD:670 TG:671 TN:672 TZ:674,677 UG:675 CD:676 ZM:678 ZW:679 AR:701 BR:710 BO:720 CL:725 CO:730 EC:735 GY:750 PY:755 PE:760 SR:765 UY:770 VE:775"
    private val lands by lazy { COUNTRIES.split(' ').flatMap { e -> val (c, l) = e.split(':'); l.split(',').flatMap { r -> val x = r.split('-').map(String::toInt); (x.first()..x.last()).map { it to c } } }.toMap() }
    /** The country code of the station, from the digits reserved for it; the place of those digits depends on the kind of station. */
    fun country(mmsi: String): String? { val m = when { mmsi.startsWith("00") -> mmsi.substring(2, 5); mmsi.startsWith("111") -> mmsi.substring(3, 6); mmsi.startsWith("98") || mmsi.startsWith("99") -> mmsi.substring(2, 5); mmsi.startsWith("97") -> return null; else -> mmsi.take(3) }; return lands[m.toInt()] }

    fun shipType(v: Int): String { val group = when (v / 10) { 2 -> "vehicul cu efect de sol"; 4 -> "navă rapidă"; 6 -> "navă de pasageri"; 7 -> "cargou"; 8 -> "tanc petrolier sau chimic"; 9 -> "alt tip de navă"; else -> "" }
        return when (v) { 30 -> "navă de pescuit"; 31 -> "remorcher cu tractare"; 32 -> "remorcher cu tractare lungă"; 33 -> "dragă sau lucrări subacvatice"; 34 -> "operațiuni cu scafandri"; 35 -> "navă militară"; 36 -> "velier"; 37 -> "ambarcațiune de agrement"
            50 -> "pilotină"; 51 -> "navă de căutare și salvare"; 52 -> "remorcher"; 53 -> "navă de serviciu portuar"; 54 -> "navă antipoluare"; 55 -> "navă a autorităților"; 58 -> "transport medical"; 59 -> "navă necombatantă"
            else -> if (group.isEmpty()) "" else group + if (v % 10 in 1..4) ", marfă periculoasă categoria ${"ABCD"[v % 10 - 1]}" else "" } }

    /** Types whose layout is not interpreted here; the caller may still tell who transmitted. */
    fun type(b: ByteArray) = (b[0].toInt() and 255) shr 2
    val known = setOf(1, 2, 3, 4, 5, 9, 14, 18, 19, 21, 24, 27)
    fun mmsi(b: ByteArray): String? { if (b.size < 5) return null; val v = Bits(b).get(8, 30); val t = type(b)
        // Coast stations and navigation aids of coast stations begin with zeros; for a ship that is an error.
        return if (t !in 1..28 || v !in (if (t in setOf(4, 11, 16, 17, 20, 22, 23, 12, 14, 10, 6, 7, 8, 13, 25, 26)) 1_000_000L else 100_000_000L)..999_999_999L) null else "%09d".format(v) }

    /** Null when the type is not interpreted, the length is wrong or a field is outside its range. */
    fun read(b: ByteArray): TrafficNews? { val id = mmsi(b) ?: return null; val t = type(b); val x = Bits(b)
        val fits = when (t) { 1, 2, 3, 4, 9, 18 -> b.size == 21; 19 -> b.size == 39; 5 -> b.size == 53; 21 -> b.size in 34..45; 14 -> b.size in 6..126; 27 -> b.size == 12 || b.size == 21
            24 -> when (x.int(38, 2)) { 0 -> b.size == 20 || b.size == 21; 1 -> b.size == 21; else -> false }; else -> false }
        return if (!fits) null else runCatching { fields(t, id, x) }.getOrNull() }

    private fun fields(t: Int, id: String, x: Bits): TrafficNews {
        val f = ArrayList<Pair<String, String>>(); fun add(k: String, v: String?) { if (!v.isNullOrBlank()) f += k to v }
        fun angle(v: Double) = "${num(v)}°"
        fun place(at: Int, wide: Int = 28, div: Double = 600000.0): Pair<Double, Double>? { val lon = x.signed(at, wide) / div; val lat = x.signed(at + wide, wide - 1) / div
            require(abs(lat) <= 90 || lat == 91.0); require(abs(lon) <= 180 || lon == 181.0); return if (abs(lat) <= 90 && abs(lon) <= 180) lat to lon else null }
        fun size(at: Int) { val a = x.int(at, 9); val c = x.int(at + 9, 9); val p = x.int(at + 18, 6); val s = x.int(at + 24, 6); if (a + c > 0) add("Dimensiuni", "${a + c} × ${p + s} m") }
        val alert = when { id.startsWith("970") -> "Transponder de căutare și salvare (SART)"; id.startsWith("972") -> "Om la apă (MOB)"; id.startsWith("974") -> "Radiobaliză de urgență (EPIRB)"; else -> null }
        when (t) {
            1, 2, 3, 18, 19 -> { val old = t == 18 || t == 19; val p = place(if (old) 57 else 61); val sog = x.int(if (old) 46 else 50, 10); val cog = x.int(if (old) 112 else 116, 12); val hdg = x.int(if (old) 124 else 128, 9); require(cog <= 3600)
                val st = if (old) 15 else x.int(38, 4); if (!old) { add("Stare", if (st == 14) "transponder de salvare activ" else status.getOrNull(st)); val r = x.signed(42, 8).toInt(); if (r != 0 && abs(r) <= 126) add("Întoarcere", "${num((r / 4.733).pow(2), 0)}°/min spre ${if (r > 0) "dreapta" else "stânga"}") }
                if (sog < 1023) add("Viteză", if (sog == 1022) "peste 102 kn" else "${num(sog / 10.0)} kn (${num(sog * .1852, 0)} km/h)"); if (cog < 3600) add("Drum", angle(cog / 10.0)); if (hdg < 360) add("Cap", "$hdg°")
                var name = ""; var kind = ""; if (t == 19) { name = x.text(143, 120); kind = shipType(x.int(263, 8)); size(271) }
                return TrafficNews(true, id, name, kind.ifEmpty { if (old) "" else "" }, if (alert != null) null else 's', p?.first, p?.second, if (sog < 1022) sog / 10.0 else null, if (cog < 3600) cog / 10.0 else null, alarm = alert ?: if (st == 14) "Transponder de salvare activ" else null, facts = f + (if (p == null) listOf("Poziție" to "netransmisă") else emptyList())) }
            4 -> { val p = place(79); if (x.int(38, 14) in 1..9999 && x.int(61, 5) < 24 && x.int(66, 6) < 60) add("Ora stației", "%02d.%02d.%d %02d:%02d UTC".format(x.int(56, 5), x.int(52, 4), x.int(38, 14), x.int(61, 5), x.int(66, 6)))
                return TrafficNews(true, id, kind = "stație de coastă", glyph = '#', lat = p?.first, lon = p?.second, facts = f) }
            5 -> { val imo = x.get(40, 30); if (imo in 1_000_000..9_999_999) add("Număr IMO", "$imo"); add("Indicativ radio", x.text(70, 42)); add("Destinație", x.text(302, 120))
                val mo = x.int(274, 4); val d = x.int(278, 5); val h = x.int(283, 5); val mi = x.int(288, 6); if (mo in 1..12 && d in 1..31) add("Sosire estimată", "%02d.%02d".format(d, mo) + if (h < 24 && mi < 60) " %02d:%02d UTC".format(h, mi) else "")
                val dr = x.int(294, 8); if (dr > 0) add("Pescaj", "${num(dr / 10.0)} m"); size(240); return TrafficNews(true, id, x.text(112, 120), shipType(x.int(232, 8)), 's', facts = f, alarm = alert) }
            9 -> { val p = place(61); val alt = x.int(38, 12); val sog = x.int(50, 10); val cog = x.int(116, 12); require(cog <= 3600); if (alt < 4095) add("Altitudine", "$alt m"); if (sog < 1023) add("Viteză", "$sog kn (${num(sog * 1.852, 0)} km/h)"); if (cog < 3600) add("Drum", angle(cog / 10.0))
                return TrafficNews(true, id, kind = "aeronavă de căutare și salvare", glyph = '^', lat = p?.first, lon = p?.second, speed = if (sog < 1022) sog.toDouble() else null, course = if (cog < 3600) cog / 10.0 else null, facts = f) }
            14 -> { add("Mesaj de siguranță", x.text(40, x.size - 40)); return TrafficNews(true, id, facts = f, alarm = alert) }
            21 -> { val p = place(164); add("Marcaj", aids[x.int(38, 5)]); size(219); if (x.int(253, 6) < 60 && x.int(259, 1) == 1) add("Atenție", "marcajul nu este la locul lui"); if (x.int(269, 1) == 1) add("Fel", "marcaj virtual, fără semn pe apă")
                return TrafficNews(true, id, x.text(43, 120) + if (x.size >= 278 && x.text(43, 120).length == 20) x.text(272, x.size - 272) else "", "semn de navigație", 'n', p?.first, p?.second, facts = f) }
            24 -> { if (x.int(38, 2) == 0) return TrafficNews(true, id, x.text(40, 120)); add("Indicativ radio", x.text(90, 42)); add("Fabricant", x.text(48, 18))
                // A craft of a larger ship gives that ship's number instead of its own size.
                if (id.startsWith("98")) { val m = x.get(132, 30); if (m in 100_000_000..999_999_999) add("Nava de care ține", "$m") } else size(132); return TrafficNews(true, id, kind = shipType(x.int(40, 8)), facts = f) }
            else -> { val p = place(44, 18, 600.0); val sog = x.int(79, 6); val cog = x.int(85, 9); add("Stare", status.getOrNull(x.int(40, 4))); if (sog < 63) add("Viteză", "$sog kn (${num(sog * 1.852, 0)} km/h)"); if (cog < 360) add("Drum", "$cog°")
                return TrafficNews(true, id, glyph = 's', lat = p?.first, lon = p?.second, speed = if (sog < 63) sog.toDouble() else null, course = if (cog < 360) cog.toDouble() else null, facts = f, alarm = alert) }
        }
    }
    fun line(n: TrafficNews) = (listOf(n.name, n.kind, n.alarm.orEmpty()).filter { it.isNotBlank() } + (if (n.lat != null && n.lon != null) listOf(String.format(Locale.US, "%.5f, %.5f", n.lat, n.lon)) else emptyList()) + n.facts.map { "${it.first}: ${it.second}" }).joinToString(" • ")
}

/** ADS-B extended squitter in words. The caller has verified the checksum. */
object AdsbWords {
    private const val CHARS = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ##### ###############0123456789######"
    private val kinds = mapOf(41 to "avion ușor", 42 to "avion mic", 43 to "avion mare", 44 to "avion mare cu turbulență puternică", 45 to "avion greu", 46 to "avion de mare performanță", 47 to "elicopter", 31 to "planor", 32 to "balon sau dirijabil", 33 to "parașutist", 34 to "ultraușor sau parapantă", 36 to "dronă", 37 to "vehicul spațial",
        21 to "vehicul de urgență la sol", 22 to "vehicul de serviciu la sol", 23 to "obstacol fix")
    private val emergencies = listOf("", "urgență generală", "urgență medicală", "combustibil minim", "fără comunicații radio", "intervenție ilegală", "aeronavă căzută", "")
    fun squawkAlarm(s: String) = when (s) { "7500" -> "Cod 7500: deturnare"; "7600" -> "Cod 7600: legătura radio pierdută"; "7700" -> "Cod 7700: urgență"; else -> null }
    private fun movement(m: Int): Double? = when (m) { 1 -> 0.0; in 2..8 -> .125 * (m - 1); in 9..12 -> 1 + (m - 9) * .25; in 13..38 -> 2 + (m - 13) * .5; in 39..93 -> 15.0 + m - 39; in 94..108 -> 70 + (m - 94) * 2.0; in 109..123 -> 100 + (m - 109) * 5.0; 124 -> 175.0; else -> null }

    fun read(b: ByteArray): TrafficNews? { if (b.size != 14) return null; val x = Bits(b); val df = x.int(0, 5); if (df != 17 && df != 18) return null
        // Ground services use the same frame for other contents; only those with the aircraft's own layout are read.
        if (df == 18 && x.int(5, 3) !in setOf(0, 1, 2, 5, 6)) return null
        val id = "%06X".format(x.int(8, 24)); fun me(at: Int, n: Int) = x.int(32 + at, n)
        val tc = me(0, 5); val f = ArrayList<Pair<String, String>>()
        fun cpr(surface: Boolean) = CprPart(me(21, 1) == 1, me(22, 17), me(39, 17), surface)
        return when (tc) {
            in 1..4 -> { val s = (0..7).map { CHARS[me(8 + 6 * it, 6)] }.joinToString("").trim(); val k = tc * 10 + me(5, 3); TrafficNews(false, id, if ('#' in s) "" else s, kinds[k].orEmpty(), if (k == 47) 'X' else if (k == 31) 'g' else if (k == 32) 'O' else '^') }
            in 5..8 -> { val v = movement(me(5, 7)); if (v != null) f += "Viteză la sol" to "${num(v, if (v < 10) 1 else 0)} kn"; val c = if (me(12, 1) == 1) me(13, 7) * 360 / 128.0 else null; if (c != null) f += "Drum" to "${num(c, 0)}°"; TrafficNews(false, id, speed = v, course = c, ground = true, facts = f, cpr = cpr(true)) }
            in 9..18 -> { val a = me(8, 12); val alt = if (a and 16 != 0) (((a and 0xfe0) shr 1) or (a and 15)) * 25 - 1000 else null
                f += "Altitudine" to (if (alt != null) "$alt ft (${(alt * .3048).roundToInt()} m)" else if (a == 0) "netransmisă" else "codată Gillham, neinterpretată"); TrafficNews(false, id, altitude = alt, facts = f, cpr = cpr(false)) }
            in 20..22 -> TrafficNews(false, id, facts = listOf("Înălțime GNSS" to "transmisă, neinterpretată"), cpr = cpr(false))
            19 -> { val st = me(5, 3); if (st !in 1..4) return TrafficNews(false, id); val k = if (st == 2 || st == 4) 4 else 1; var v: Double? = null; var c: Double? = null
                if (st <= 2) { val e = me(14, 10); val n = me(25, 10); if (e > 0 && n > 0) { val ve = (e - 1) * k * (if (me(13, 1) == 1) -1 else 1); val vn = (n - 1) * k * (if (me(24, 1) == 1) -1 else 1); v = hypot(ve.toDouble(), vn.toDouble()); c = (Math.toDegrees(atan2(ve.toDouble(), vn.toDouble())) + 360) % 360
                        f += "Viteză la sol" to "${num(v, 0)} kn (${num(v * 1.852, 0)} km/h)"; f += "Drum" to "${num(c, 0)}°" } }
                else { if (me(13, 1) == 1) { c = me(14, 10) * 360 / 1024.0; f += "Cap" to "${num(c, 0)}°" }; val s = me(25, 10); if (s > 0) f += (if (me(24, 1) == 1) "Viteză față de aer (TAS)" else "Viteză indicată (IAS)") to "${(s - 1) * k} kn" }
                val r = me(37, 9); if (r > 0) { val ft = (r - 1) * 64; f += "Urcă sau coboară" to if (ft == 0) "zbor orizontal" else "${if (me(36, 1) == 1) "coboară" else "urcă"} $ft ft/min (${num(ft * .00508)} m/s)" }
                TrafficNews(false, id, speed = v, course = c, facts = f) }
            28 -> { if (me(5, 3) != 1) return TrafficNews(false, id); val e = me(8, 3); fun bit(at: Int) = me(at, 1)
                val s = "${bit(16) * 4 + bit(14) * 2 + bit(12)}${bit(22) * 4 + bit(20) * 2 + bit(18)}${bit(15) * 4 + bit(13) * 2 + bit(11)}${bit(23) * 4 + bit(21) * 2 + bit(19)}"
                f += "Cod transponder" to s; f += "Urgență" to emergencies[e].ifEmpty { "nu" }; TrafficNews(false, id, alarm = emergencies[e].takeIf { it.isNotEmpty() }?.replaceFirstChar { it.uppercase() } ?: squawkAlarm(s) ?: "", facts = f) }
            29 -> { if (me(5, 2) != 1) return TrafficNews(false, id); val a = me(9, 11); if (a > 0) f += "Altitudine aleasă" to "${(a - 1) * 32} ft"; val q = me(20, 9); if (q > 0) f += "Presiune reglată" to "${num(800 + (q - 1) * .8)} hPa"; if (me(29, 1) == 1) f += "Cap ales" to "${num(me(30, 9) * 180 / 256.0, 0)}°"; TrafficNews(false, id, facts = f) }
            else -> TrafficNews(false, id)
        }
    }

    /** Compact position reporting: latitude zones shrink in longitude towards the poles. */
    fun zones(lat: Double): Int { val a = abs(lat); return if (a < 1e-9) 59 else if (a > 87) 1 else if (a == 87.0) 2 else floor(2 * PI / acos(1 - (1 - cos(PI / 30)) / cos(PI / 180 * a).pow(2))).toInt() }
    private fun mod(a: Double, b: Double) = a - b * floor(a / b)
    /** Two airborne messages, one even and one odd, give the place without any other knowledge. */
    fun pair(even: CprPart, odd: CprPart, oddIsNewer: Boolean): Pair<Double, Double>? { if (even.surface || odd.surface) return null; val s = 131072.0; val y0 = even.lat / s; val y1 = odd.lat / s; val j = floor(59 * y0 - 60 * y1 + .5)
        var a = 6.0 * (mod(j, 60.0) + y0); var b = 360.0 / 59 * (mod(j, 59.0) + y1); if (a >= 270) a -= 360; if (b >= 270) b -= 360; if (abs(a) > 90 || abs(b) > 90 || zones(a) != zones(b)) return null
        val lat = if (oddIsNewer) b else a; val nl = zones(lat); val ni = max(nl - (if (oddIsNewer) 1 else 0), 1); val x0 = even.lon / s; val x1 = odd.lon / s; val m = floor(x0 * (nl - 1) - x1 * nl + .5)
        var lon = 360.0 / ni * (mod(m, ni.toDouble()) + if (oddIsNewer) x1 else x0); if (lon >= 180) lon -= 360; return lat to lon }
    /** One message close to a known place: 180 nautical miles in the air, 45 on the ground. */
    fun near(p: CprPart, ref: Pair<Double, Double>): Pair<Double, Double>? { val turn = if (p.surface) 90.0 else 360.0; val y = p.lat / 131072.0; val x = p.lon / 131072.0; val d = turn / if (p.odd) 59 else 60
        val lat = d * (floor(ref.first / d) + floor(.5 + mod(ref.first, d) / d - y) + y); if (abs(lat) > 90) return null
        val w = turn / max(zones(lat) - (if (p.odd) 1 else 0), 1); var lon = w * (floor(ref.second / w) + floor(.5 + mod(ref.second, w) / w - x) + x); if (lon >= 180) lon -= 360; if (lon < -180) lon += 360; return lat to lon }
}

/** Everything known about one ship or aircraft; a copy, safe to read on any thread. */
data class Craft(val ship: Boolean, val id: String, val name: String, val kind: String, val glyph: Char, val lat: Double?, val lon: Double?, val speed: Double?, val course: Double?, val altitude: Int?, val ground: Boolean, val alarm: String?,
    val facts: List<Pair<String, String>>, val channels: List<Long>, val first: Long, val last: Long, val placeAt: Long, val count: Int, val trail: List<AprsPosition>) {
    val title get() = name.ifBlank { (if (ship) "MMSI " else "ICAO ") + id }
}

/** Ships and aircraft heard by the receiver of the application. Nothing is asked from the internet and nothing is written on the phone. */
class TrafficBook(private val limit: Int = 500) {
    companion object { const val SHIP_MS = 3_600_000L; const val PLANE_MS = 600_000L; private const val PAIR_MS = 10_000L; private const val TRAIL = 200
        fun channel(hz: Long) = when (hz) { 161_975_000L -> "AIS 1 • 161,975 MHz"; 162_025_000L -> "AIS 2 • 162,025 MHz"; 1_090_000_000L -> "1090 MHz"; else -> "${num(hz / 1e6, 3)} MHz" }
        private fun km(a: Pair<Double, Double>, y: Double, x: Double) = AprsProtocol.distance(a.first, a.second, y, x) }
    private class Entry(val ship: Boolean, val id: String, val first: Long) { var name = ""; var kind = ""; var glyph: Char? = null; var lat: Double? = null; var lon: Double? = null; var speed: Double? = null; var course: Double? = null; var altitude: Int? = null; var ground = false; var alarm: String? = null
        val facts = LinkedHashMap<String, String>(); val channels = sortedSetOf<Long>(); var last = first; var placeAt = 0L; var count = 0; val trail = ArrayDeque<AprsPosition>(); var even: Pair<CprPart, Long>? = null; var odd: Pair<CprPart, Long>? = null }
    private val all = LinkedHashMap<String, Entry>()
    /** Where the receiver is, when known: needed only for aircraft that were first heard on the ground. */
    @Volatile var here: Pair<Double, Double>? = null
    @Volatile var revision = 0L; private set

    @Synchronized fun add(n: TrafficNews, hz: Long, now: Long) {
        trim(now); val key = (if (n.ship) "s" else "p") + n.id; val e = all.getOrPut(key) { Entry(n.ship, n.id, now) }; e.last = max(e.last, now); e.count++; e.channels += hz
        if (n.name.isNotBlank()) e.name = n.name; if (n.kind.isNotBlank()) e.kind = n.kind; n.glyph?.let { g -> if (e.glyph == null || g != 's' && g != '^') e.glyph = g }; n.speed?.let { e.speed = it }; n.course?.let { e.course = it }
        if (n.altitude != null) e.altitude = n.altitude; if (n.cpr != null) e.ground = n.ground; if (n.ground) { e.altitude = null; e.facts.remove("Altitudine") }
        // An empty alarm is the message that everything is normal again.
        n.alarm?.let { e.alarm = it.ifEmpty { null } }; for ((k, v) in n.facts) e.facts[k] = v
        val p = if (n.lat != null && n.lon != null) (n.lat to n.lon).takeIf { it != (0.0 to 0.0) } else n.cpr?.let { solve(e, it, now) }
        if (p != null) { e.lat = p.first; e.lon = p.second; e.placeAt = now; e.facts.remove("Poziție"); val l = e.trail.lastOrNull(); if (l == null || km(l.lat to l.lon, p.first, p.second) > if (e.ship) .03 else .3) { e.trail.addLast(AprsPosition(p.first, p.second, '/', '.', at = now)); if (e.trail.size > TRAIL) e.trail.removeFirst() } }
        while (all.size > limit) all.entries.minByOrNull { it.value.last }?.let { all.remove(it.key) }; revision++ }

    private fun solve(e: Entry, c: CprPart, now: Long): Pair<Double, Double>? {
        if (c.odd) e.odd = c to now else e.even = c to now; val old = e.lat?.let { it to e.lon!! }?.takeIf { now - e.placeAt < PLANE_MS }
        if (old != null) { val p = AdsbWords.near(c, old) ?: return null; val hours = (now - e.placeAt) / 3.6e6
            // Faster than any aircraft in service: the earlier place was wrong, so both are forgotten.
            if (km(old, p.first, p.second) > 5 + 3700 * hours) { e.lat = null; e.lon = null; e.trail.clear(); e.even = null; e.odd = null; return null }; return p }
        if (c.surface) return here?.let { h -> AdsbWords.near(c, h)?.takeIf { km(h, it.first, it.second) < 83 } }
        val a = e.even ?: return null; val b = e.odd ?: return null; return if (abs(a.second - b.second) > PAIR_MS) null else AdsbWords.pair(a.first, b.first, c.odd) }

    private fun trim(now: Long) { if (all.values.removeAll { now - it.last > if (it.ship) SHIP_MS else PLANE_MS }) revision++ }
    /** Last heard first appearance on top: a row does not move while it is read. */
    @Synchronized fun list(ship: Boolean, now: Long): List<Craft> { trim(now); return all.values.filter { it.ship == ship }.map(::copy).sortedWith(compareByDescending<Craft> { it.alarm != null }.thenByDescending { it.first }.thenBy { it.id }) }
    /** The last heard, of both kinds. */
    @Synchronized fun recent(n: Int, now: Long): List<Craft> { trim(now); return all.values.sortedByDescending { it.last }.take(n).map(::copy) }
    @Synchronized fun clear(ship: Boolean) { all.values.removeAll { it.ship == ship }; revision++ }
    private fun copy(e: Entry) = Craft(e.ship, e.id, e.name, e.kind, e.glyph ?: if (e.ship) 's' else '^', e.lat, e.lon, e.speed, e.course, e.altitude, e.ground, e.alarm, e.facts.toList(), e.channels.toList(), e.first, e.last, e.placeAt, e.count, e.trail.toList())
}

/** The common list, filled by the receiver also while its page is closed. */
object Traffic {
    val book = TrafficBook()
    /** One short line: what it is, how high and how fast. */
    fun line(c: Craft): String = listOfNotNull(c.kind.takeIf { it.isNotBlank() }, if (c.ground) "la sol" else c.altitude?.let { "$it ft" }, c.speed?.let { "${num(it, if (it < 30) 1 else 0)} kn" }, c.course?.let { AprsGeo.compass(it) }, c.facts.firstOrNull { it.first == "Destinație" }?.let { "spre ${it.second}" }, if (c.lat == null) "fără poziție încă" else null).joinToString(" • ")
    /** An APRS packet in words, before its raw text. */
    fun aprs(raw: String): String { val p = AprsProtocol.parse(raw) ?: return raw; val m = AprsProtocol.readMessage(p.info); if (m != null) return "${p.source} către ${m.to}: ${m.text.ifBlank { if (m.ack != null) "confirmare" else "" }} • $raw"
        val at = AprsProtocol.position(p); val s = listOfNotNull(p.source, at?.let { AprsSymbols.name(it.table, it.symbol) }, at?.let { String.format(Locale.US, "%.4f, %.4f", it.lat, it.lon) }, at?.speedKnots?.takeIf { it > 0 }?.let { "${(it * 1.852).roundToInt()} km/h" }, at?.comment?.trim()?.takeIf { it.isNotBlank() }); return if (at == null) raw else s.joinToString(" • ") + " • " + raw }
}
