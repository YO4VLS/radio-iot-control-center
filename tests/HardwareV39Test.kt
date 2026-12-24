package ro.radioiot.control

object HardwareV39Test {
    private fun yes(ok: Boolean, what: String) { if (!ok) throw AssertionError(what) }
    @JvmStatic fun main(args: Array<String>) {
        for (s in listOf("com.chamsion.quickchat", "com.wonder.dmr", "[ro.vendor.intercom.support]: [1]", "vendor.ptt.key", "com.maker.walkietalkie")) yes(HardwareReport.isRadioHint(s), "hint $s")
        for (s in listOf("com.android.settings", "[ro.crypto.type]: [file]", "com.wonderful.app", "com.example.adoptters")) yes(!HardwareReport.isRadioHint(s), "no hint $s")
        // Identifiers disappear; the serial-port library that matters does not.
        val l = HardwareReport.clean(listOf("[ro.intercom.serialno]: [ABC123]", "IMEI: 1", "Biblioteci: libwonder_serialport.so", "adresa 02:00:00:11:22:33"))
        yes(l.size == 2 && "libwonder_serialport.so" in l[0] && "11:22:33" !in l[1], "privacy $l")
        yes(HardwareReport.access(false, false, false) == PortAccess.ABSENT && HardwareReport.access(null, false, false) == PortAccess.HIDDEN && HardwareReport.access(true, false, false) == PortAccess.BLOCKED &&
            HardwareReport.access(true, true, false) == PortAccess.READ && HardwareReport.access(null, true, true) == PortAccess.OPEN, "access")
        val blocked = listOf(PortAccess.BLOCKED, PortAccess.ABSENT)
        yes("nu pare posibilă" in HardwareReport.verdict(true, blocked) && "nu a fost deschis" in HardwareReport.verdict(true, listOf(PortAccess.OPEN)), "with app")
        yes("Nu am găsit semne" in HardwareReport.verdict(false, blocked) && "altei componente" in HardwareReport.verdict(false, listOf(PortAccess.READ)), "without app")
        println("PASS: hardware report privacy, serial port access and radio verdict")
    }
}
