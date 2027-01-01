package ro.radioiot.propagationlab

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.api.RepeaterSpec
import ro.radioiot.propagation.api.RfObservation
import ro.radioiot.propagation.runtime.PropagationRuntime
import ro.radioiot.propagation.ui.PlannerWorkspace

private fun texts(v:View):List<String> = (if(v is TextView) listOf(v.text.toString()+"|"+v.hint) else emptyList())+
    ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { texts(g.getChildAt(it)) } }.orEmpty())

private fun Instrumentation.until(what:String,tries:Int=300,ready:()->Boolean) {
    for(i in 0 until tries) { var ok=false;runOnMainSync { ok=ready() };if(ok) return;Thread.sleep(100) }
    error(what)
}
private fun root(d:android.app.Dialog)=d.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as PlannerWorkspace

/** Synthetic repeater; not a real station. */
private val sample=RepeaterSpec("TEST • loc sintetic",GeoPoint(44.5,28.25,1000.0),145_675_000L,145_075_000L,null,null,null,"listă de test",null)

internal fun Instrumentation.checkHost() {
    check(megahertz(145_675_000)=="145.675" && megahertz(439_000_000)=="439" && megahertz(145_787_500)=="145.7875")
    check(PropagationRuntime.unpack(PropagationRuntime.pack(sample))==sample)
    val draft=requireNotNull(siteState(sample).getBundle("draft"))
    // What the list does not state must not appear as a number.
    check(draft.keySet()==setOf("mhz","returnMHz") && !siteState(sample).getBoolean("both"))
    check(siteNote(sample).let { "circa 1 km" in it && "puterea" in it && "înălțimea antenei" in it && "sensibilitatea" in it })
    val far=sample.copy(id="ALT • Brașov",site=GeoPoint(45.6,25.6))
    check(nearest(sample.site,listOf(far,sample),"").map { it.first }==listOf(sample,far))
    check(nearest(sample.site,listOf(far,sample),"brasov").single().first==far && nearest(sample.site,listOf(far,sample),"145,6").size==2)
    check(PropagationRuntime.unpack(android.os.Bundle().apply { putDouble("lat",120.0);putDouble("lon",0.0) })==null)

    val before=PropagationRuntime.host
    targetContext.getSharedPreferences("rpl_licence_v1",0).let { p ->
        // The data licence is shown to people; this test accepts it the way the button does.
        val licence=targetContext.assets.open("dem-info/dobrogea-v1/LICENCE-GLO90.txt").bufferedReader().use { it.readText() }
        val key=java.security.MessageDigest.getInstance("SHA-256").digest((ro.radioiot.propagation.terrain.Dobrogea.NOTICE+licence).toByteArray()).joinToString("") { "%02x".format(it) }
        p.edit().putBoolean(key,true).commit()
    }
    try {
        PropagationRuntime.host=object:PropagationRuntime.Host {
            override val title="Gazdă de test"
            override val light=true
            override fun palette()=PlannerWorkspace.Palette(canvas=0xfff4f6f8.toInt(),panel=0xffffffff.toInt(),text=0xff101820.toInt(),
                muted=0xff4a5a68.toInt(),input=0xffffffff.toInt(),onAccent=0xffffffff.toInt(),accent=0xff00658a.toInt())
            override fun sites()=listOf(sample)
            override fun selectedPoint():GeoPoint?=null
            override fun observations()=emptyList<RfObservation>()
        }
        val a=startActivitySync(PropagationRuntime.intent(targetContext,sample).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun dialog()=LabActivity::class.java.getDeclaredField("plannerDialog").let { it.isAccessible=true;it.get(a) as? android.app.Dialog }
        until("Planner did not open from the host") { dialog()?.isShowing==true }
        until("The site is not in the form") { texts(root(dialog()!!).controls).let { l -> l.any { it.startsWith("145.675|") } && l.any { it.startsWith("145.075|") } } }
        runOnMainSync {
            val view=root(dialog()!!);val all=texts(view.controls)
            for(key in listOf("txPowerW","txAglM","txGainDbi","rxAglM","rxGainDbi","rxSensitivityDbm"))
                check(view.findViewWithTag<TextView>(key).text.isEmpty()) { "Unknown value was filled in: $key" }
            check(all.any { "circa 1 km" in it } && view.palette.canvas==0xfff4f6f8.toInt())
            dialog()!!.cancel()
        }
        until("Closing the map did not return to the host") { a.isFinishing }
    } finally { PropagationRuntime.host=before }
}

internal fun Instrumentation.checkCalculationErrors() {
    val a:Activity=startActivitySync(Intent(targetContext,LabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    for((error,text) in listOf(UnsatisfiedLinkError("x") to "Motorul ITM",OutOfMemoryError("x") to "Memorie insuficientă",IllegalStateException("x") to "Calcul indisponibil")) {
        var dialog:android.app.Dialog?=null
        runOnMainSync { dialog=Planner(a,null,null,compute={ _,_ -> throw error }) {}.open() }
        until("Error is not shown: $text") { texts(root(dialog!!)).any { it.startsWith(text) } }
        runOnMainSync { dialog!!.dismiss() }
    }
    runOnMainSync { a.finish() }
}

/** The simple path on real relief: frequency and height only, then a place on the map; then the advanced form. */
internal fun Instrumentation.checkCoverage(shots:String?=null):String {
    check(stepFor(150000)==1500 && stepFor(80000)==800 && stepFor(5000)==100 && radiusStops.all { it*1000/stepFor((it*1000).toInt())<=100 })
    check(autoStops.all { it/stepFor(it)<=100 } && stopFor(0.0)==5000 && stopFor(61000.0)==80000 && stopFor(1e9)==150000)
    check(legendRows("dB",-120.0)==legendRows("dBm",null) && legendRows("dBm",null).first()=="Foarte puternic   peste −73 dBm")
    check(coverageColor(-.1,true)==0 && (listOf(47.0,27.0,15.0,7.0,0.0).map { coverageColor(it,true) }.toSet()).size==5)
    val a:Activity=startActivitySync(Intent(targetContext,LabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    lateinit var dialog:android.app.Dialog
    fun views(v:View=root(dialog)):List<View> = listOf(v)+((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } }.orEmpty())
    fun effective(v:View):Boolean { var x:View?=v;while(x!=null && x!==root(dialog)) { if(x.visibility!=View.VISIBLE) return false;x=x.parent as? View };return true }
    fun press(label:String)=views().filterIsInstance<android.widget.Button>().first { it.text.startsWith(label) && effective(it) }.performClick()
    fun line(label:String)=views().filterIsInstance<TextView>().firstOrNull { it.text.startsWith(label) && effective(it) }?.text?.toString()
    fun shown(label:String)=line(label)!=null
    fun field(key:String)=root(dialog).findViewWithTag<TextView>(key)
    fun capture(name:String) { if(shots==null) return
        waitForIdleSync();Thread.sleep(500)
        val b=requireNotNull(uiAutomation.takeScreenshot())
        java.io.File(targetContext.cacheDir,"planner-$shots-$name.png").outputStream().use { check(b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) };b.recycle() }
    fun calculate():Long {
        val start=android.os.SystemClock.elapsedRealtime()
        runOnMainSync { press("Calculează acoperirea");check(!shown("Suprafață acoperită")) { "Calculation did not start" } }
        // A debug build on an emulator with two processors is slow; a failure must still be told apart from that.
        until("Coverage was not calculated",1800) { check(!shown("Calcul indisponibil")) { "Calculation failed" };shown("Suprafață acoperită") }
        return android.os.SystemClock.elapsedRealtime()-start
    }
    try {
        // The whole allowed radius in the middle of the country: the most relief tiles at once.
        val middle=GeoPoint(46.0,25.0)
        val far=findReach(targetContext.assets,middle,null,mapOf("txLat" to "46.0","txLon" to "25.0","rxLat" to "46.0","rxLon" to "25.1","frequencyHz" to "145675000","txPowerW" to "25",
            "txAglM" to "30","rxAglM" to "1.5","txGainDbi" to "0","rxGainDbi" to "0","txLossDb" to "0","rxLossDb" to "0","additionalLossDb" to "0","fadeMarginDb" to "0","rxSensitivityDbm" to ""),
            mapOf("eps" to "15","sigma" to "0.008","n" to "301","pol" to "1","climate" to "5","time" to "50","location" to "50","situation" to "50","mode" to "12","direction" to "down")) { _,_ -> }
        check(far.radiusM in autoStops && far.farthestM!=null)
        runOnMainSync { dialog=Planner(a,null,null,resume=siteState(sample),site=sample) {}.open() }
        until("Form") { views().any { it.tag=="mhz" } }
        capture("form")
        runOnMainSync {
            check(effective(field("txPowerW")) && !effective(field("rxSensitivityDbm")) && !shown("Repetor de munte")) { "The simple form must stay simple" }
            press("Calculează acoperirea")
            check(shown("Completează: înălțimea antenei."))
            field("txAglM").text="30"
        }
        val ms=calculate()
        runOnMainSync {
            check(shown("Foarte puternic   peste −73 dBm") && shown("Bate bine până la") && shown("Numai ieșirea repetorului"))
            val note=requireNotNull(line("Calculat cu ce ai scris."))
            check("câștigul antenei, cablul" in note && "10 W" in note && "1,5 m" in note)
            check(field("txPowerW").text.isEmpty() && field("rxAglM").text.isEmpty() && field("radius").text.isEmpty()) { "References must not enter the form" }
        }
        capture("result")
        runOnMainSync { views().filterIsInstance<OsmMapView>().single().select!!(GeoPoint(44.54,28.25)) }
        until("Place was not described") { views().filterIsInstance<TextView>().any { "Pe această direcție:" in it.text && effective(it) } }
        runOnMainSync {
            // A wide screen has no tabs: the results are beside the map.
            val workspace=root(dialog) as ro.radioiot.propagation.ui.PlannerWorkspace
            if(workspace.isWide) check(views().filterIsInstance<android.widget.Button>().none { it.text.startsWith("Rezultate") && effective(it) }) else press("Rezultate")
            check(shown("Bate bine până la"))
        }
        capture("numbers")
        runOnMainSync {
            press("Avansat");check(effective(field("rxSensitivityDbm")))
            press("Repetor de munte");press("Mobil")
            check(field("txPowerW").text.toString()=="100" && field("txGainDbi").text.toString()=="11.15" && shown("Exemplu, nu datele repetorului: puterea"))
            // A value written by the user is no longer an example.
            field("txPowerW").text="40";check(shown("Exemplu, nu datele repetorului: înălțimea antenei"))
            field("radius").text="80000";field("step").text="800"
        }
        val fixed=calculate()
        runOnMainSync { check(field("txPowerW").text.toString()=="40" && field("returnMHz").text.toString()=="145.075" && shown("Exemplu, nu datele repetorului: înălțimea antenei")) }
        return "COVERAGE_PASS simplu $ms ms, 80 km $fixed ms, ${Runtime.getRuntime().availableProcessors()} procesoare"
    } finally { runOnMainSync { runCatching { dialog.dismiss() };a.finish() } }
}
