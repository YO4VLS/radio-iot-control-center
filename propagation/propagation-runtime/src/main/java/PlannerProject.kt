package ro.radioiot.propagationlab

import ro.radioiot.propagation.core.SiteHeight
import ro.radioiot.propagation.ui.Plot
import ro.radioiot.propagation.ui.Scenario

/** Canonical project representation from a completed planner calculation, never from draft fields. */
internal fun plannerProject(link:Map<String,String>,params:Map<String,String>,plot:Plot,
                            roof:SiteHeight.Roof?,examples:String?=null):Scenario? {
    val m=plot.measurements ?: return null
    if(plot.terrain.isEmpty()) return null
    val keys=listOf("frequencyHz","txPowerW","additionalLossDb","fadeMarginDb","rxSensitivityDbm",
        "txLat","txLon","txAglM","txGainDbi","txLossDb","rxLat","rxLon","rxAglM","rxGainDbi","rxLossDb")
    val full=link+mapOf("rxLat" to link.getValue("txLat"),"rxLon" to link.getValue("txLon"))
    val canonical=keys.associateWith(full::getValue)
    val opts=params.toMutableMap()
    // Advanced form's inactive reverse fields must still exist for restoration.
    for(key in listOf("upfrequencyHz","uptxPowerW","uptxAglM","uptxGainDbi","uptxLossDb",
        "uprxAglM","uprxGainDbi","uprxLossDb","upadditionalLossDb","upfadeMarginDb","uprxSensitivityDbm","uppol"))
        opts.putIfAbsent(key,"")
    var summary=plot.text+examples?.let { "\n"+it }.orEmpty()
    if(roof!=null) {
        require(roof.usableByItm && kotlin.math.abs(roof.modelAglM-canonical.getValue("txAglM").toDouble())<1e-8)
        opts.putAll(mapOf("roofGroundM" to roof.groundM.toString(),"roofBuildingM" to roof.buildingM.toString(),
            "roofMastM" to roof.mastM.toString(),"roofSurfaceM" to roof.surfaceM.toString()))
        summary+="\nCote rooftop confirmate de utilizator • teren ${roof.groundM} m, clădire ${roof.buildingM} m, suport ${roof.mastM} m, suprafață model ${roof.surfaceM} m. Cotă TX ${roof.amslM} m."
    }
    return Scenario(canonical,opts,true,plot.terrain,m,summary)
}

/** Recalculate only with exactly the original relief hashes. No network or mutation. */
internal fun recalculateProject(project:Project,active:ro.radioiot.propagation.terrain.Region?,
                                open:(String)->java.io.InputStream,progress:(Int,Int)->Unit):Project {
    val s=project.scenario
    require(s.map && s.measurements.unit=="dB")
    validateTransfer(project)
    val relief=if(active!=null && active.hashes==s.terrain) active
        else ro.radioiot.propagation.terrain.BundledRelief.load(s.terrain.keys.toList(),open)
    require(relief!=null && relief.hashes==s.terrain) { "RELIEF_HASH" }
    val plot=simulate(relief,s.link,s.params,true,null,progress)
    val measurements=requireNotNull(plot.measurements)
    require(measurements.unit==s.measurements.unit)
    val note=if("roofSurfaceM" in s.params) "\nCote rooftop istorice păstrate în parametri; AGL original folosit cu hashurile de relief identice." else ""
    val examples=s.summary.lines().filter { it.startsWith(EXAMPLE) || it.startsWith(LEFT_OUT) }.joinToString("") { "\n"+it }
    return project.copy(scenario=s.copy(measurements=measurements,summary=plot.text+examples+note),imported=false)
}
