package ro.radioiot.control

object DiskPiecesV72Test {
    private fun yes(ok: Boolean, what: String) = check(ok) { what }
    @JvmStatic fun main(args: Array<String>) {
        val p = DiskPieces(); yes(p.size == 65536 && !p.passed(65536), "starts large")
        p.failed(); yes(p.size == 32768, "halves"); repeat(9) { p.failed() }; yes(p.size == 4096, "lower limit")
        repeat(100_000) { p.passed(512) }; yes(p.size == 4096, "small transfers do not count")
        fun quiet(): Int { var n = 0; while (true) { n++; if (p.passed(p.size)) return n } }
        yes(quiet() == 256 && p.size == 8192 && quiet() == 256 && p.size == 16384, "grows after a quiet stretch")
        // The larger size disturbs the disk again: every new attempt is much rarer.
        p.failed(); yes(p.size == 8192 && quiet() == 1024, "waits longer"); p.failed(); yes(quiet() == 4096, "and longer")
        repeat(10) { p.failed(); quiet() }; p.failed(); yes(quiet() == 1 shl 20, "upper limit of the wait")
        while (p.size < 65536) quiet(); yes(!p.passed(65536) && p.size == 65536, "upper limit")
        println("PASS: size of disk transfers")
    }
}
