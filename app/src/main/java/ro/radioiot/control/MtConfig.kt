package ro.radioiot.control

import java.util.Base64
import java.util.Locale

/** Changes one field of an encoded message and leaves every other byte alone, so settings unknown to this application survive. */
object PbEdit {
    fun put(raw: ByteArray, field: Int, value: PbOut?): ByteArray {
        val o = java.io.ByteArrayOutputStream(); var i = 0
        fun varint(): Long { var r = 0L; var s = 0; while (true) { require(i < raw.size && s < 64) { "Mesaj incomplet" }; val c = raw[i++].toLong(); r = r or ((c and 0x7f) shl s); if (c >= 0) return r; s += 7 } }
        while (i < raw.size) { val from = i; val k = varint()
            when ((k and 7).toInt()) { 0 -> varint(); 1 -> i += 8; 5 -> i += 4; 2 -> { val n = varint(); require(n in 0..(raw.size - i).toLong()) { "Mesaj incomplet" }; i += n.toInt() }; else -> error("Tip de câmp necunoscut") }
            require(i <= raw.size) { "Mesaj incomplet" }; if ((k ushr 3).toInt() != field) o.write(raw, from, i - from) }
        value?.let { o.write(it.done()) }; return o.toByteArray()
    }
}

enum class MtKind { FLAG, NUMBER, SIGNED, FLOAT, TEXT, SECRET, CHOICE, BIT, IP, KEYS }
class MtField(val n: Int, val label: String, val kind: MtKind, val range: LongRange = 0L..4294967295L, val options: List<Pair<Int, String>> = emptyList(), val help: String? = null, val max: Int = 0)
class MtSection(val key: Int, val title: String, val about: String, val fields: List<MtField>, val warning: String? = null) {
    /** Number used when the section is asked for. */
    val ask get() = key % 100 - 1
    val module get() = key > 100
}

/** Every setting of the node, described once; the screen and the encoding are made from this table. Names follow the public configuration description. */
object MtSettings {
    private fun flag(n: Int, l: String, h: String? = null) = MtField(n, l, MtKind.FLAG, help = h)
    private fun num(n: Int, l: String, r: LongRange = 0L..4294967295L, h: String? = null) = MtField(n, l, MtKind.NUMBER, r, help = h)
    private fun sec(n: Int, l: String, h: String? = null) = num(n, "$l (secunde)", h = h ?: "0 înseamnă valoarea obișnuită a nodului.")
    private fun pin(n: Int, l: String) = num(n, "$l (GPIO)", 0L..255L)
    private fun text(n: Int, l: String, max: Int, h: String? = null) = MtField(n, l, MtKind.TEXT, max = max, help = h)
    private fun secret(n: Int, l: String, max: Int) = MtField(n, l, MtKind.SECRET, max = max)
    private fun real(n: Int, l: String, h: String? = null) = MtField(n, l, MtKind.FLOAT, help = h)
    private fun pick(n: Int, l: String, o: List<Pair<Int, String>>, h: String? = null) = MtField(n, l, MtKind.CHOICE, options = o, help = h)
    private fun pick(n: Int, l: String, vararg o: String, h: String? = null) = pick(n, l, o.mapIndexed { i, s -> i to s }, h)
    private fun bit(n: Int, l: String, mask: Int) = MtField(n, l, MtKind.BIT, mask.toLong()..mask.toLong())

