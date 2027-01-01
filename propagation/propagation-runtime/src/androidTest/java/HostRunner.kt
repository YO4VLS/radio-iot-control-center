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

private fun Instrumentation.until(what:String,ready:()->Boolean) {
    for(i in 0 until 300) { var ok=false;runOnMainSync { ok=ready() };if(ok) return;Thread.sleep(100) }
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
    check(draft.keySet()==setOf("mhz","returnMHz") && siteState(sample).getBoolean("both"))
    check(!siteState(sample.copy(uplinkHz=null)).getBoolean("both"))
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
            check(all.any { it=="|Putere TX • W" } && all.any { it=="|Înălțime TX deasupra suprafeței modelului • m" }) { "Unknown values were filled in" }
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
