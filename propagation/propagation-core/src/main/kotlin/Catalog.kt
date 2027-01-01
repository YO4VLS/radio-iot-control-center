package ro.radioiot.propagation.core

data class AntennaSpec(
    val id: Int, val model: String, val lowMHz: Int, val highMHz: Int,
    val gain: Double, val reference: String, val beam: Boolean = false,
    val nominalBand: Boolean = false, val confirmedDbi: Boolean = true
) {
    fun matches(hz: Long) = hz in lowMHz*1000000L..highMHz*1000000L
    fun gainDbi(hz: Long): Double {
        require(matches(hz) && confirmedDbi)
        return gain
    }
    val label get() = "$model • $lowMHz–$highMHz MHz • $gain "+if (confirmedDbi) "dBi" else "dB (?)"
}

object Catalog {
    const val X = "https://www.diamond-ant.co.jp/product/ama/fix/fix_4x.html"
    const val EXPORT = "https://www.diamond-ant.co.jp/english/amateur/antenna/ante_2base/ante_base3.html"
    const val BEAM = "https://www.diamond-ant.co.jp/english/amateur/antenna/ante_2base/ante_base1.html"

    // Stable identifiers stored in saved scenarios. Band filters for X-series are local policy.
    val entries = buildList {
        fun dual(id: Int,model: String,vhf: Double,uhf: Double,confirmed: Boolean=true) {
            val source=if (confirmed) X else EXPORT
            add(AntennaSpec(id,model,144,146,vhf,source,nominalBand=true,confirmedDbi=confirmed))
            add(AntennaSpec(id+1,model,430,440,uhf,source,nominalBand=true,confirmedDbi=confirmed))
        }
        dual(10,"X30",3.0,5.5)
        dual(20,"X50",4.5,7.2)
        dual(30,"X200",6.0,8.0)
        dual(40,"X300",6.5,9.0)
        dual(50,"X520M",8.3,11.7)
        dual(60,"X700H",9.3,13.0)
        dual(70,"X510N",8.3,11.7,false)
        dual(80,"X510MH",8.3,11.7,false)
        add(AntennaSpec(90,"A1430S8",144,146,9.0,BEAM,true))
        add(AntennaSpec(91,"A1430S8",430,440,10.0,BEAM,true))
        add(AntennaSpec(92,"A430S10R2 • single",430,440,13.1,BEAM,true))
        add(AntennaSpec(93,"A430S15R2 • single",430,440,14.8,BEAM,true))
        add(AntennaSpec(94,"A502HBR2",50,53,6.3,BEAM,true))
    }
    fun byId(id: Int) = entries.single { it.id==id }

    fun validate(link: Map<String,String>,params: Map<String,String>,map: Boolean): List<String> {
        val direction=if (map) params["direction"] else "down"
        return listOf("downTx","downRx","returnTx","returnRx").mapNotNull { slot ->
            val up=slot.startsWith("return")
            if ((up && direction=="down") || (!up && direction=="up")) return@mapNotNull null
            val id=params[slot+"Catalog"] ?: return@mapNotNull null
            val spec=byId(id.toInt())
            val tx=slot.endsWith("Tx")
            val source=if (up) params else link
            val prefix=if (up) "up" else ""
            val hz=source.getValue(prefix+"frequencyHz").toLong()
            val gain=source.getValue(prefix+if (tx) "txGainDbi" else "rxGainDbi").toDouble()
            require(spec.gainDbi(hz)==gain) { "GAIN" }
            require(!map || !spec.beam || params.containsKey(slot+"Csv")) { "BEAM_CSV" }
            val mode=when {
                params.containsKey(slot+"Csv") -> "CSV"
                spec.beam -> "pe axă"
                else -> "azimut constant"
            }
            val role=when(slot) {
                "downTx" -> "Ieșire TX"
                "downRx" -> "Ieșire RX"
                "returnTx" -> "Intrare TX"
                else -> "Intrare RX"
            }
            "$role • ${spec.model} • ${spec.gain} dBi nominal • $mode"
        }
    }
}