    val regions = listOf(0 to "Nealeasă (nodul nu emite)", 3 to "Europa 868 MHz", 2 to "Europa 433 MHz", 32 to "Europa 868 MHz îngust", 29 to "Europa 866 MHz", 30 to "Europa 874 MHz", 31 to "Europa 917 MHz", 13 to "2,4 GHz", 27 to "Radioamatori 2 m, regiunea 1", 34 to "Radioamatori 70 cm, regiunea 1", 1 to "SUA 915 MHz", 4 to "China", 5 to "Japonia", 6 to "Australia și Noua Zeelandă 915 MHz", 22 to "Australia și Noua Zeelandă 433 MHz", 7 to "Coreea", 8 to "Taiwan", 9 to "Rusia", 10 to "India", 11 to "Noua Zeelandă 865 MHz", 12 to "Thailanda", 14 to "Ucraina 433 MHz", 15 to "Ucraina 868 MHz", 16 to "Malaezia 433 MHz", 17 to "Malaezia 919 MHz", 18 to "Singapore 923 MHz", 19 to "Filipine 433 MHz", 20 to "Filipine 868 MHz", 21 to "Filipine 915 MHz", 23 to "Kazahstan 433 MHz", 24 to "Kazahstan 863 MHz", 25 to "Nepal 865 MHz", 26 to "Brazilia 902 MHz", 28 to "Radioamatori 2 m, regiunea 2", 33 to "Radioamatori 2 m, regiunea 3", 35 to "Radioamatori 70 cm, regiunea 2", 36 to "Radioamatori 70 cm, regiunea 3", 37 to "Radioamatori 1,25 m, regiunea 2")
    private val presets = listOf(0 to "LongFast (obișnuit)", 7 to "LongModerate", 1 to "LongSlow", 9 to "LongTurbo", 4 to "MediumFast", 3 to "MediumSlow", 16 to "MediumTurbo", 6 to "ShortFast", 5 to "ShortSlow", 8 to "ShortTurbo", 10 to "LiteFast", 11 to "LiteSlow", 12 to "NarrowFast", 13 to "NarrowSlow", 14 to "TinyFast", 15 to "TinySlow", 2 to "VeryLongSlow (vechi)")
    private val roles = listOf(0 to "Client (obișnuit)", 1 to "Client care nu repetă", 8 to "Client ascuns", 12 to "Client de casă, repetă pentru favorite", 5 to "Urmăritor GPS", 6 to "Senzor", 7 to "TAK", 10 to "Urmăritor TAK", 9 to "Obiect pierdut", 2 to "Router, numai în locuri înalte", 11 to "Router întârziat", 3 to "Router și client (scos)", 4 to "Repetor (scos)")

