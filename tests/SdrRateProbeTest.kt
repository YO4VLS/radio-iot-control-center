package ro.radioiot.control

object SdrRateProbeTest {
    @JvmStatic fun main(args: Array<String>) {
        fun good(rate: Int) = SdrRateProbe(rate, rate * 10L, 5000, 0)
        val clean = good(2_048_000)
        check(clean.stable && clean.rate == 2_048_000.0)
        check(!clean.copy(gaps = null).stable && clean.copy(gaps = null).canAdvance)
        check(!clean.copy(bytes = 0).canAdvance)
        check(!clean.copy(bytes = clean.bytes * 2).stable)
        check(!clean.copy(ms = 1_000, bytes = clean.bytes / 5).stable)
        check(!clean.copy(ms = 0).stable)
        check(!clean.copy(fault = "USB timeout").canAdvance)
        for (hack in listOf(false, true)) {
            val rates = SdrRateProbe.rates(hack)
            check(rates.first() == if (hack) 8_000_000 else 1_024_000)
            check(rates.last() == if (hack) 20_000_000 else 3_200_000)
            check(rates.zipWithNext().all { it.first < it.second })
            val snapshots = mutableListOf<List<SdrRateProbe>>()
            SdrRateProbe.run(hack, { r, _ ->
                good(r).copy(gaps = if (r == rates[2]) 3 else 0)
            }, { snapshots += it })
            check(snapshots.map { it.size } == listOf(1, 2, 3))
            val rows = snapshots.last()
            check(SdrRateProbe.format(rates[1]) in SdrRateProbe.summary(rows))
            val model = if (hack) SdrCatalog.find(0x1d50, 0x6089)!! else SdrCatalog.find(0x0bda, 0x2838)!!
            val sample = SdrMeasure(model, "test", probes = rows)
            check(SdrAdvice.verdict(SdrAdvice.findings(sample)) == Level.CHECK)
            val report = SdrAdvice.report(sample, SdrAdvice.HACKRF_KNOWN, "test")
            check("fără măsurători" !in report && "întreruperi: 3" in report)
            check("Nicio rată" in SdrRateProbe.summary(listOf(clean.copy(gaps = null))))
        }
    }
}
