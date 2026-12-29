package ro.radioiot.control

object PcmBufferPolicyTest {
    @JvmStatic fun main(args: Array<String>) {
        val base = 9600
        val p = PcmBufferPolicy(base)
        check(p.sample(0, 7) == base)
        check(p.sample(1000, 8) == base)
        check(p.sample(15_000, 9) == base) // isolated
        check(p.sample(16_000, 10) == base + 1920)
        check(p.sample(17_000, 40) == base + 1920) // cooldown
        check(p.sample(21_000, 42) == base + 3840)
        check(p.sample(27_000, 44) == base + 5760)
        check(p.sample(33_000, 50) == base + 5760)
        check(p.sample(93_000, -1) == base + 5760)
        check(p.sample(94_000, 50) == base + 4800)
        check(p.sample(95_000, 0) == base + 4800) // device counter reset
        repeat(30 * 60) { i ->
            val limit = p.sample(96_000L + i * 1000L, 0)
            check(limit in base..base + 5760)
        }
        check(p.target == base)
        check(PcmBufferPolicy.pendingMs(9600, 4800, base) == 100L)
        check(PcmBufferPolicy.pendingMs(0x100000000L + 480, -480, base) == 20L)
        check(PcmBufferPolicy.pendingMs(1000, 1100, base) == null)
        check(PcmBufferPolicy.pendingMs(20_000, 0, base) == null)
    }
}