    val all = listOf(
        MtSection(6, "Radio LoRa", "Regiune, viteză, putere, salturi", listOf(pick(7, "Regiunea", regions, "Alege țara în care te afli. Cât este nealeasă, nodul nu emite."), flag(1, "Folosește un reglaj gata făcut"), pick(2, "Reglajul", presets, "Toate nodurile care vorbesc între ele trebuie să aibă același reglaj."),
            num(3, "Lățime de bandă, fără reglaj gata făcut", 0L..1700L), num(4, "Factor SF, fără reglaj gata făcut", 0L..12L), num(5, "Corecție CR, fără reglaj gata făcut", 0L..8L), num(8, "Salturi cel mult", 0L..7L, "3 este potrivit aproape mereu. Mai multe încarcă rețeaua."), flag(9, "Emisia este pornită"), MtField(10, "Putere (dBm)", MtKind.SIGNED, -9L..30L, help = "0 înseamnă cât permite regiunea."),
            num(11, "Fereastra de frecvență", 0L..1000L, "0 înseamnă aleasă după numele canalului."), MtField(14, "Frecvență proprie (MHz)", MtKind.FLOAT, help = "0 înseamnă nefolosită. Trebuie să fie permisă la tine."), real(6, "Corecție de frecvență"), flag(12, "Ignoră limita legală de timp de emisie", "În banda europeană de 868 MHz limita este obligatorie."), flag(13, "Recepție mai sensibilă (SX126x)"), flag(15, "Ventilatorul amplificatorului este oprit"), pick(106, "Preamplificator de recepție", "Oprit", "Pornit", "Nu există", "Automat"), flag(104, "Ignoră ce vine prin internet (MQTT)"), flag(105, "Permit altora să ducă mesajele mele pe internet")), "O valoare greșită te scoate din rețea."),
        MtSection(1, "Rolul nodului", "Rol, repetare, buton, sunet", listOf(pick(1, "Rol", roles, "Un router pus unde nu trebuie strică rețeaua celorlalți."), pick(6, "Ce repetă", listOf(0 to "Tot ce aude", 1 to "Tot, fără să descifreze", 2 to "Numai canalele mele", 3 to "Numai nodurile cunoscute", 4 to "Nimic", 5 to "Numai pachetele de bază")), sec(7, "Anunț cu numele nodului la", "Cel puțin o oră; obișnuit 3 ore."), flag(8, "Dubla atingere ține loc de buton"), flag(10, "Fără apăsarea triplă pentru GPS"), flag(12, "LED-ul de funcționare este oprit"), pick(13, "Buzzer", "Toate sunetele", "Oprit", "Numai notificări", "Numai sunete de sistem", "Numai mesaje directe"), text(11, "Fusul orar (format POSIX)", 64, "România: EET-2EEST,M3.5.0/3,M10.5.0/4"), pin(4, "Buton"), pin(5, "Buzzer"))),
        MtSection(2, "Poziție și GPS", "Cât de des se anunță poziția", listOf(pick(13, "GPS", "Oprit", "Pornit", "Nu există"), sec(1, "Anunță poziția la"), flag(2, "Anunț adaptat la deplasare"), num(10, "Distanța minimă pentru un anunț nou (m)"), sec(11, "Pauza minimă între anunțuri"), sec(5, "Citește GPS-ul la"), flag(3, "Poziție fixă", "Pentru un nod care nu se mișcă. Poziția se pune din „Ce pot face”."), bit(7, "Trimite și altitudinea", 1), bit(7, "Altitudine față de nivelul mării", 2), bit(7, "Trimite precizia", 8), bit(7, "Trimite numărul de sateliți", 32), bit(7, "Trimite ora", 128), bit(7, "Trimite direcția", 256), bit(7, "Trimite viteza", 512), pin(8, "Recepție GPS"), pin(9, "Emisie GPS"), pin(12, "Pornire GPS"))),
        MtSection(3, "Economie de energie", "Somn, baterie", listOf(flag(1, "Economie de energie", "Pe ESP32 oprește Bluetooth-ul și ecranul cât doarme."), sec(2, "Se închide pe baterie după", "0 înseamnă niciodată."), sec(4, "Bluetooth rămâne pornit"), sec(6, "Somn adânc după"), sec(7, "Durata somnului ușor"), sec(8, "Treaz cel puțin"), real(3, "Corecția citirii bateriei", "0 înseamnă valoarea plăcii."), num(9, "Adresa senzorului INA", 0L..127L))),
        MtSection(4, "Rețea", "Wi-Fi, Ethernet", listOf(flag(1, "Wi-Fi pornit", "Pe ESP32, Wi-Fi pornit oprește Bluetooth-ul."), text(3, "Numele rețelei Wi-Fi", 32), secret(4, "Parola Wi-Fi", 64), flag(6, "Ethernet pornit"), pick(7, "Adresa IP", "Automată", "Fixă"), text(5, "Server de timp", 32), text(9, "Server rsyslog", 32), bit(10, "Mesaje și prin rețeaua locală (UDP)", 1), flag(11, "IPv6")), "Dacă ești legat prin Bluetooth la un ESP32 și pornești Wi-Fi, legătura Bluetooth nu mai merge. Vei intra prin rețea, pe portul 4403."),
        MtSection(5, "Ecran", "Timp, unități, orientare", listOf(sec(1, "Ecranul se stinge după"), sec(3, "Schimbă singur paginile la"), pick(6, "Unități", "Metrice", "Imperiale"), flag(12, "Ora în format de 12 ore"), flag(5, "Ecran întors"), flag(4, "Nordul busolei mereu sus"), pick(11, "Orientarea busolei", "0°", "90°", "180°", "270°", "0° inversat", "90° inversat", "180° inversat", "270° inversat"), pick(8, "Afișare", "Obișnuită", "Două culori", "Inversată", "Color"), pick(7, "Tip de ecran", "Automat", "SSD1306", "SH1106", "SH1107", "SH1107 128×128", "SH1107 rotit"), flag(9, "Titluri îngroșate"), flag(10, "Se aprinde la mișcare"), flag(13, "Nume lungi"), flag(14, "Mesajele în chenar"))),
        MtSection(7, "Bluetooth", "Pornit, PIN", listOf(flag(1, "Bluetooth pornit"), pick(2, "Asociere", "PIN la întâmplare, arătat pe ecran", "PIN fix", "Fără PIN", h = "Fără PIN, oricine din apropiere se poate lega la nod."), num(3, "PIN fix", 0L..999999L)), "Dacă îl oprești, nu te mai poți lega prin Bluetooth."),
        MtSection(8, "Securitate", "Chei, administrare", listOf(MtField(3, "Cheile celor care pot administra nodul", MtKind.KEYS, help = "Cel mult 3 chei publice, câte una pe rând. Scrie aici cheia nodului de la care vrei să îl administrezi la distanță."), flag(4, "Administrat numai la distanță", "Aplicațiile legate direct nu vor mai putea schimba nimic. Pornește-l numai după ce administrarea la distanță merge."), flag(5, "Consola serială pornită"), flag(6, "Jurnal de depanare spre aplicație"), flag(8, "Administrare veche, prin canalul „admin”"), pick(9, "Pachete semnate", "Compatibil", "Echilibrat", "Strict"))),
        MtSection(101, "MQTT", "Legătura cu internetul", listOf(flag(1, "Pornit"), text(2, "Server", 63), text(3, "Utilizator", 63), secret(4, "Parola", 63), flag(5, "Mesajele pleacă criptate"), flag(6, "Și în format JSON"), flag(7, "TLS"), text(8, "Topic de bază", 31, "Pentru Europa: msh/EU_868"), flag(9, "Prin internetul telefonului", "Nodul folosește aplicația ca legătură. Cere aplicația deschisă sau pornită în fundal."), flag(10, "Trimite poziția pe harta publică")), "Mesajele canalelor cu trimitere pornită ajung pe internet."),
        MtSection(106, "Telemetrie", "Baterie, senzori", listOf(flag(14, "Trimite starea nodului"), sec(1, "Starea nodului la"), flag(3, "Senzori de mediu"), sec(2, "Senzorii de mediu la"), flag(4, "Senzorii pe ecran"), flag(5, "Fahrenheit pe ecran"), flag(6, "Calitatea aerului"), sec(7, "Calitatea aerului la"), flag(15, "Calitatea aerului pe ecran"), flag(8, "Tensiuni și curenți"), sec(9, "Tensiuni și curenți la"), flag(10, "Tensiunile pe ecran"), flag(11, "Senzori de sănătate"), sec(12, "Senzorii de sănătate la"), flag(13, "Sănătatea pe ecran"))),
        MtSection(104, "Păstrare și retrimitere", "Mesaje pentru cei plecați", listOf(flag(1, "Pornit"), flag(6, "Nodul păstrează mesaje pentru alții", "Cere o placă ESP32 cu PSRAM."), flag(2, "Anunță că există"), num(3, "Mesaje păstrate"), num(4, "Mesaje retrimise cel mult"), num(5, "Cât de vechi (minute)"))),
        MtSection(103, "Notificări pe nod", "LED, buzzer, vibrații", listOf(flag(1, "Pornit"), flag(5, "La mesaj: LED"), flag(11, "La mesaj: buzzer"), flag(10, "La mesaj: vibrații"), flag(6, "La clopoțel: LED"), flag(13, "La clopoțel: buzzer"), flag(12, "La clopoțel: vibrații"), num(2, "Durata (milisecunde)"), sec(14, "Repetă până la"), pin(3, "LED"), pin(9, "Buzzer"), pin(8, "Vibrații"), flag(4, "Activ pe nivel înalt"), flag(7, "Folosește PWM"), flag(15, "Sunet prin I2S"))),
        MtSection(107, "Mesaje pregătite", "Trimise de pe nod, cu butonul", listOf(flag(9, "Pornit"), flag(11, "Trimite și clopoțel"), flag(1, "Buton rotativ"), flag(8, "Butoane sus și jos"), text(10, "Intrarea acceptată", 15), pin(2, "Pin A"), pin(3, "Pin B"), pin(4, "Apăsare"))),
        MtSection(102, "Port serial", "Date de la alt aparat", listOf(flag(1, "Pornit"), flag(2, "Ecou"), pin(3, "Recepție"), pin(4, "Emisie"), pick(5, "Viteza", "Obișnuită", "110", "300", "600", "1200", "2400", "4800", "9600", "19200", "38400", "57600", "115200", "230400", "460800", "576000", "921600"), num(6, "Pauza dintre pachete (ms)"), pick(7, "Mod", "Obișnuit", "Simplu", "Protobuf", "Text", "NMEA", "CalTopo", "WS85", "VE.Direct", "MS", "Jurnal", "Jurnal text", "Modbus"), flag(8, "Folosește portul consolei"))),
        MtSection(105, "Probă de distanță", "Mesaje numerotate", listOf(flag(1, "Pornit"), sec(2, "Emite la", "0 înseamnă numai recepție."), flag(3, "Salvează în fișier (ESP32)"), flag(4, "Șterge fișierul la repornire"))),
        MtSection(110, "Vecini", "Cine aude direct pe cine", listOf(flag(1, "Pornit"), sec(2, "Anunță vecinii la", "Cel puțin 4 ore."), flag(3, "Trimite și prin radio"))),
        MtSection(112, "Senzor de detecție", "Ușă, mișcare", listOf(flag(1, "Pornit"), text(5, "Numele", 19), pin(6, "Pinul urmărit"), pick(7, "Când anunță", "Nivel jos", "Nivel înalt", "La coborâre", "La urcare", "Orice schimbare, activ jos", "Orice schimbare, activ sus"), flag(8, "Rezistență internă de ridicare"), sec(2, "Pauza minimă între anunțuri"), sec(3, "Repetă starea la"), flag(4, "Trimite și clopoțel"))),
        MtSection(113, "Numărător de aparate", "Telefoane din jur", listOf(flag(1, "Pornit"), sec(2, "Trimite la"), MtField(3, "Prag Wi-Fi (dBm)", MtKind.SIGNED, -120L..0L), MtField(4, "Prag Bluetooth (dBm)", MtKind.SIGNED, -120L..0L))),
        MtSection(111, "Lumină ambientală", "LED colorat", listOf(flag(1, "Pornit"), num(2, "Curent (mA)", 0L..255L), num(3, "Roșu", 0L..255L), num(4, "Verde", 0L..255L), num(5, "Albastru", 0L..255L))),
        MtSection(108, "Voce Codec2", "Numai în banda de 2,4 GHz", listOf(flag(1, "Pornit"), pin(2, "PTT"), pick(3, "Debit", "Obișnuit", "3200", "2400", "1600", "1400", "1300", "1200", "700", "700B", "700C", "450"), pin(4, "I2S WS"), pin(5, "I2S SD"), pin(6, "I2S DIN"), pin(7, "I2S SCK"))),
        MtSection(109, "Pini comandați la distanță", "Releu, intrări", listOf(flag(1, "Pornit"), flag(2, "Permite și pini nedeclarați"))),
        MtSection(114, "Text de stare", "Un rând despre nod", listOf(text(1, "Starea", 79))),
        MtSection(115, "Limitarea traficului", "Pentru rețele aglomerate", listOf(sec(4, "Pauza minimă între poziții"), num(6, "Răspunde în locul altora până la salturi", 0L..7L), sec(8, "Fereastra de numărare"), num(9, "Pachete cel mult în fereastră"), num(11, "Prag de pachete necunoscute"))))
    fun section(key: Int) = all.firstOrNull { it.key == key }

