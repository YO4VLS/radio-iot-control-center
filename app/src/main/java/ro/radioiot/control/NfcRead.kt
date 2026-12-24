package ro.radioiot.control

/** NDEF content and card family. Parsing only; nothing is written to a tag and no key is tried. */
object NfcRead {
    data class Item(val kind: String, val text: String, val link: String? = null)
    private val prefixes = arrayOf("", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:", "ftp://anonymous:anonymous@", "ftp://ftp.", "ftps://", "sftp://", "smb://", "nfs://", "ftp://", "dav://", "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:", "sip:", "sips:", "tftp:", "btspp://", "btl2cap://", "btgoep://", "tcpobex://", "irdaobex://", "file://", "urn:epc:id:", "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:", "urn:nfc:")
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 255
    private fun clean(s: String) = s.filter { !it.isISOControl() || it == '\n' }.trim().take(2000)

    fun parse(b: ByteArray, depth: Int = 0): List<Item> {
        val out = ArrayList<Item>(); var i = 0
        while (i + 3 <= b.size && out.size < 40) {
            val head = u(b, i); val typeSize = u(b, i + 1); val short = head and 0x10 != 0; var p = i + 2
            val n: Long; if (short) n = u(b, p++).toLong() else { if (p + 4 > b.size) break; n = (0..3).fold(0L) { a, k -> (a shl 8) or u(b, p + k).toLong() }; p += 4 }
            val idSize = if (head and 8 != 0) { if (p >= b.size) break; u(b, p++) } else 0
            if (p + typeSize + idSize + n > b.size) break
            val type = String(b, p, typeSize, Charsets.US_ASCII); p += typeSize + idSize
            record(head and 7, type, b.copyOfRange(p, p + n.toInt()), depth)?.let { out += it }
            i = p + n.toInt(); if (head and 0x40 != 0) break
        }
        return out
    }
    private fun record(tnf: Int, type: String, d: ByteArray, depth: Int): List<Item>? = when {
        tnf == 0 -> null
        tnf == 1 && type == "T" && d.isNotEmpty() -> { val lang = u(d, 0) and 63; if (1 + lang > d.size) null else listOf(Item("Text", clean(String(d, 1 + lang, d.size - 1 - lang, if (u(d, 0) and 128 != 0) Charsets.UTF_16 else Charsets.UTF_8)))) }
        tnf == 1 && type == "U" && d.isNotEmpty() -> listOf(link((prefixes.getOrNull(u(d, 0)) ?: "") + String(d, 1, d.size - 1, Charsets.UTF_8)))
        tnf == 1 && type == "Sp" -> if (depth < 2) parse(d, depth + 1) else null
        tnf == 2 && type == "application/vnd.wfa.wsc" -> listOf(Item("Rețea Wi-Fi", "Eticheta conține datele unei rețele Wi-Fi. Parola nu este afișată."))
        tnf == 2 && type.lowercase().let { "vcard" in it } -> listOf(Item("Carte de vizită", clean(String(d, Charsets.UTF_8))))
        tnf == 2 && type.startsWith("text/") -> listOf(Item("Text ($type)", clean(String(d, Charsets.UTF_8))))
        tnf == 2 -> listOf(Item("Date $type".take(80), "${d.size} octeți"))
        tnf == 3 -> listOf(link(type))
        tnf == 4 && type == "android.com:pkg" -> listOf(Item("Aplicație Android", clean(String(d, Charsets.UTF_8))))
        else -> listOf(Item("Înregistrare ${type.filter { it in ' '..'~' }.take(60)}".trim(), "${d.size} octeți"))
    }
    private fun link(s: String): Item { val v = clean(s); return Item(when { v.startsWith("tel:") -> "Număr de telefon"; v.startsWith("mailto:") -> "Adresă de e-mail"; v.startsWith("geo:") -> "Poziție pe hartă"; else -> "Link" }, v, v.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }) }

    /** Family of the card, from the technologies reported by the phone. The chip type does not tell what the card is used for. */
    fun family(tech: Set<String>, sak: Int? = null, ultralight: String? = null): String = when {
        "MifareClassic" in tech || sak != null && sak in setOf(0x08, 0x18, 0x09, 0x88) && "IsoDep" !in tech -> "MIFARE Classic – cartelă de acces, transport sau fidelitate"
        "IsoDep" in tech -> "Card cu procesor (bancar, act de identitate, acces sau telefon)"
        "MifareUltralight" in tech || sak == 0 && "NfcA" in tech -> (ultralight ?: "Etichetă NTAG / MIFARE Ultralight") + " – autocolant, bilet sau etichetă"
        "NfcV" in tech -> "Etichetă ISO 15693 – inventar, bibliotecă sau schi"
        "NfcF" in tech -> "FeliCa – transport sau plată, mai ales în Japonia"
        "NfcBarcode" in tech -> "Etichetă cu cod fix (Kovio)"
        "NfcB" in tech -> "Card ISO 14443-B"
        "NfcA" in tech -> "Card ISO 14443-A"
        else -> "Etichetă NFC necunoscută"
    }
}
