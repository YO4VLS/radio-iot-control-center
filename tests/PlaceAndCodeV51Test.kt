package ro.radioiot.control

import java.io.File
import kotlin.math.abs

/** Forecast place anywhere in the world, APRS code from the callsign, private packets in the log and signals made by the stick itself. */
object PlaceAndCodeV51Test {
    @JvmStatic fun main(args: Array<String>) {
        val towns = MetPlace.towns(File("app/src/main/assets/basemap.dat").let { if (it.exists()) it else File("../app/src/main/assets/basemap.dat") }.inputStream().use(MapFile::read))
        check(MetPlace.name(towns, 61.2, -149.9) == "Anchorage" && MetPlace.name(towns, 44.18, 28.64) == "Constanța") { MetPlace.name(towns, 61.2, -149.9) }
        check(MetPlace.name(towns, 44.6, 26.0).let { it.startsWith("La ") && " km de " in it }) { MetPlace.name(towns, 44.6, 26.0) }
        check(MetPlace.name(emptyList(), -10.5, -140.25) == "10,50° S, 140,25° V") { MetPlace.name(emptyList(), -10.5, -140.25) }
        check(MetPlace.find(towns, "constanta").first().name == "Constanța" && MetPlace.find(towns, "ANCH").any { it.name == "Anchorage" && abs(it.lat - 61.2) < .1 && abs(it.lon + 149.9) < .1 } && MetPlace.find(towns, "a").isEmpty())
        val here = MetPlace.Place("x", "61.22", "-149.90"); check(!MetPlace.moved(here, 61.225, -149.91) && MetPlace.moved(here, 61.3, -149.9) && MetPlace.moved(null, 0.0, 0.0))
        check(MetPlace.problem("61,22", 90) == null && MetPlace.problem("-149.9", 180) == null && "Lipsește" in MetPlace.problem(" ", 90)!! && "număr" in MetPlace.problem("44°", 90)!! && "-90 și 90" in MetPlace.problem("91", 90)!!)

        // Published example of the APRS-IS checksum; the SSID does not change it.
        check(AprsPasscode.of("N0CALL") == "13023" && AprsPasscode.of("n0call-9") == "13023") { "${AprsPasscode.of("N0CALL")}" }
        check(listOf("", "ABC", "12345", "A B1").all { AprsPasscode.of(it) == null })

        val packet = "RX IS N0CALL>APRS,TCPIP*,qAC,TEST:!4512.34N/02512.34E- test invalid"
        check(AppLog.withoutPackets("$packet\nEroare: Conexiune absentă") == "Eroare: Conexiune absentă" && AppLog.withoutPackets("Setări → Internet > Cod") == "Setări → Internet > Cod")
        check(AppLog.anonymous("la 4512.34N/02512.34E acum") == "la [poziție] acum" && AppLog.anonymous(";4512.34NE02512.34E0") == ";[poziție]0") { AppLog.anonymous(";4512.34NE02512.34E0") }
        check(!AppLog.soundsLikeFailure("Indisponibil") && AppLog.soundsLikeFailure("Server indisponibil • reîncerc"))

        fun level(peak: Double, at: Double = 0.0): IqLevel { return IqLevel(-40.0, .0, peak, false, at) }; val stick = SdrCatalog.find(0x0bda, 0x2838)!!
        fun words(vararg p: RadioPoint) = SdrAdvice.findings(SdrMeasure(stick, "0bda:2838", tuner = 5, points = p.toList())).associate { it.title to it.level }
        val fm = RadioPoint("Radio FM 101", 101.0, 1, level(5.5)); val own = RadioPoint("Radiosonde", 403.0, 1, level(17.1, 200_000.0))
        words(fm, own).let { check("Semnal propriu al stickului" in it && it["Niciun semnal clar: verifică antena"] == Level.CHECK && it.keys.none { k -> "Recepția funcționează" in k || "Se aude" in k }) { "$it" } }
        words(fm, RadioPoint("Radiosonde", 403.0, 1, level(17.1, 700_000.0))).let { check(it["Se aude un semnal"] == Level.GOOD && it["Niciun post FM: verifică antena"] == Level.CHECK) { "$it" } }
        words(RadioPoint("Radio FM 101", 101.0, 1, level(30.0, -200_000.0)), own).let { check(it["Recepția funcționează"] == Level.GOOD) { "$it" } }
        println("PASS: forecast place, APRS code, packets kept out of the log, stick's own signals")
    }
}