    /** Value shown to the owner: "1"/"0" for switches, the number for choices, one key on each line for keys. */
    fun read(raw: ByteArray, f: MtField): String { val m = PbIn(raw); return when (f.kind) {
        MtKind.FLAG -> if (m.flag(f.n)) "1" else "0"; MtKind.BIT -> if (m.long(f.n) and f.range.first != 0L) "1" else "0"
        MtKind.NUMBER, MtKind.CHOICE -> "${m.long(f.n) and 0xffffffffL}"; MtKind.SIGNED -> "${m.int(f.n)}"; MtKind.FLOAT -> AprsFacts.number((m.float(f.n) ?: 0f).toDouble(), 4)
        MtKind.TEXT, MtKind.SECRET -> m.text(f.n); MtKind.IP -> { val v = m.int(f.n); (0..3).joinToString(".") { "${v ushr (8 * it) and 255}" } }
        MtKind.KEYS -> m.bytes(f.n).filter { it.size == 32 }.joinToString("\n") { Base64.getEncoder().encodeToString(it) } } }
    /** The section with one value replaced; throws with a sentence for the owner when the value is not allowed. */
    fun write(raw: ByteArray, f: MtField, value: String): ByteArray { val v = value.trim(); fun bad(s: String): Nothing = throw IllegalArgumentException("${f.label}: $s")
        fun whole(): Long { val n = v.ifEmpty { "0" }.toLongOrNull() ?: bad("scrie un număr întreg"); if (n !in f.range) bad("valoarea trebuie să fie între ${f.range.first} și ${f.range.last}"); return n }
        return PbEdit.put(raw, f.n, when (f.kind) {
            MtKind.FLAG -> if (v == "1") PbOut().int(f.n, 1) else null
            MtKind.BIT -> { val old = PbIn(raw).long(f.n); val n = if (v == "1") old or f.range.first else old and f.range.first.inv(); if (n == 0L) null else PbOut().int(f.n, n) }
            MtKind.NUMBER, MtKind.SIGNED -> whole().let { if (it == 0L) null else PbOut().int(f.n, it) }
            MtKind.CHOICE -> { val n = v.toIntOrNull() ?: bad("alege o valoare"); if (n == 0) null else PbOut().int(f.n, n) }
            MtKind.FLOAT -> { val n = v.ifEmpty { "0" }.replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() && it >= 0 || f.n == 6 && it.isFinite() } ?: bad("scrie un număr"); if (n == 0f) null else PbOut().fixed(f.n, n.toRawBits()) }
            MtKind.TEXT, MtKind.SECRET -> { val b = v.toByteArray(); if (b.size > f.max) bad("cel mult ${f.max} caractere"); if (b.isEmpty()) null else PbOut().data(f.n, b) }
            MtKind.IP -> { val p = v.split('.').map { it.toIntOrNull()?.takeIf { x -> x in 0..255 } ?: bad("adresă greșită") }; if (p.size != 4) bad("adresă greșită"); PbOut().fixed(f.n, p[0] or (p[1] shl 8) or (p[2] shl 16) or (p[3] shl 24)) }
            MtKind.KEYS -> { val l = v.lines().map { it.trim() }.filter { it.isNotEmpty() }; if (l.size > 3) bad("cel mult 3 chei"); val o = PbOut(); l.forEach { s -> val b = runCatching { Base64.getDecoder().decode(s) }.getOrNull(); if (b?.size != 32) bad("fiecare cheie are 44 de caractere, cu „=” la sfârșit"); o.data(f.n, b) }; if (l.isEmpty()) null else o }
        }) }
}

