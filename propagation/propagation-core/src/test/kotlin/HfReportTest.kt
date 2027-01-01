import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.*

class HfReportTest {
    private fun report() = buildString {
        append("VOACAP   VERSION 16.1207W\nTIME 1 24 1 1\nMONTH 2020 1.00\nSUNSPOT 20.\n")
        append("CIRCUIT synthetic\nMETHOD 30 0\n FREQUENCY 14.0021.00"+" 0.00".repeat(9)+"\n")
        for (h in 1..24) {
            append(" "+("$h.0").padStart(5)+" 17.0 14.0 21.0"+"  0.0".repeat(9)+" FREQ\n")
            append("         99   -2   11"+"   - ".repeat(9)+" SNR\n")
            append("       0.01 0.25 0.75"+"   - ".repeat(9)+" REL\n")
        }
        append("*****END OF RUN***** VOACAP 16.1207W\n")
    }
    @Test fun columnsAndHours() {
        val result = HfReader.read(report().byteInputStream())
        assertEquals(2,result.bands.size)
        assertEquals(-2,result.bands.first().hours.first().snr)
        assertEquals(24,result.bands.last().hours.last().utc)
        assertEquals(.75,result.bands.last().hours.last().reliability,0.0)
    }
    @Test fun hourlyComparison() {
        val input = report().replaceFirst("0.25 0.75","0.95 0.75")
        val r = HfReader.read(input.byteInputStream())
        assertEquals(14.0,r.compareAt(1,HfOrder.REL).first().mhz,0.0)
        assertEquals(21.0,r.compareAt(1,HfOrder.SNR).first().mhz,0.0)
        assertEquals(21.0,r.compareAt(24,HfOrder.REL).first().mhz,0.0)
        val tied = HfReader.read(report().replace("0.25","0.75").byteInputStream())
        assertEquals(listOf(14.0,21.0),tied.compareAt(1,HfOrder.REL).map { it.mhz })
        assertTrue(runCatching { r.compareAt(0,HfOrder.REL) }.isFailure)
        assertTrue(runCatching { r.compareAt(25,HfOrder.SNR) }.isFailure)
    }
    @Test fun failClosed() {
        val ok = report()
        for (bad in listOf(ok+ok,ok.take(500),ok.replace("0.25","1.20"),ok.replace("30 0","31 0"),
            ok.replace("24.0","23.0"),ok.replace(" 21.0"," 22.0"),"x".repeat(524289))) {
            assertTrue(runCatching { HfReader.read(bad.byteInputStream()) }.isFailure)
        }
    }
}
