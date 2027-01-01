package ro.radioiot.propagationlab

import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.*
import ro.radioiot.propagation.itm.*
import ro.radioiot.propagation.terrain.*
import java.util.Locale
import kotlin.math.ceil
import ro.radioiot.propagation.ui.Plot

private fun inputs(link: Map<String,String>, params: Map<String,String>): Pair<RadioLinkSpec,TlsOptions> {
    fun n(key: String) = link.getValue(key).toDouble().also { require(it.isFinite()) }
    fun loss(key: String) = n(key).also { require(it >= 0) }
    fun terminal(p: String) = Terminal(GeoPoint(n(p+"Lat"),n(p+"Lon")),n(p+"AglM"),n(p+"GainDbi"),loss(p+"LossDb"))
    val s = RadioLinkSpec(terminal("tx"),terminal("rx"),link.getValue("frequencyHz").toLong(),
        n("txPowerW"),link.getValue("rxSensitivityDbm").ifBlank { null }?.let { n("rxSensitivityDbm") },
        loss("additionalLossDb"),loss("fadeMarginDb"))
    fun v(k: String) = params.getValue(k).toDouble()
    fun code(k: String) = params.getValue(k).toInt()
    val options = TlsOptions(s.tx.antennaHeightAglM,s.rx.antennaHeightAglM,v("eps"),v("sigma"),
        v("n"),s.frequencyHz/1e6,code("pol"),code("climate"),v("time"),v("location"),v("situation"),code("mode"))
    Radio.eirp(s)
    return s to options
}

internal fun cuts(params: Map<String,String>, prefix: String, hz: Long): Cuts {
    fun antenna(end: String): OrientedCut? {
        val key = prefix+end
        val csv = params[key+"Csv"] ?: return null
        require(params[key+"Hz"]?.toLongOrNull()==hz) { "PATTERN_BAND" }
        val angle = params[key+"Angle"]?.toDoubleOrNull()
        require(angle != null && angle in 0.0..360.0) { "PATTERN_ANGLE" }
        return OrientedCut(Pattern.csv(csv),angle)
    }
    return Cuts(antenna("Tx"),antenna("Rx"))
}

internal fun simulate(tile: Relief?, link: Map<String,String>, params: Map<String,String>, map: Boolean, localMap: LocalMap? = null, progress: (Int,Int)->Unit): Plot {
    if (tile == null) return Plot("Lipsește dala HGT. Deschide fișierul de relief.")
    val models=Catalog.validate(link,params,map)
    fun annotate(plot: Plot) = if (models.isEmpty() || plot.image==null) plot
        else plot.copy(text=plot.text+"\n"+models.joinToString("\n"))
    if (map) {
        val direction = params["direction"] ?: "down"
        require(direction in setOf("down","up","both"))
        val site = mapOf("txLat" to link.getValue("txLat"),"txLon" to link.getValue("txLon"),
            "rxLat" to link.getValue("txLat"),"rxLon" to link.getValue("txLon"))
        val down = if (direction=="up") null else inputs(link+site,params)
        val up = if (direction=="down") null else {
            val reverse = params.filterKeys { it.startsWith("up") }.mapKeys { it.key.removePrefix("up") }
            inputs(reverse+site,params+("pol" to reverse.getValue("pol")))
        }
        if (direction=="both" && (down?.first?.rxSensitivityDbm==null || up?.first?.rxSensitivityDbm==null))
            return Plot("Completează sensibilitatea utilizatorului și a repetorului pentru marja bidirecțională.")
        return annotate(coverage(tile,down,up,params,localMap,progress))
    }
    val (s,options) = inputs(link,params)
    val d = Radio.distance(s.tx.point,s.rx.point)
    if (d <= 1000 || d > 2000000) return Plot("Distanță în afara domeniului ITM al aplicației (>1–2000 km).")
    val count = ceil(d / if (tile.side==3601) 30 else 90).toInt()
    if (count > 10000) return Plot("Profil prea lung pentru această rezoluție.")
    val line = profile(tile,s.tx.point,s.rx.point,count) { Thread.currentThread().isInterrupted }
    val raw = DoubleArray(line.size)
    for ((i,sample) in line.withIndex()) {
        raw[i] = sample.elevationM ?: return Plot("Relief lipsă la punctul ${i+1} din ${line.size}. Calcul oprit.")
    }
    val result = Itm.predict(options,d/count,raw)
    val db = result.basicLossDb ?: return Plot("ITM indisponibil • cod ${result.code}, avertismente ${result.flags}")
    val cuts = cuts(params,"down",s.frequencyHz)
    val correction = cuts.correction(s.tx.point,s.rx.point)
    val rx = Radio.eirp(s)+correction-db+s.rx.peakGainDbi-s.rx.feederLossDb-s.additionalLossDb
    fun fmt(x: Double) = String.format(Locale.ROOT,"%.2f",x.also { require(it.isFinite()) })
    val margin = s.rxSensitivityDbm?.let { fmt(rx-it-s.fadeMarginDb)+" dB" } ?: "necunoscută"
    val chart = section(raw,d,s.frequencyHz,s.tx.antennaHeightAglM,s.rx.antennaHeightAglM)
    val geometry = chart.assess(d)
    val erp = Radio.eirp(s)-2.15
    val az = ro.radioiot.propagation.core.bearingDeg(s.tx.point,s.rx.point)
    return annotate(Plot("""
        Estimare NTIA ITM • TLS • 62168e6
        ${tile.name} • ${tile.sourceLabel()}
        ${raw.size} puncte • pas ${fmt(d/count)} m
        ${cuts.describe()} • corecție ${fmt(correction)} dB
        Azimut TX → RX ${fmt(az)}° • ${fmt(s.frequencyHz/1e6)} MHz
        Cote suprafață TX/RX ${fmt(raw.first())} / ${fmt(raw.last())} m
        Cote antene TX/RX ${fmt(raw.first()+s.tx.antennaHeightAglM)} / ${fmt(raw.last()+s.rx.antennaHeightAglM)} m
        ERP ${fmt(erp)} dBm • EIRP ${fmt(Radio.eirp(s))} dBm la câștig maxim
        Pierdere de bază ${fmt(db)} dB
        RX ${fmt(rx)} dBm • marjă $margin
        Cod ${result.code} • avertismente 0x${result.flags.toString(16)}
        TX → RX • ${fmt(d/1000)} km • k=4/3
        Ocru teren curbat • alb rază directă • turcoaz 60% F1
        Rază directă ${if (geometry.losM>0) "liberă" else "obturată"} • minim ${fmt(geometry.losM)} m
        Minim F1 ${fmt(geometry.fresnelPercent)}% la ${fmt(geometry.bottleneckM)} m de TX
        Ridicare RX pentru 60% F1 cu TX fix • ${fmt(geometry.raiseRxM)} m
        Geometrie estimată pe eșantioane, fără garanție de recepție
        Degajare minimă 60% F1 ${fmt(chart.clearanceM)} m
    """.trimIndent(), drawSection(chart), measurements=ro.radioiot.propagation.ui.Measurements("dBm",listOf(rx),listOf(result.flags))))
}


internal fun terrainLink(tile: Relief?, link: Map<String,String>, params: Map<String,String>) =
    simulate(tile,link,params,false) { _,_ -> }.text