/** Addresses of the public web page that carry channels or a contact after the # sign, the same as in the other applications. */
object MtLink {
    private const val PAGE = "https://meshtastic.org/"
    private fun enc(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    private fun dec(s: String) = Base64.getUrlDecoder().decode(s.trimEnd('=').replace('+', '-').replace('/', '_'))
    class Channels(val settings: List<ByteArray>, val lora: ByteArray?, val add: Boolean) {
        val names get() = settings.map { PbIn(it).text(3) }
        val region get() = lora?.let { PbIn(it).int(7) }; val preset get() = lora?.let { PbIn(it) }?.takeIf { it.flag(1) }?.int(2)
    }
    class Contact(val num: Int, val user: ByteArray) { val name get() = PbIn(user).text(2) }
    fun channels(settings: List<ByteArray>, lora: ByteArray?, add: Boolean): String { val o = PbOut(); settings.forEach { o.data(1, it) }; if (lora != null && !add) o.data(2, lora); return PAGE + "e/" + (if (add) "?add=true" else "") + "#" + enc(o.done()) }
    fun contact(num: Int, user: ByteArray) = PAGE + "v/#" + enc(PbOut().int(1, num.toLong() and 0xffffffffL).data(2, user).done())
    private fun body(s: String, path: String): String? { val m = Regex("(?i)^https?://(?:www\\.)?meshtastic\\.org/$path/?(?:\\?[^#]*)?#(.+)$").find(s.trim()) ?: return null; return m.groupValues[1].substringBefore('?') }
    fun readChannels(s: String): Channels? = runCatching { val p = PbIn(dec(body(s, "e") ?: return null)); val l = p.bytes(1); require(l.size in 1..8); l.forEach { val c = PbIn(it); require((c.data(2)?.size ?: 0) in setOf(0, 1, 16, 32) && (c.data(3)?.size ?: 0) <= 11) }; Channels(l, p.data(2)?.also { PbIn(it) }, "add=true" in s.lowercase(Locale.ROOT)) }.getOrNull()
    fun readContact(s: String): Contact? = runCatching { val p = PbIn(dec(body(s, "v") ?: return null)); val u = p.data(2)!!; require(p.int(1) != 0 && PbIn(u).text(2).isNotBlank()); Contact(p.int(1), u) }.getOrNull()
}
