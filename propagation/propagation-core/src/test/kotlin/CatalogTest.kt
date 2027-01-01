import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.Catalog

class CatalogTest {
    @Test fun nominalBands() {
        assertEquals(21,Catalog.entries.map { it.id }.distinct().size)
        assertEquals(3.0,Catalog.byId(10).gainDbi(145000000),0.0)
        assertEquals(7.2,Catalog.byId(21).gainDbi(439075000),0.0)
        assertFalse(Catalog.byId(21).matches(440000001))
        assertTrue(runCatching { Catalog.byId(71).gainDbi(430000000) }.isFailure)
        assertTrue(runCatching { Catalog.byId(21).gainDbi(145000000) }.isFailure)
        assertTrue(Catalog.entries.none { it.matches(868000000) })
    }

    @Test fun guardBeam() {
        val link=mapOf("frequencyHz" to "439000000","txGainDbi" to "13.1")
        val params=mapOf("downTxCatalog" to "92","direction" to "down")
        assertTrue(Catalog.validate(link,params,false).single().contains("pe axă"))
        assertEquals("BEAM_CSV",runCatching { Catalog.validate(link,params,true) }.exceptionOrNull()?.message)
        assertTrue(Catalog.validate(link,params+("direction" to "up"),true).isEmpty())
        assertTrue(runCatching { Catalog.validate(link+("txGainDbi" to "9"),params,false) }.isFailure)
    }
}
