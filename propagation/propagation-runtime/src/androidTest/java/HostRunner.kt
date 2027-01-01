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

/** The whole path of the coverage page on real relief: ask, fill from examples, calculate, read. [shots] saves captures. */
internal fun Instrumentation.checkCoverage(shots:String?=null):String {
    check(stepFor(80000)==800 && stepFor(30000)==300 && stepFor(5000)==100 && radiusStops.all { it*1000/stepFor((it*1000).toInt())<=100 })
    check(legendRows("dB",-120.0)==listOf("Excelent   peste −100 dBm","Bun   −105 … −100 dBm","Mediu   −112 … −105 dBm","Slab   −120 … −112 dBm"))
    check(legendRows("dB",null).first()=="Excelent   peste 20 dB peste prag")
    check(coverageColor(-.1,true)==0 && (listOf(20.0,15.0,8.0,0.0).map { coverageColor(it,true) }.toSet()).size==4)
    val a:Activity=startActivitySync(Intent(targetContext,LabActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    lateinit var dialog:android.app.Dialog
    fun views(v:View=root(dialog)):List<View> = listOf(v)+((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } }.orEmpty())
    fun press(label:String)=views().filterIsInstance<android.widget.Button>().first { it.text.startsWith(label) && it.visibility==View.VISIBLE }.performClick()
    fun shown(label:String)=views().filterIsInstance<TextView>().any { it.text.startsWith(label) && it.visibility==View.VISIBLE }
    fun value(key:String)=root(dialog).findViewWithTag<TextView>(key).text.toString()
    fun capture(name:String) { if(shots==null) return
        waitForIdleSync();Thread.sleep(500)
        val b=requireNotNull(uiAutomation.takeScreenshot())
        java.io.File(targetContext.cacheDir,"planner-$shots-$name.png").outputStream().use { check(b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) };b.recycle() }
    try {
        runOnMainSync { dialog=Planner(a,null,null,resume=siteState(sample),site=sample) {}.open() }
        until("Form") { views().any { it.tag=="mhz" } }
        capture("form")
        runOnMainSync {
            press("Calculează acoperirea")
            check(shown("Completează: puterea") && !shown("Exemplu,")) { "A missing value must be asked for" }
            press("Repetor de munte");press("Mobil")
            check(value("txPowerW")=="100" && value("txGainDbi")=="11.15" && value("radius")=="80000" && value("step")=="800")
            check(shown("Exemplu, nu datele repetorului: puterea") && !shown("Completează:"))
            // A value written by the user is no longer an example.
            root(dialog).findViewWithTag<TextView>("txPowerW").text="40"
            check(shown("Exemplu, nu datele repetorului: înălțimea antenei"))
        }
        val start=android.os.SystemClock.elapsedRealtime()
        runOnMainSync { press("Calculează acoperirea") }
        // A debug build on an emulator with two processors is slow; a failure must still be told apart from that.
        until("Coverage was not calculated",1200) { check(!shown("Calcul indisponibil")) { "80 km failed" };shown("Suprafață acoperită") }
        val ms=android.os.SystemClock.elapsedRealtime()-start
        runOnMainSync {
            check(shown("Excelent   peste −100 dBm") && shown("Exemplu, nu datele repetorului: înălțimea antenei") && shown("Numai ieșirea repetorului"))
            check(value("txPowerW")=="40" && value("returnMHz")=="145.075")
        }
        capture("result")
        runOnMainSync { press("Rezultate") }
        capture("numbers")
        return "COVERAGE_PASS ${ms} ms, ${Runtime.getRuntime().availableProcessors()} procesoare"
    } finally { runOnMainSync { runCatching { dialog.dismiss() };a.finish() } }
}
