package ro.radioiot.control

import java.io.File

/** The English of the interface: whole sentences or nothing, the same values in the same places. */
object LanguageV69Test {
    @JvmStatic fun main(a: Array<String>) {
        val file = listOf("app/src/main/assets/lang_en.tsv", "src/main/assets/lang_en.tsv", "../app/src/main/assets/lang_en.tsv").map(::File).first { it.exists() }; val lines = file.readLines()
        check(lines.size > 2000) { "The dictionary is too small: ${lines.size}" }
        val keys = HashSet<String>()
        for (l in lines) { val p = l.split('\t'); check(p.size == 2 && p[0].isNotBlank() && p[1].isNotBlank()) { "Broken line: $l" }; check(keys.add(p[0])) { "Twice: ${p[0]}" }
            check(p[0].split("{}").size == p[1].split("{}").size) { "Different number of values: $l" }; check(p[1].none { it in "ăâîșțĂÂÎȘȚ" }) { "Romanian left in the English: $l" }; check(p[0].startsWith(" ") == p[1].startsWith(" ") && p[0].endsWith(" ") == p[1].endsWith(" ")) { "Different spaces: $l" } }
        check(Tr.of("Setări") == "Setări" && Tr.locale.language == "ro") { "Romanian must stay as written" }
        Tr.set(true) { lines.asSequence() }
        fun same(ro: String, en: String) { val t = Tr.of(ro); check(t == en) { "$ro\n -> $t\n != $en" } }
        same("Setări", "Settings"); same("Setări…", "Settings…"); same("Formatezi discul?", "Format the disk?"); same("Internet: serverul nu răspunde", "Internet: the server does not answer")
        same("Trecere peste 5 min", "Trecere peste 5 min"); same("Partiția 2", "Partition 2"); same("YO4VLS", "YO4VLS"); same("14,2 GB din 28,9 GB", "14,2 GB of 28,9 GB"); same("145,675 MHz", "145,675 MHz")
        same("Asculți pe 145,675 MHz\nEmiți pe 145,075 MHz (−0,6 MHz)\nTon sau cod: 88,5", "You listen on 145,675 MHz\nYou transmit on 145,075 MHz (−0,6 MHz)\nTone or code: 88,5"); same("Notificări • Alarme", "Notifications • Alarms")
        // An unknown sentence stays whole, even when it holds known words.
        same("Setări ciudate pentru pisici albastre", "Setări ciudate pentru pisici albastre"); same("Du câinele la plimbare", "Du câinele la plimbare")
        same("Distanță 110 km, azimut 60° nord-est", "Distance 110 km, azimuth 60° north-east")
        check(Tr.locale.language == "en" && Tr.west == "W") { "Dates and compass follow the language" }; val spannable: CharSequence = StringBuilder("Setări"); check(Tr.of(spannable) === spannable) { "Only plain text is translated" }
        val t = System.nanoTime(); for (i in 0 until 2000) Tr.of("Valoare necunoscută numărul $i din listă"); val ms = (System.nanoTime() - t) / 1e6; check(ms < 4000) { "Too slow: $ms ms" }
        Tr.set(false) { emptySequence() }; same("Setări", "Setări"); println("LanguageV69Test OK, ${"%.0f".format(ms)} ms for 2000 unknown texts")
    }
}
