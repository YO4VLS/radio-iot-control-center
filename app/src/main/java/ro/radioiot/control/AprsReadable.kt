package ro.radioiot.control

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Packets are kept byte for byte (one char per byte) so that they can be gated unchanged; this is only for reading them. */
object AprsText {
    fun show(raw: String): String {
        if (raw.all { it.code < 128 } || raw.any { it.code > 255 }) return raw
        val b = raw.toByteArray(Charsets.ISO_8859_1)
        // A packet cut at its maximum length may end in the middle of a character.
        for (cut in 0..3) { if (cut >= b.size) break
            if (cut > 0 && b[b.size - cut].toInt() and 0x80 == 0) break
            utf8(b, b.size - cut)?.let { return it } }
        return String(b, runCatching { charset("windows-1252") }.getOrDefault(Charsets.ISO_8859_1))
    }
    private fun utf8(b: ByteArray, size: Int) = runCatching {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b, 0, size)).toString() }.getOrNull()
}

/** What a station says in its comment by the APRS conventions, in plain words. */
object AprsFacts {
    private val names = listOf("nord", "nord-est", "est", "sud-est", "sud", "sud-vest", "vest", "nord-vest")
    fun direction(deg: Int) = names[((deg + 22.5) / 45).toInt().mod(8)]
    /** Beaufort words on km/h limits. */
    fun wind(kmh: Double) = when { kmh < 2 -> "calm"; kmh < 12 -> "foarte slab"; kmh < 20 -> "slab"; kmh < 29 -> "moderat"; kmh < 39 -> "potrivit de tare"; kmh < 50 -> "tare"; kmh < 62 -> "foarte tare"; else -> "furtună" }
    fun pressure(hpa: Double) = when { hpa < 1000 -> "scăzută"; hpa > 1025 -> "ridicată"; else -> "obișnuită" }
    fun number(v: Double, digits: Int = 1): String { val s = String.format(Locale.US, "%.${digits}f", v); return (if (s.contains('.')) s.trimEnd('0').trimEnd('.') else s).let { if (it == "-0") "0" else it }.replace('.', ',') }
    fun altitude(comment: String) = Regex("/A=(-?[0-9]{5,6})").find(comment)?.groupValues?.get(1)?.toIntOrNull()?.let { (it * .3048).roundToInt() }
    /** Voice frequency announced at the start of the comment, for example 145.650MHz T079 -060. */
    fun frequency(comment: String): String? {
        val m = Regex("([0-9]{3}\\.[0-9]{2,3}) ?MHz", RegexOption.IGNORE_CASE).find(comment) ?: return null; val rest = comment.substring(m.range.last + 1).take(24)
        val tone = Regex("(?:^| )[TC]([0-9]{3})\\b").find(rest)?.groupValues?.get(1)?.toInt()?.takeIf { it > 0 }
        val shift = Regex("(?:^| )([+-])([0-9]{3})\\b").find(rest)
        return m.groupValues[1].replace('.', ',') + " MHz" + (tone?.let { ", ton $it Hz" } ?: "") + (shift?.let { ", decalaj ${it.groupValues[1]}${number(it.groupValues[2].toInt() / 100.0, 2)} MHz" } ?: "")
    }
    fun ssid(call: String): String? = when (call.substringAfter('-', "")) {
        "5" -> "de obicei un telefon"; "7" -> "de obicei o stație de mână"; "8" -> "de obicei o ambarcațiune sau o a doua stație mobilă"; "9" -> "de obicei o mașină"
        "10" -> "de obicei o poartă spre internet"; "11" -> "de obicei un balon sau un avion"; "13" -> "de obicei o stație meteo"; "14" -> "de obicei un camion"; else -> null
    }
    /** The part of the comment that people wrote, without the codes shown separately. */
    fun words(comment: String) = AprsText.show(comment).replace(Regex("/A=-?[0-9]{5,6}"), " ").replace(Regex("!w..!"), " ").replace(Regex("^(PHG[0-9]{4}[0-9A-Z]?/?|RNG[0-9]{4})"), "").replace(Regex("^[0-9.]{3}/[0-9.]{3}"), "").filter { it >= ' ' }.replace(Regex(" +"), " ").trim()
    /** One line for lists. */
    fun brief(d: AprsWx.Data): String = listOfNotNull(d.temperatureC?.let { number(it) + " °C" },
        d.windMps?.let { w -> val k = w * 3.6; if (k < 2) "vânt calm" else "vânt ${k.roundToInt()} km/h" + (d.windDirection?.let { " din " + direction(it) } ?: "") },
        d.pressureHpa?.let { number(it, 0) + " hPa" }).joinToString(" • ")
}
