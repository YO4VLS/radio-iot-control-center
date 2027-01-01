package ro.radioiot.propagationlab

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import ro.radioiot.propagation.ui.LabView

private fun Activity.labView() =
    findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LabView

private fun Instrumentation.recreateLab(activity: Activity): Activity {
    val monitor = addMonitor(LabActivity::class.java.name, null, false)
    try {
        runOnMainSync { activity.recreate() }
        val next = requireNotNull(monitor.waitForActivityWithTimeout(15000))
        waitForIdleSync()
        check(next !== activity)
        return next
    } finally {
        removeMonitor(monitor)
    }
}

internal fun Instrumentation.checkRecreation() {
    val first = startActivitySync(Intent(targetContext, LabActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    runOnMainSync {
        first.labView().apply {
            restorePanels(Bundle().apply {
                putBoolean("lab.itm",true)
                putBoolean("lab.reverse",true)
                putInt("lab.opacity",37)
            })
            chooseDobrogeaMap()
        }
    }
    val second = recreateLab(first)
    var ready = false
    for (attempt in 1..150) {
        runOnMainSync { ready = second.labView().mapNote.text.startsWith("607 repere") }
        if (ready) break
        Thread.sleep(100)
    }
    check(ready)
    val third = recreateLab(second)
    runOnMainSync {
        val lab = third.labView()
        val state = Bundle()
        lab.savePanels(state)
        check(state.getBoolean("lab.itm") && state.getBoolean("lab.reverse"))
        check(state.getInt("lab.opacity")==37)
        check(lab.mapNote.text.startsWith("607 repere"))
        lab.removeMap()
    }
    val fourth = recreateLab(third)
    runOnMainSync {
        check(fourth.labView().mapNote.text.startsWith("Opțional"))
        checkPlannerLayout(fourth)
        fourth.finish()
    }
}

private fun checkPlannerLayout(activity:Activity) {
    val planner=Planner(activity,null,null) {}
    val dialog = planner.open()
    try {
        val root = dialog.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ro.radioiot.propagation.ui.PlannerWorkspace
        fun attached(v:android.view.View)= (v.parent as? android.view.View)?.parent != null
        fun size(width:Int) {
            val dp = activity.resources.displayMetrics.density
            val w = (width*dp).toInt()
            val h = (600*dp).toInt()
            root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w,android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(h,android.view.View.MeasureSpec.EXACTLY))
            root.layout(0,0,w,h)
        }
        size(390)
        // One page on a phone: parameters, map, results, then the rest.
        check(!root.isWide && attached(root.controls) && attached(root.mapContent) && attached(root.results) && attached(root.extras))
        check(root.controls.top<root.mapContent.top && root.mapContent.top<root.results.top && root.extras.visibility==android.view.View.GONE)
        root.show(0)
        size(1100)
        check(root.isWide && attached(root.controls) && attached(root.mapContent) && attached(root.results))
        check(root.toggleMapOnly()); check(!attached(root.controls) && attached(root.mapContent))
        check(!root.toggleMapOnly()); check(attached(root.results))
        size(390)
        check(!root.isWide && attached(root.controls) && attached(root.mapContent))
        root.show(0)
        val snapshot=planner.snapshot()
        check(snapshot.getDouble("lat")==44.17672 && snapshot.getInt("radius")==5000)
        check(snapshot.getInt("panel")==0)
    } finally {
        dialog.dismiss()
    }
}

/** Actual emulator capture, with honest offline map / no invented simulation outputs. */
internal fun Instrumentation.checkVisualCapture(wide:Boolean) {
    val activity=startActivitySync(Intent(targetContext,LabActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    var activeDialog:android.app.Dialog?=null
    lateinit var root:ro.radioiot.propagation.ui.PlannerWorkspace
    fun descendants(v:android.view.View):List<android.view.View> =
        listOf(v)+if(v is ViewGroup) (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()
    fun fields()=descendants(root).filterIsInstance<android.widget.EditText>()
    fun snapshot(name:String) {
        waitForIdleSync()
        Thread.sleep(300)
        val bmp=requireNotNull(uiAutomation.takeScreenshot())
        val file=java.io.File(targetContext.cacheDir,name)
        file.outputStream().use { check(bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)) }
        bmp.recycle()
    }
    try {
        runOnMainSync {
            activity.getSharedPreferences("rpl_map_v1",android.content.Context.MODE_PRIVATE)
                .edit().putBoolean("mapOnline",false).commit()
            val dialog=Planner(activity,null,null) {}.open()
            activeDialog=dialog
            root=dialog.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ro.radioiot.propagation.ui.PlannerWorkspace
        }
        var ready=false
        for(attempt in 1..240) {
            runOnMainSync { ready=fields().any { it.hint?.toString()?.startsWith("Frecvență")==true } }
            if(ready) break
            Thread.sleep(250)
        }
        check(ready) { "Inline RF editor not loaded" }
        runOnMainSync {
            check(root.isWide==wide) { "Unexpected workspace width" }
            check(descendants(root.mapContent).filterIsInstance<OsmMapView>().size==1)
            val buttons=descendants(root.mapContent).filterIsInstance<android.widget.Button>()
            check(buttons.any { it.text=="Detalii OSM" } && buttons.none { it.text=="Satelit" })
            root.show(0)
        }
        snapshot(if(wide) "planner-wide.png" else "planner-phone.png")
        runOnMainSync {
            root.show(1)
            val button=descendants(root).filterIsInstance<android.widget.Button>()
                .single { it.text=="Înălțime pe bloc / suport" }
            button.performClick()
            check(fields().any { it.hint=="Cotă teren real (m)" })
            check(fields().any { it.hint=="Înălțime clădire (m)" })
            check(fields().any { it.hint=="Suport / antenă deasupra acoperișului (m)" })
            check(activeDialog?.isShowing==true)
        }
        snapshot(if(wide) "planner-wide-roof.png" else "planner-phone-roof.png")
        runOnMainSync {
            fun field(hint:String)=fields().single { it.hint==hint }
            field("Cotă teren real (m)").setText("36")
            field("Înălțime clădire (m)").setText("32")
            field("Suport / antenă deasupra acoperișului (m)").setText("3")
            check(descendants(root).filterIsInstance<android.widget.TextView>()
                .any { it.text.startsWith("Cotă TX 71.0 m") })
        }
        val buildings=targetContext.assets.open("constanta-buildings.geojson").use { LocalMap.read(it) }.clutter
        val point=buildings.asSequence().filter { it.classified && !it.forest }.map { obstacle ->
            val ring=obstacle.rings.first().dropLast(1)
            ro.radioiot.propagation.api.GeoPoint(ring.map { it.latitudeDeg }.average(),ring.map { it.longitudeDeg }.average())
        }.first { p -> ro.radioiot.propagation.core.SiteHeight.buildings(p,buildings).size==1 }
        runOnMainSync {
            activeDialog?.dismiss()
            activeDialog=Planner(activity,null,null,startAt=point,initialZoom=128f) {}.open()
            root=activeDialog!!.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ro.radioiot.propagation.ui.PlannerWorkspace
        }
        var buildingReady=false
        for(attempt in 1..240) {
            runOnMainSync {
                buildingReady=descendants(root).filterIsInstance<android.widget.TextView>()
                    .any { it.text.toString().startsWith("Clădire identificată") }
            }
            if(buildingReady) break
            Thread.sleep(250)
        }
        check(buildingReady) { "Actual GIS footprint not detected" }
        snapshot(if(wide) "planner-wide-block.png" else "planner-phone-block.png")
        // The DTM fixture is synthetic; this separately captures the real imported-zone UI,
        // never claiming the fixture is measured terrain or producing RF results from it.
        val encoded=context.assets.open("urban-dtm-synthetic.b64").use { it.readBytes() }
        val tile=ro.radioiot.propagation.terrain.UrbanDtm.read(android.util.Base64.decode(encoded,android.util.Base64.DEFAULT).inputStream())
        val mosaic=ro.radioiot.propagation.terrain.UrbanDtmMosaic(listOf(tile),tile.datum)
        runOnMainSync {
            activeDialog?.dismiss()
            activeDialog=Planner(activity,null,null,startAt=ro.radioiot.propagation.api.GeoPoint(44.17,28.65),initialZoom=16f,urbanDtm=mosaic,urbanTiles=listOf(tile)) {}.open()
            root=activeDialog!!.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ro.radioiot.propagation.ui.PlannerWorkspace
        }
        var dtmReady=false
        for(attempt in 1..240) {
            runOnMainSync {
                dtmReady=descendants(root).filterIsInstance<android.widget.TextView>().any { it.text.toString().startsWith("Datum DTM:") }
            }
            if(dtmReady) break
            Thread.sleep(250)
        }
        check(dtmReady) { "DTM metrics unavailable" }
        runOnMainSync {
            val toggle=descendants(root.mapContent).filterIsInstance<android.widget.CheckBox>().single { it.text.toString().startsWith("Zone DTM offline") }
            check(toggle.isChecked)
            toggle.performClick();check(!toggle.isChecked)
            toggle.performClick();check(toggle.isChecked)
            check(descendants(root.mapContent).filterIsInstance<OsmMapView>().size==1)
            root.show(0)
        }
        snapshot(if(wide) "planner-wide-dtm.png" else "planner-phone-dtm.png")
    } finally {
        runOnMainSync { activeDialog?.dismiss(); activity.finish() }
    }
}
