package ro.radioiot.control

/** Network title, SDR mode change, MeshCore in the background and the two-sided APRS tracker. */
object ConnectionsV40Test {
    private fun <T> same(name: String, want: T, got: T) = check(want == got) { "$name: expected $want, got $got" }
    private fun refused(name: String, f: () -> Unit) = check(runCatching(f).isFailure) { "$name was accepted" }
    @JvmStatic fun main(args: Array<String>) {
        // The title names the serving network, never only the name sent by the antenna.
        same("same network", "Conectat la Vodafone • 4G LTE", CellExplain.connected("4G LTE", "Vodafone RO", "Vodafone"))
        same("shared antenna", "Conectat la Vodafone • 4G LTE\nprin antenă anunțată ca Orange", CellExplain.connected("4G LTE", "Vodafone RO", "RO Orange"))
        same("no cell name", "Conectat la Vodafone • 5G NR", CellExplain.connected("5G NR", "Vodafone", "")); same("unknown network", "Conectat • 4G LTE • Orange", CellExplain.connected("4G LTE", "", "Orange"))
        val likely = CellExplain.mismatch("Vodafone RO", "Orange RO", false, 2, "", "Vodafone RO")!!
        check("folosită în comun" in likely && "Android nu confirmă" in likely && "al doilea SIM" !in likely) { likely }
        check("Android raportează roaming" in CellExplain.mismatch("Vodafone RO", "Orange RO", true, 1, "", "Vodafone RO")!!); check("Cauze posibile" in CellExplain.mismatch("Vodafone RO", "Orange RO", false, 1, "", "Orange RO")!!)

        // From the spectrum to sound the receiver moves only when the signal is on the spike in the middle.
        val m = 145_000_000L
        check(SdrTuning.recentres("hack", m, m, RxMode.SPECTRUM, RxMode.NFM) && !SdrTuning.recentres("hack", m + 300_000, m, RxMode.SPECTRUM, RxMode.NFM))
        check(SdrTuning.recentres("hack", m + 60_000, m, RxMode.SPECTRUM, RxMode.WFM) && !SdrTuning.recentres("hack", m + 60_000, m, RxMode.SPECTRUM, RxMode.USB))
        check(!SdrTuning.recentres("rtl", m, m, RxMode.SPECTRUM, RxMode.NFM) && !SdrTuning.recentres("hack", m, m, RxMode.NFM, RxMode.SPECTRUM) && !SdrTuning.recentres("hack", m, m, RxMode.NFM, RxMode.AM))

        // MeshCore: retries grow and end; the permanent notification counts, but shows no message.
        val waits = generateSequence(0) { it + 1 }.map(MeshRetry::after).takeWhile { it != null }.map { it!! }.toList()
        check(waits.size in 5..20 && waits.zipWithNext().all { (a, b) -> b >= a } && waits.sum() in 1_800_000L..7_200_000L) { "$waits" }
        same("connected", "Conectat la Acasă • 2 mesaje necitite", MeshNotice.text(listOf("Acasă"), 0, 2)); same("both", "Conectat la A și B", MeshNotice.text(listOf("A", "B"), 0, 0))
        same("searching", "Caut din nou nodul pierdut", MeshNotice.text(emptyList(), 1, 0)); same("starting", "Mă conectez…", MeshNotice.text(emptyList(), 0, 0))
        val heard = ArrayList<String>(); val node = MeshNode({ 1_800_000_000_000L }, {}, {}).also { it.arrived = { chat, x -> heard += chat + "=" + x.text } }
        fun line(s: String) = byteArrayOf(8, 0, 0, 0) + byteArrayOf(0, 0, 0, 0) + s.toByteArray()
        node.sync(); node.frame(line("Ana: salut")); same("announced", listOf("h:Canal 0=salut"), heard); same("author", "Ana", node.chats["h:Canal 0"]!!.last().who)
        node.open = "h:Canal 0"; node.sync(); node.frame(line("Ana: citit")); same("open conversation", 1, heard.size)
        val copy = MeshNode({ 1_800_000_000_000L }, {}, {}).also { it.arrived = { _, _ -> error("history announced") } }; copy.restore(node.save())
        check("trackerul APRS și legătura cu nodul MeshCore" in AppExit.message(false, true, false, false, true) && "recepția SDR, trackerul APRS și legătura" in AppExit.message(true, true, false, false, true))

        // Tracker: internet, radio, or both at once. Each side is checked with its own rules.
        val rf = TrackerRf(Tnc(TncKind.TCP, "tnc.local", 8001, "TNC"), listOf("WIDE1-1"))
        fun c(pass: String, publish: Boolean, radio: TrackerRf?, net: Boolean = radio == null, host: String = "euro.aprs2.net") = TrackerConfig("YO0TST-9", host, 14580, pass, "", 15, "/>", "Test", publish, false, radio, net)
        c("-1", false, null).validate(); c("12345", true, null).validate(); check(!c("-1", true, rf).net); c("-1", true, rf).validate(); c("12345", true, rf, true).validate(); c("-1", false, rf, true).validate()
        refused("both without passcode") { c("-1", true, rf, true).validate() }; refused("both without server") { c("12345", true, rf, true, "").validate() }; refused("no side") { c("12345", true, null, false).validate() }
        refused("both with a bad path") { c("12345", true, rf.copy(path = listOf("ARISS", "WIDE1-1")), true).validate() }
        c("-1", true, rf, false, "").validate()

        // The passcode belongs to the callsign, without SSID.
        same("owner", "YO0TST", AprsPasscode.owner("yo0tst-9")); check(AprsPasscode.valid("12345") && !AprsPasscode.valid("-1") && !AprsPasscode.valid("") && !AprsPasscode.valid("12a"))
    }
}
