package ro.radioiot.control

import android.view.KeyEvent

object ShortcutsDropV74Test {
    @JvmStatic fun main(args: Array<String>) {
        val any: (String) -> Boolean = { it == "module:SDR" || it == "space:radio" }; val k = Shortcuts.Press(KeyEvent.KEYCODE_K); val usual = Shortcuts.read(null, any)
        check(usual == Shortcuts.usual && Shortcuts.store(usual) == ""); check(Shortcuts.find(usual, KeyEvent.KEYCODE_F, false) == "search" && Shortcuts.find(usual, KeyEvent.KEYCODE_F, true) == null)
        // Text keys stay with the text fields; with Shift they are free.
        check(!Shortcuts.Press(KeyEvent.KEYCODE_C).ok && Shortcuts.Press(KeyEvent.KEYCODE_C, true).ok && !Shortcuts.Press(KeyEvent.KEYCODE_ENTER).ok); check(k.label == "Ctrl + K" && Shortcuts.Press(KeyEvent.KEYCODE_7, true).label == "Ctrl + Shift + 7")
        // A key belongs to one command: the one that had it is left without.
        val f = Shortcuts.Press(KeyEvent.KEYCODE_F); val m = Shortcuts.set(Shortcuts.set(usual, "module:SDR", f), "home", null)
        check(Shortcuts.find(m, f.code, false) == "module:SDR" && "search" !in m && "home" !in m); check(Shortcuts.read(Shortcuts.store(m), any) == m) { Shortcuts.store(m) }
        // Stored text from another version: unknown commands, broken keys and doubles are left out.
        val r = Shortcuts.read("module:Altul=39\nmodule:SDR=39\nspace:radio=39\nhome=x\nsearch=31\n=5\nmenu=", any); check(r["module:SDR"] == k && "space:radio" !in r && r["home"] == usual["home"] && r["search"] == f && "menu" !in r && r.size == 9) { r.toString() }
        check(FileDrop.fits("Lista.CSV", emptyList()).map { it.module } == listOf("Hartă radio", "Sateliți și QO-100", "Radio Manager")); check(FileDrop.fits("a.csv", listOf("SDR", "Radio Manager")).first().module == "Radio Manager")
        check(FileDrop.fits("x.bin", listOf("Firmware")).map { it.code }.toSet() == setOf(FirmwareIdentPanel.PICK, FirmwarePanel.FILE_REQUEST, RadioManagerPanel.BACKUP_IN, RadioManagerPanel.FLASH_IN) && FileDrop.fits("fara", emptyList()).isEmpty() && FileDrop.fits("a.apk", emptyList()).isEmpty())
        // A dropped file never reaches a transmitting page and no two goals share a request.
        check(FileDrop.goals.none { it.module == "Emisie HackRF" } && FileDrop.goals.map { it.code }.toSet().size == FileDrop.goals.size)
        println("PASS: shortcuts and dropped files")
    }
}
