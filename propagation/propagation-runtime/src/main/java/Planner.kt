package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import ro.radioiot.propagation.core.SiteHeight
import ro.radioiot.propagation.core.Obstacle
import ro.radioiot.propagation.terrain.project
import ro.radioiot.propagation.api.RepeaterSpec
import android.text.InputType
import android.view.View
import android.widget.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Catalog
import ro.radioiot.propagation.terrain.Region
import ro.radioiot.propagation.terrain.OsmViewport
import ro.radioiot.propagation.terrain.CoverageContours
import ro.radioiot.propagation.terrain.CoverageEdge
import ro.radioiot.propagation.terrain.CoverageLevels
import ro.radioiot.propagation.terrain.usualReach
import ro.radioiot.propagation.terrain.Grid
import ro.radioiot.propagation.terrain.WebTileGrid
import ro.radioiot.propagation.core.Radio
import kotlin.math.*
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal class Planner(private val host: Activity, private val imported: Region?,
                       private val custom: LocalMap?,
                       private val openHf: (() -> Unit)? = null,
                       private val useHeight: (Double)->Unit = {},
                       private val projects: ((ro.radioiot.propagation.ui.Scenario?)->Unit)? = null,
                       startAt:GeoPoint=GeoPoint(44.17672,28.65076),
                       initialZoom:Float=1f,
                       private val resume:android.os.Bundle?=null,
                       private val reliefPacks: ((android.os.Bundle)->Unit)? = null,
                       private val urbanDtm: ro.radioiot.propagation.terrain.UrbanDtmMosaic? = null,
                       private val urbanTiles:List<ro.radioiot.propagation.terrain.UrbanDtm> = emptyList(),
                       private val urbanPacks: ((android.os.Bundle)->Unit)? = null,
                       private val site:RepeaterSpec? = null,
                       private val sites:(()->List<RepeaterSpec>)? = null,
                       private val onClose:(()->Unit)? = null,
                       private val compute:(Map<String,String>?,()->MapFrame)->MapFrame = { _,run -> run() },
                       private val useTx: (GeoPoint)->Unit) {
    private val worker = Executors.newSingleThreadExecutor()
    private var job: Future<*>? = null
    private var revision = 0
    private val dialog = Dialog(host,labTheme())
    private val dp = host.resources.displayMetrics.density
    private val map = OsmMapView(host)
    private val status = TextView(host)
    private val legend = TextView(host)
    private val credit = TextView(host)
    private val workspace = hostWorkspace(host)
    private val siteInfo = workspace.text("Se citește amplasamentul…")
    private val rfInfo = workspace.text("Completează parametrii radio.",13f,muted=true)
    private val siteMetrics=workspace.column()
    private val resultMetrics=workspace.column()
    private val rfEditor = workspace.column()
    private val roofEditor = workspace.column()
    private lateinit var rfCard:LinearLayout
    private lateinit var locationCard:LinearLayout
    private val siteName=workspace.text("",15f,bold=true)
    private val siteDetails=workspace.text("",12f,muted=true)
    private val examples=linkedSetOf<String>()
    private var calculatedExamples=emptySet<String>()
    private var calculatedThreshold:Double?=null
    private var calculatedLeftOut=emptySet<String>()
    private var calculatedHz=0L
    private var reach:Reach?=null
    private var again:((Int)->Unit)?=null
    private var advanced=resume?.getBoolean("advanced") ?: false
    private val advancedViews=mutableListOf<View>()
    private val placeInfo=workspace.text("",14f).apply { visibility=View.GONE;accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private var calculateButton:Button?=null
    private val progress=ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal).apply {
        max=100;visibility=View.GONE;progressTintList=android.content.res.ColorStateList.valueOf(workspace.palette.accent)
    }
    private val exampleInfo=workspace.text("",13f,bold=true).apply { visibility=View.GONE }
    private val resultInfo = workspace.text("Nicio simulare rulată.")
    private val cellInfo = workspace.text("Selectează RX după calcul.")
    private val colorKey = LinearLayout(host)
    private val mountSketch = ro.radioiot.propagation.ui.RoofSection(host)
    private val volume = ro.radioiot.propagation.ui.BuildingPreview(host)
    private lateinit var rotateVolume:Button
    private val layerStatus=workspace.text("Hartă de bază • offline",11f,bold=true)
    private val mapAttribution=workspace.text("Natural Earth • © OpenStreetMap contributors",10f)
    private val mapPrefs=host.getSharedPreferences("rpl_map_v1",android.content.Context.MODE_PRIVATE)
    private val backdrop=RasterBackdrop(java.io.File(host.cacheDir,"rpl_osm_tiles"),{ map.invalidate() }) { label -> layerStatus.text=label }
    private lateinit var onlineButton:Button
    private var drawRelief=false
    private var drawDtm=resume?.getBoolean("dtmOverlay",true) ?: true
    private var drawCoverage=true
    private var drawContour=true
    private var edges:List<CoverageEdge> = emptyList()
    private val contourToggle=CheckBox(host).apply {
        text="Marginea zonei acoperite";visibility=View.GONE;isChecked=true
        workspace.styleCheck(this)
        setOnCheckedChangeListener { _,checked -> drawContour=checked;map.invalidate() }
    }
    private var pickedRx:GeoPoint?=null
    private var reflected:ro.radioiot.propagation.core.Reflection.Candidate?=null
    private var reflectedDouble:ro.radioiot.propagation.core.DoubleReflection.Candidate?=null
    private var refitMap=true
    private val overlayRfPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha=170 }
    private val reliefPaint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha=100 }
    private var roof:SiteHeight.Roof? = null
    private var roofPoint:GeoPoint? = null
    private var startZoom = initialZoom.coerceIn(1f,256f)
    private val meterPaint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val profile = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private lateinit var mapProfile:LinearLayout
    private lateinit var resultProfile:LinearLayout
    private fun dockProfile() {
        if(!::mapProfile.isInitialized || !::resultProfile.isInitialized) return
        val destination=if(workspace.isWide) resultProfile else mapProfile
        for(view in listOf(cellInfo,profile)) {
            if(view.parent!==destination) {
                (view.parent as? android.view.ViewGroup)?.removeView(view)
                destination.addView(view)
            }
        }
        mapProfile.visibility=if(!workspace.isWide && pickedRx!=null) View.VISIBLE else View.GONE
        resultProfile.visibility=if(workspace.isWide) View.VISIBLE else View.GONE
    }
    private val cancel = button("Anulează calculul") { render() }
    private var both = false
    private val source = CheckBox(host)
    private val confirmedDtm=CheckBox(host)
    private val overlay = CheckBox(host)
    private var center = startAt
    private var radius = 5000
    private var step = 250
    private var frame: MapFrame? = null
    private var completed:ro.radioiot.propagation.ui.Scenario?=null
    private val savedProject=button("Salvează proiectul ITM") {
        completed?.let { projects?.invoke(it) }
    }.apply { visibility=View.GONE }
    private var cities: LocalMap? = null
    private val saved = mutableMapOf<String,String>()
    private var captureDraft: (() -> Unit)? = null
    private var discardTxHeight = false
    private var antenna = 0
    private lateinit var balconyControl: Button
    private var balcony: ro.radioiot.propagation.core.Balcony? = null
    private var pickingRx = false
    private val localInputs = mutableMapOf<String,String>()
    private var moving = true
    private var selected:RepeaterSpec?=site
    private var resumePanel:Int?=null
    private var resumeExpanded=false
    private var resumeCamera:DoubleArray?=null

    init {
        resume?.let { state ->
            val y=state.getDouble("lat",startAt.latitudeDeg);val x=state.getDouble("lon",startAt.longitudeDeg)
            if(y in -WebTileGrid.LIMIT..WebTileGrid.LIMIT && x in -180.0..180.0) center=GeoPoint(y,x)
            val r=state.getInt("radius",radius);val s=state.getInt("step",step)
            if(r in 1500..Grid.MAX_RADIUS_M && s in 100..r && r.toDouble()/s<=100) {radius=r;step=s}
            state.getBundle("draft")?.let { values -> for(key in values.keySet()) values.getString(key)?.let { saved[key]=it } }
            // Never silently reuse a confirmed roof height against a potentially different restored raster.
            if(state.getBoolean("roofWasConfirmed")) saved.remove("txAglM")
            both=state.getBoolean("both")
            state.getStringArrayList("examples")?.filterTo(examples) { it in exampleNames }
            antenna=state.getInt("antenna").coerceIn(0,Catalog.entries.count { !it.beam && it.confirmedDbi })
            source.isChecked=state.getBoolean("source") && imported!=null
            overlay.isChecked=state.getBoolean("overlay") && custom!=null
            confirmedDtm.isChecked=false
            resumePanel=state.getInt("panel").coerceIn(0,2)
            resumeExpanded=state.getBoolean("expanded")
            resumeCamera=state.getDoubleArray("camera")
        }
    }

    fun snapshot():android.os.Bundle {
        captureDraft?.invoke()
        return android.os.Bundle().apply {
            putDouble("lat",center.latitudeDeg);putDouble("lon",center.longitudeDeg)
            putInt("radius",radius);putInt("step",step)
            putStringArrayList("examples",ArrayList(examples))
            putBoolean("advanced",advanced);putBoolean("both",both);putInt("antenna",antenna)
            putBoolean("source",source.isChecked);putBoolean("overlay",overlay.isChecked)
            putBoolean("roofWasConfirmed",roof!=null);putBoolean("dtmOverlay",drawDtm)
            putInt("panel",workspace.selectedPanel);putBoolean("expanded",workspace.mapExpanded)
            map.cameraState()?.let { putDoubleArray("camera",it) }
            putBundle("draft",android.os.Bundle().apply { for((key,value) in saved) putString(key,value) })
        }
    }

    private fun button(title:String,run:()->Unit) = workspace.button(title,false,run)
    private fun row(vararg buttons:View) = workspace.row(*buttons)
    private fun currentBuildings():List<Obstacle> =
        frame?.layer?.let { SiteHeight.buildings(center,it.clutter) }.orEmpty()
    private fun updateSite() {
        val current=frame
        val station=selected?.takeIf { it.site.latitudeDeg==center.latitudeDeg && it.site.longitudeDeg==center.longitudeDeg }
        siteName.text=station?.id ?: "Loc ales pe hartă"
        siteDetails.text=String.format(Locale.ROOT,"%.5f°, %.5f° • %s",center.latitudeDeg,center.longitudeDeg,
            runCatching { ro.radioiot.propagation.core.Maidenhead.locator(center) }.getOrDefault("—"))+
            current?.height?.let { " • relief %.0f m".format(Locale.ROOT,it) }.orEmpty()+station?.let { "\n"+siteNote(it).removePrefix(it.id+"\n") }.orEmpty()
        val b=currentBuildings()
        val known=b.singleOrNull()
        val h=known?.let { a -> val base=a.base; val top=a.top; if(base!=null && top!=null && top>base) top-base else a.heightM }
        val real=roof?.takeIf { roofPoint==center && it.surfaceM==current?.height }
        mountSketch.roof=real
        volume.setBuilding(known,center,real?.buildingM ?: h,real?.mastM)
        if(::rotateVolume.isInitialized) rotateVolume.visibility=if(known!=null && (real?.buildingM ?: h)!=null) View.VISIBLE else View.GONE
        fun m(v:Double?)=v?.let { String.format(Locale.ROOT,"%.1f m",it) } ?: "necunoscut"
        siteInfo.text=when {
            b.size==1 -> "Clădire identificată • amprentă GIS"
            b.size>1 -> "Clădiri suprapuse • verifică"
            else -> "Amprentă indisponibilă la TX"
        }
        siteMetrics.removeAllViews()
        workspace.metric(siteMetrics,"Suprafață model DSM",m(current?.height))
        urbanDtm?.let { dtm ->
            workspace.metric(siteMetrics,"Teren DTM local",m(dtm.elevation(center).elevationM))
            siteMetrics.addView(workspace.text("Datum DTM: "+dtm.datum+" • referință separată de rasterul ITM.",11f,muted=true))
            dtm.tileAt(center)?.let { tile -> siteMetrics.addView(workspace.text("Zonă: "+tile.sha.take(12)+" • "+tile.source,11f,muted=true)) }
        }
        if(urbanTiles.isNotEmpty() && urbanDtm==null) siteMetrics.addView(workspace.text("DTM: alege datum-ul activ în bibliotecă.",11f,muted=true))
        workspace.metric(siteMetrics,"Teren real",m(real?.groundM ?: known?.base ?: current?.height?.takeIf { source.isChecked && confirmedDtm.isChecked }))
        workspace.metric(siteMetrics,"Clădire",m(real?.buildingM ?: h))
        workspace.metric(siteMetrics,"Suport",m(real?.mastM))
        workspace.metric(siteMetrics,"Cotă TX totală",m(real?.amslM),real!=null)
        real?.let { workspace.metric(siteMetrics,"AGL pentru ITM",m(it.modelAglM)) }
        if(b.isNotEmpty() && real==null) siteMetrics.addView(workspace.text("Pentru o înălțime exactă, completează cotele clădirii.",12f,muted=true))
        if(b.isEmpty()) siteMetrics.addView(workspace.text("Lipsa conturului nu dovedește teren liber.",12f,muted=true))
    }

    private fun updateRf() {
        rfInfo.text="Scrie frecvența și înălțimea antenei. Puterea ajută. Aplicația caută singură până unde ajunge semnalul, după relief."
    }
    private fun showResults(next:MapFrame) {
        val m=next.plot?.measurements
        colorKey.removeAllViews()
        contourToggle.visibility=if(m==null) View.GONE else View.VISIBLE
        edges=next.contours
        if(m!=null) {
            colorKey.addView(legendView(workspace,legendRows(m.unit,calculatedThreshold),
                if(m.unit=="dB") "Sub pragul receptorului" else "Sub −120 dBm"),LinearLayout.LayoutParams(-1,-2))
        }
        listOfNotNull(exampleNote(calculatedExamples),leftOut(calculatedLeftOut)).joinToString("\n").takeIf { it.isNotEmpty() }.let { note ->
            exampleInfo.text=note;exampleInfo.visibility=if(m!=null && note!=null) View.VISIBLE else View.GONE
        }
        resultMetrics.removeAllViews()
        resultInfo.text=if(m==null) "Scrie frecvența și înălțimea, apoi apasă „Calculează acoperirea”." else
            (if(both) "Ambele sensuri: ieșirea și intrarea repetorului." else "Numai ieșirea repetorului, spre receptor. Intrarea nu este calculată.")+
            if(m.unit=="dBm") "\nZona se oprește la −120 dBm, un reper pentru o stație FM obișnuită, nu o valoare măsurată." else ""
        if(m==null) return
        val cell=next.grid.stepM.toDouble()*next.grid.stepM/1e6
        val known=m.values.count { it!=null }
        val covered=m.values.indices.filter { i -> m.values[i]?.let { CoverageLevels.of(it,m.unit) }!=null }
        fun km2(n:Int)=String.format(Locale.ROOT,"%.0f km²",n*cell)
        fun whole(v:Double)=if(v<=0) "—" else (if(v>=next.grid.radiusM) "peste " else "")+Math.round(v/1000)
        workspace.metric(resultMetrics,"Bate bine până la",next.grid.usualReach(m.values,m.unit).let { if(it<=0) "sub 1 km sau deloc" else whole(it)+" km" },true)
        workspace.metric(resultMetrics,"Pe direcții, km",sectors.indices.joinToString(" • ") { sectors[it]+" "+whole(next.grid.usualReach(m.values,m.unit,it)) })
        val far=maxOf(reach?.farthestM ?: 0.0,covered.maxOfOrNull { next.grid.range(it) } ?: 0.0)
        if(far>0) workspace.metric(resultMetrics,"Locuri izolate, pe înălțimi, până la",if(far>=Grid.MAX_RADIUS_M*.97) "peste ${(Grid.MAX_RADIUS_M*.97/1000).toInt()} km" else "${Math.round(far/1000)} km")
        if(far>next.grid.radiusM) again?.let { run ->
            val full=stopFor(far)
            resultMetrics.addView(button("Arată toată zona, până la ${full/1000} km") { run(full) })
        }
        workspace.metric(resultMetrics,"Suprafață acoperită",km2(covered.size)+if(known>0) " • ${covered.size*100/known}%" else "")
        CoverageLevels.names.forEachIndexed { i,name -> workspace.metric(resultMetrics,name,km2(covered.count { CoverageLevels.of(requireNotNull(m.values[it]),m.unit)==i })) }
        if(advanced) workspace.metric(resultMetrics,"Celule cu avertismente ITM",m.flags.count { it!=0L }.toString())
        resultMetrics.addView(workspace.text("Estimare pe celule de ${next.grid.stepM} m, nu o garanție. „Bate bine” înseamnă că până acolo este acoperită cel puțin 70% din suprafață. Primul kilometru nu se calculează. "+
            "Margine albă: dincolo semnalul scade sub prag; petele mici nu au margine. Portocaliu întrerupt: acolo se termină raza sau relieful, nu semnalul.",12f,muted=true))
    }

    fun open():Dialog {
        val content=workspace.mapContent
        val panel=FrameLayout(host).apply {
            background=workspace.surface(workspace.palette.input)
            clipToOutline=true
        }
        val commands=workspace
        fun extra(label:String,run:()->Unit) { advancedViews.add(commands.addAction(label,run)) }
        extra("╱  Profil teren") { toggleProfile() }
        reliefPacks?.let { open -> extra("Date relief") { val state=snapshot();dialog.dismiss();open(state) } }
        urbanPacks?.let { open -> extra("DTM urban") { val state=snapshot();dialog.dismiss();open(state) } }
        openHf?.let { launch -> commands.addAction("HF / MUF") { dialog.dismiss(); launch() } }
        extra("Instrumente") { host.rfTools() }
        projects?.let { open -> commands.addAction("Proiecte ITM") { dialog.dismiss();open(null) } }
        extra("Formular avansat") { useTx(center); roof?.takeIf { roofPoint==center && source.isChecked && imported!=null }?.let { useHeight(it.modelAglM) }; dialog.dismiss() }
        commands.addAction("Închide") { dialog.cancel() }
        status.setTextColor(workspace.palette.text)
        status.textSize=12f
        status.setPadding(workspace.px(10),workspace.px(8),workspace.px(10),workspace.px(8))
        status.background=workspace.surface()
        status.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        content.addView(status,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=workspace.px(6) })
        onlineButton=workspace.button("Detalii OSM",true) { toggleOsm() }
        val reliefToggle=CheckBox(host).apply {
            text="Relief suprapus"; workspace.styleCheck(this)
            setOnCheckedChangeListener { _,checked -> drawRelief=checked; map.invalidate() }
        }
        val rfToggle=CheckBox(host).apply {
            text="Acoperire RF"; isChecked=true; workspace.styleCheck(this)
            setOnCheckedChangeListener { _,checked -> drawCoverage=checked; map.invalidate() }
        }
        val layerRow=workspace.row(onlineButton,reliefToggle,rfToggle)
        content.addView(layerRow,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=workspace.px(6) })
        if(urbanTiles.isNotEmpty()) {
            val dtmToggle=CheckBox(host).apply {
                text="Zone DTM offline (${urbanTiles.size})";isChecked=drawDtm;workspace.styleCheck(this)
                setOnCheckedChangeListener { _,checked -> drawDtm=checked;map.invalidate() }
            }
            content.addView(workspace.row(dtmToggle,workspace.text("Verde: datum activ • gri: alt datum. Contur ≠ date valide.",10f,muted=true)))
        }
        cancel.visibility=View.GONE
        content.addView(progress)
        content.addView(cancel)
        map.contentDescription="Hartă OpenStreetMap de amplasare a antenei, nord sus. Zoom cu două degete, mouse, plus sau minus."
        map.details={ canvas,v,z -> drawDetails(canvas,v,z) }
        map.select={ target ->
            reflected=null;reflectedDouble=null
            val current=frame
            if(current!=null) {
                val b=balcony
                if(b!=null) {
                    pickedRx=target; map.invalidate()
                    host.balconyTarget(b,center,target,current.layer)
                } else if(pickingRx) {
                    pickedRx=target; map.invalidate()
                    roof?.takeIf { roofPoint==center }?.let { localInputs["tx"]=it.amslM.toString() }
                    localScenario(host,center,target,localInputs,current.layer,urbanDtm=urbanDtm,showReflection={ candidate ->
                        reflected=candidate;reflectedDouble=null
                        status.text="Reflexie speculară • traseu geometric, nu acoperire RF.\n"+when(candidate.obstruction) {
                            ro.radioiot.propagation.core.Reflection.Obstruction.VOLUME -> "Intersecție cu volum GIS"
                            ro.radioiot.propagation.core.Reflection.Obstruction.UNKNOWN_HEIGHT -> "Obstacole fără cote"
                            else -> "Fără intersecții GIS raportate; consultă raportul DTM"
                        }
                        map.invalidate()
                    },showDoubleReflection={ candidate ->
                        reflectedDouble=candidate;reflected=null
                        status.text="Două reflexii speculare • traseu geometric, nu acoperire RF.\n"+when(candidate.obstruction) {
                            ro.radioiot.propagation.core.Reflection.Obstruction.VOLUME -> "Intersecție cu volum GIS"
                            ro.radioiot.propagation.core.Reflection.Obstruction.UNKNOWN_HEIGHT -> "Obstacole fără cote"
                            else -> "Fără intersecții GIS raportate; consultă raportul DTM"
                        }
                        map.invalidate()
                    })
                } else if(moving || current.plot?.inspect==null) {
                    selectPoint(target,false)
                } else {
                    val (x,y)=current.grid.project(target)
                    if(x in 0.0..1.0 && y in 0.0..1.0) inspect(current,x.toFloat(),y.toFloat())
                    else status.text="În afara zonei calculate. Pentru locuri mai îndepărtate: „Arată toată zona”, la Rezultate."
                }
            }
        }
        panel.addView(map,FrameLayout.LayoutParams(-1,-1))
        val mapHolder=FrameLayout(host)
        mapHolder.addView(panel,FrameLayout.LayoutParams(-1,workspace.px(320),android.view.Gravity.CENTER))
        content.addView(mapHolder,LinearLayout.LayoutParams(-1,workspace.px(320)))
        mapHolder.addOnLayoutChangeListener { v,_,_,_,_,_,_,_,_ ->
            val size=minOf(v.width,workspace.px(if(workspace.isWide) 525 else 420))
            if(size>0 && (panel.layoutParams.height!=size || panel.layoutParams.width!=v.width)) {
                panel.layoutParams=FrameLayout.LayoutParams(v.width,size,android.view.Gravity.CENTER)
                mapHolder.layoutParams=LinearLayout.LayoutParams(-1,size)
            }
        }
        layerStatus.apply {
            background=workspace.overlay(8)
            setPadding(workspace.px(10),workspace.px(5),workspace.px(10),workspace.px(5))
        }
        panel.addView(layerStatus,FrameLayout.LayoutParams(-2,-2,android.view.Gravity.TOP or android.view.Gravity.START).apply {
            setMargins(workspace.px(8),workspace.px(8),0,0)
        })
        mapAttribution.apply {
            background=workspace.overlay(5)
            maxLines=3
            maxWidth=workspace.px(280)
            setPadding(workspace.px(5),workspace.px(2),workspace.px(5),workspace.px(2))
            setOnClickListener {
                runCatching { host.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://www.openstreetmap.org/copyright"))) }
            }
        }
        panel.addView(mapAttribution,FrameLayout.LayoutParams(-2,-2,android.view.Gravity.BOTTOM or android.view.Gravity.END).apply {
            marginEnd=workspace.px(5); bottomMargin=workspace.px(5)
        })
        val navigation=workspace.column()
        fun mapTool(label:String,desc:String,action:()->Unit) {
            navigation.addView(button(label,action).apply { contentDescription=desc; textSize=18f; setPadding(0,0,0,0) },
                LinearLayout.LayoutParams(workspace.px(46),workspace.px(46)).apply { bottomMargin=workspace.px(5) })
        }
        mapTool("+","Mărește harta") { map.zoomBy(2f) }
        mapTool("−","Micșorează harta") { map.zoomBy(.5f) }
        mapTool("⌂","Resetează zoomul") { map.zoomBy(0f) }
        val expand=button("⛶") {}
        expand.contentDescription="Hartă pe tot ecranul"
        expand.setPadding(0,0,0,0)
        expand.setOnClickListener {
            val expanded=workspace.toggleMapOnly()
            expand.contentDescription=if(expanded) "Arată panourile" else "Hartă pe tot ecranul"
        }
        navigation.addView(expand,LinearLayout.LayoutParams(workspace.px(46),workspace.px(46)))
        panel.addView(navigation,FrameLayout.LayoutParams(-2,-2,android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL).apply {
            marginEnd=workspace.px(8)
        })
        placeInfo.setPadding(workspace.px(6),workspace.px(8),workspace.px(6),workspace.px(4))
        content.addView(placeInfo)
        content.addView(exampleInfo)
        content.addView(colorKey)
        content.addView(contourToggle)
        val actions=row(button("Mută repetorul") {
            reflected=null;reflectedDouble=null;map.invalidate();exitBalcony(); moving=true; pickingRx=false
            status.text="Atinge noua poziție TX; mărește până la acoperiș."
        },button("Pe bloc") { configureRoof() }.also { advancedViews.add(it) },button("Vezi un loc") {
            if(frame?.plot?.inspect==null) status.text="Rulează mai întâi o simulare ITM."
            else { reflected=null;reflectedDouble=null;map.invalidate();exitBalcony(); moving=false; pickingRx=false; status.text="Atinge o celulă pentru nivel și profil." }
        })
        content.addView(actions,LinearLayout.LayoutParams(-1,-2).apply { topMargin=workspace.px(8); bottomMargin=workspace.px(8) })
        content.addView(button("Surse și atribuiri hartă") {
            AlertDialog.Builder(host).setTitle("Surse hartă").setMessage(
                "Natural Earth (public domain) • © OpenStreetMap contributors • www.openstreetmap.org/copyright\n"+credit.text)
                .setPositiveButton("Închide",null).show()
        })
        workspace.card(workspace.controls,"Repetor").apply {
            addView(siteName);addView(siteDetails)
            val find=button("Caută localitate") { search() }
            addView(sites?.let { load -> row(button("Repetoare") { host.chooseSite(center,load()) { useSite(it) } },find) } ?: find)
            addView(row(button("Coordonate") { coordinates() },button("Locator") { host.places(center) { selectPoint(it) } }),
                LinearLayout.LayoutParams(-1,-2).apply { topMargin=workspace.px(6) })
            addView(workspace.text("Sau „Mută repetorul”, sub hartă, apoi atinge locul.",12f,muted=true))
        }
        rfCard=workspace.card(workspace.controls,"Parametri")
        rfCard.addView(rfInfo)
        rfCard.addView(rfEditor)
        locationCard=workspace.card(workspace.extras,"Amplasament și clădire")
        locationCard.addView(siteInfo)
        locationCard.addView(siteMetrics)
        locationCard.addView(volume,LinearLayout.LayoutParams(-1,workspace.px(164)))
        rotateVolume=button("Rotește vederea 3D") { volume.rotate() }.apply { visibility=View.GONE }
        locationCard.addView(rotateVolume)
        locationCard.addView(mountSketch,LinearLayout.LayoutParams(-1,(124*dp).toInt()))
        locationCard.addView(button("Înălțime pe bloc / suport") { configureRoof() })
        locationCard.addView(roofEditor)
        val layers=workspace.card(workspace.extras,"Date relief și clădiri")
        source.text="Colecția HGT importată"
        source.isEnabled=imported!=null
        overlay.text="GeoJSON importat în locul clădirilor incluse"
        overlay.isEnabled=custom!=null
        if(resume==null) overlay.isChecked=custom!=null
        for(check in listOf(source,overlay)) {
            workspace.styleCheck(check)
            layers.addView(check)
            check.setOnCheckedChangeListener { _,_ -> resetRoof(); render() }
        }
        confirmedDtm.text="Dalele HGT importate sunt DTM (teren fără clădiri), verificat"
        confirmedDtm.isEnabled=imported!=null && source.isChecked
        workspace.styleCheck(confirmedDtm)
        layers.addView(confirmedDtm)
        confirmedDtm.setOnCheckedChangeListener { _,_-> resetRoof(); render() }
        source.setOnCheckedChangeListener { _,checked ->
            confirmedDtm.isEnabled=checked && imported!=null
            resetRoof(); render()
        }
        layers.addView(button("Raportează o eroare în harta OSM") {
            runCatching { host.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://www.openstreetmap.org/fixthemap"))) }
        })
        layers.addView(workspace.text("Aceeași hartă OSM ca în APRS. Relief DSM/DTM și grila ITM sunt date locale, suprapuse pe hartă. Contururile GIS incluse acoperă centrul Constanței; importă GeoJSON cu cote verificate pentru alte zone.",12f,muted=true))
        val balconyButton=button("Balcon RX • sector și vizibilitate") {
            val current=frame ?: return@button
            if(current.plot!=null) { render(openBalcony=true); return@button }
            host.configureBalcony(balcony) { b ->
                if(b==null) exitBalcony()
                else {
                    reflected=null;reflectedDouble=null;pickingRx=false; balcony=b
                    map.invalidate()
                    status.text="Balcon RX • sector orizontal %.1f° → %.1f°\nAtinge TX. Albastru = deschidere, fără estimare RF.".format(b.start,(b.start+b.sweep)%360)
                    workspace.show(0)
                }
            }
        }
        balconyControl=balconyButton
        val tools=workspace.card(workspace.extras,"Instrumente")
        tools.addView(balconyButton)
        tools.addView(button("Profil local • punct cu punct") { toggleProfile(); workspace.show(0) })
        tools.addView(button("Calculator RF") { host.rfTools() })
        tools.addView(button("Transferă TX în formularul avansat") { useTx(center); roof?.takeIf { roofPoint==center && source.isChecked && imported!=null }?.let { useHeight(it.modelAglM) }; dialog.dismiss() })
        workspace.card(workspace.results,"Rezultate").apply { addView(resultInfo); addView(resultMetrics);addView(savedProject) }
        advancedViews.add(workspace.extras)
        workspace.card(workspace.results,"Legendă și surse ITM").also { advancedViews.add(it) }.addView(legend.apply { setTextColor(workspace.palette.text); textSize=13f })
        mapProfile=workspace.card(content,"Profil teren / legătură / LOS")
        resultProfile=workspace.card(workspace.results,"Profil teren / legătură / LOS")
        dockProfile()
        workspace.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> dockProfile() }
        profile.addView(workspace.text("După simulare, atinge o celulă pe hartă.",13f,muted=true))
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.setContentView(workspace)
        workspace.isFocusableInTouchMode=true
        workspace.requestFocus()
        dialog.setOnCancelListener { onClose?.invoke() }
        dialog.setOnDismissListener {
            revision++; worker.shutdownNow(); backdrop.close()
        }
        showAdvanced(advanced)
        dialog.show()
        setOsm(mapPrefs.getBoolean("mapOnline",false))
        updateRf()
        render()
        return dialog
    }

    /** A site from the host: its position and frequencies. The rest of the form belongs to another station, so it is cleared. */
    private fun useSite(s:RepeaterSpec) {
        captureDraft?.invoke();captureDraft=null
        clearForm();examples.clear()
        resetRoof();discardTxHeight=false
        listOf("mhz","returnMHz","txPowerW","txAglM","txGainDbi","txLossDb","uprxGainDbi","uprxLossDb","uprxSensitivityDbm","cable","cableM").forEach { saved.remove(it) }
        val start=siteState(s)
        start.getBundle("draft")?.let { d -> d.keySet().forEach { k -> d.getString(k)?.let { saved[k]=it } } }
        both=start.getBoolean("both");antenna=0;selected=s
        center=GeoPoint(s.site.latitudeDeg,s.site.longitudeDeg);refitMap=true
        updateRf();render()
    }

    private fun toggleProfile() {
        reflected=null;reflectedDouble=null;map.invalidate()
        exitBalcony(); pickingRx=!pickingRx
        status.text=if(pickingRx) "Atinge RX pentru profil local." else if(moving) "Atinge TX." else "Atinge pentru nivelul ITM."
    }
    private fun showAdvanced(open:Boolean) {
        advanced=open
        for(v in advancedViews) v.visibility=if(open) View.VISIBLE else View.GONE
        advancedForm?.let { (toggle,more) -> more.visibility=if(open) View.VISIBLE else View.GONE
            toggle.text=if(open) "Avansat ▴" else "Avansat ▾" }
    }
    private var advancedForm:Pair<Button,View>?=null
    private fun clearForm() { workspace.requestFocus();rfEditor.removeAllViews();calculateButton=null;advancedForm=null }
    /** A height derived from a roof belongs to that roof. One typed above the ground stays when the place changes. */
    private fun resetRoof() {
        if(roof!=null) { discardTxHeight=true;saved.remove("txAglM") }
        roof=null; roofPoint=null
    }
    private fun selectPoint(point:GeoPoint,recenter:Boolean=true) {
        refitMap=recenter
        if(center!=point) { resetRoof(); center=point }
        updateRf(); render()
    }

    private fun setOsm(enabled:Boolean) {
        backdrop.setOnline(enabled)
        onlineButton.text=if(enabled) "OSM online" else "Detalii OSM"
        workspace.style(onlineButton,enabled,true)
    }

    private fun toggleOsm() {
        if(backdrop.online) {
            AlertDialog.Builder(host).setTitle("OpenStreetMap")
                .setItems(arrayOf("Reîncarcă detaliile","Oprește detaliile online")) { _,i ->
                    if(i==0) backdrop.retry() else {
                        mapPrefs.edit().putBoolean("mapOnline",false).apply()
                        setOsm(false)
                    }
                }.show()
            return
        }
        AlertDialog.Builder(host).setTitle("Încarci detaliile OpenStreetMap?")
            .setMessage("La fel ca în APRS, OpenStreetMap primește cererile tile pentru zona vizibilă și adresa IP. Poziția nu este publicată. Calculul RF rămâne local. Alegerea se păstrează în acest APK.")
            .setNegativeButton("Renunță",null).setPositiveButton("Activează") { _,_->
                mapPrefs.edit().putBoolean("mapOnline",true).apply()
                setOsm(true)
            }.show()
    }

    private fun drawDetails(canvas:Canvas,v:OsmViewport,z:Int) {
        val online=backdrop.draw(canvas,v,z)>0
        val current=frame
        if(current==null) {
            if(drawDtm) drawUrbanFootprints(canvas,v,urbanTiles,urbanDtm?.datum,dp)
            return
        }
        val pen=meterPaint
        fun x(p:GeoPoint)=v.screen(p).first.toFloat()
        fun y(p:GeoPoint)=v.screen(p).second.toFloat()
        fun gridPoint(angle:Double,distance:Double):GeoPoint {
            val a=Math.toRadians(angle)
            val lat=Math.toRadians(center.latitudeDeg)
            val d=distance/Radio.radius
            val next=asin((sin(lat)*cos(d)+cos(lat)*sin(d)*cos(a)).coerceIn(-1.0,1.0))
            val delta=atan2(sin(a)*sin(d)*cos(lat),cos(d)-sin(lat)*sin(next))
            return GeoPoint(Math.toDegrees(next),Math.IEEEremainder(center.longitudeDeg+Math.toDegrees(delta),360.0))
        }
        if(drawRelief) drawGridLayer(canvas,current.reliefImage,current.grid,v,reliefPaint)
        if(drawCoverage) current.plot?.image?.let { drawGridLayer(canvas,it,current.grid,v,overlayRfPaint) }
        if(z>=9 && !online || z>=17) current.layers.forEach {
            it.drawDetail(canvas,v,center,drawRoads=!online,drawBuildings=z>=17,drawPlaces=!online && z<17)
        }
        if(drawContour) drawContours(canvas,edges,v,dp)
        if(drawDtm) drawUrbanFootprints(canvas,v,urbanTiles,urbanDtm?.datum,dp)
        // No circle for the radius: it would look like coverage.
        if(balcony!=null) {
        val ring=android.graphics.Path()
        for(i in 0..96) {
            val p=gridPoint(i*360.0/96,radius.toDouble())
            if(i==0) ring.moveTo(x(p),y(p)) else ring.lineTo(x(p),y(p))
        }
        ring.close()
        pen.style=Paint.Style.STROKE; pen.color=0x9868ddee.toInt(); pen.strokeWidth=1.5f*dp
        canvas.drawPath(ring,pen)
        }
        balcony?.let { b ->
            val sector=android.graphics.Path().apply { moveTo(x(center),y(center)) }
            for(i in 0..48) {
                val p=gridPoint(b.start+b.sweep*i/48,radius.toDouble())
                sector.lineTo(x(p),y(p))
            }
            sector.close()
            pen.style=Paint.Style.FILL; pen.color=0x5032e6ee; canvas.drawPath(sector,pen)
            pen.style=Paint.Style.STROKE; pen.color=Color.CYAN; pen.strokeWidth=2*dp; canvas.drawPath(sector,pen)
        }
        pickedRx?.let { rx ->
            pen.style=Paint.Style.STROKE; pen.color=0xff071525.toInt(); pen.strokeWidth=6*dp
            canvas.drawLine(x(center),y(center),x(rx),y(rx),pen)
            pen.color=0xff00c8ff.toInt(); pen.strokeWidth=2.5f*dp
            canvas.drawLine(x(center),y(center),x(rx),y(rx),pen)
            pen.style=Paint.Style.FILL; canvas.drawCircle(x(rx),y(rx),5*dp,pen)
            pen.color=Color.WHITE; pen.textSize=12*dp; canvas.drawText("RX",x(rx)+8*dp,y(rx)-8*dp,pen)
        }
        reflected?.let { ray ->
            val rx=pickedRx
            if(rx!=null) {
                val p=ray.bounce
                pen.style=Paint.Style.STROKE;pen.strokeWidth=5*dp;pen.color=0xff071525.toInt()
                canvas.drawLine(x(center),y(center),x(p),y(p),pen)
                canvas.drawLine(x(p),y(p),x(rx),y(rx),pen)
                pen.color=0xffffbd59.toInt();pen.strokeWidth=2.5f*dp
                pen.pathEffect=android.graphics.DashPathEffect(floatArrayOf(8*dp,4*dp),0f)
                canvas.drawLine(x(center),y(center),x(p),y(p),pen)
                canvas.drawLine(x(p),y(p),x(rx),y(rx),pen)
                pen.pathEffect=null
                pen.strokeWidth=4*dp
                canvas.drawLine(x(ray.a),y(ray.a),x(ray.b),y(ray.b),pen)
                pen.style=Paint.Style.FILL
                canvas.drawCircle(x(p),y(p),5*dp,pen)
                pen.textSize=12*dp
                canvas.drawText("Reflexie",x(p)+8*dp,y(p)-8*dp,pen)
            }
        }
        reflectedDouble?.let { ray ->
            val rx=pickedRx
            if(rx!=null) {
                val points=listOf(center,ray.bounce1,ray.bounce2,rx)
                pen.style=Paint.Style.STROKE;pen.strokeWidth=5*dp;pen.color=0xff071525.toInt()
                for(i in 0..2)canvas.drawLine(x(points[i]),y(points[i]),x(points[i+1]),y(points[i+1]),pen)
                pen.color=0xffffbd59.toInt();pen.strokeWidth=2.5f*dp
                pen.pathEffect=android.graphics.DashPathEffect(floatArrayOf(8*dp,4*dp),0f)
                for(i in 0..2)canvas.drawLine(x(points[i]),y(points[i]),x(points[i+1]),y(points[i+1]),pen)
                pen.pathEffect=null;pen.strokeWidth=4*dp
                for(facade in listOf(ray.facade1,ray.facade2))canvas.drawLine(x(facade.a),y(facade.a),x(facade.b),y(facade.b),pen)
                pen.style=Paint.Style.FILL;pen.textSize=12*dp
                for((i,p) in listOf(ray.bounce1,ray.bounce2).withIndex()) {
                    canvas.drawCircle(x(p),y(p),5*dp,pen)
                    canvas.drawText("R${i+1}",x(p)+8*dp,y(p)-8*dp,pen)
                }
            }
        }
        // TX pin tip is the exact geographic coordinate; the GIS footprint remains visible at building zoom.
        val tx=x(center); val ty=y(center)
        val pin=android.graphics.Path().apply {
            moveTo(tx,ty); lineTo(tx-9*dp,ty-13*dp)
            cubicTo(tx-22*dp,ty-38*dp,tx+22*dp,ty-38*dp,tx+9*dp,ty-13*dp); close()
        }
        pen.style=Paint.Style.FILL; pen.color=0xffe33c51.toInt(); canvas.drawPath(pin,pen)
        pen.style=Paint.Style.STROKE; pen.strokeWidth=2*dp; pen.color=Color.WHITE; canvas.drawPath(pin,pen)
        pen.style=Paint.Style.FILL; pen.textSize=10*dp; canvas.drawText("TX",tx-7*dp,ty-18*dp,pen)
        canvas.drawCircle(tx,ty,2*dp,pen)
        val span=2*PI*Radio.radius*cos(Math.toRadians(v.point(v.width/2.0,v.height/2.0).latitudeDeg))*v.width/v.world
        if(span<=0) return
        val desired=span*.22
        val magnitude=10.0.pow(floor(log10(desired)))
        val length=listOf(1.0,2.0,5.0).map { it*magnitude }.lastOrNull { it<=desired } ?: magnitude/2
        val px=(length/span*v.width).toFloat()
        val left=12*dp; val bottom=v.height-34*dp
        pen.style=Paint.Style.FILL; pen.color=0xdd071525.toInt()
        canvas.drawRect(left-5*dp,bottom-22*dp,left+px+5*dp,bottom+5*dp,pen)
        pen.color=Color.WHITE; pen.strokeWidth=2*dp; pen.textSize=11*dp
        canvas.drawLine(left,bottom,left+px,bottom,pen); canvas.drawLine(left,bottom-5*dp,left,bottom,pen); canvas.drawLine(left+px,bottom-5*dp,left+px,bottom,pen)
        canvas.drawText(if(length>=1000) "${length/1000} km" else "${length.toInt()} m",left,bottom-8*dp,pen)
    }

    private fun configureRoof() {
        val current=frame ?: run { status.text="Așteaptă încărcarea hărții."; return }
        val surface=current.height ?: run { status.text="Cota suprafeței lipsește. Importă relief."; return }
        val building=currentBuildings().singleOrNull()
        showAdvanced(true)
        roofEditor.removeAllViews()
        val form=roofEditor
        fun note(s:String) { form.addView(workspace.text(s,12f,muted=true)) }
        val existing=roof?.takeIf { roofPoint==center }
        val base=building?.base
        val top=building?.top
        val inferred=if(base!=null && top!=null && top>base) top-base else building?.heightM
        note(if(building!=null) "Amprentă GIS identificată. Cotele din fișier trebuie verificate." else "Amprentă lipsă/ambiguă. Poți introduce manual măsurătorile.")
        note("Suprafața rasterului: %.1f m. DSM poate include deja acoperișul; nu este DTM.".format(surface))
        urbanDtm?.let { dtm ->
            val g=dtm.elevation(center).elevationM
            note("Teren DTM local: "+(g?.let { "%.2f m".format(it) } ?: "lipsă date")+
                " • "+dtm.datum+". Nu transferăm automat între datumuri. Convertește/confirmă cota în referința rasterului ITM înainte de introducere.")
        }
        val ground=input("Cotă teren real (m)",(existing?.groundM ?: base ?: surface.takeIf { source.isChecked && confirmedDtm.isChecked })?.toString().orEmpty())
        val height=input("Înălțime clădire (m)",(existing?.buildingM ?: inferred)?.toString().orEmpty())
        val mast=input("Suport / antenă deasupra acoperișului (m)",existing?.mastM?.toString().orEmpty())
        for((label,field) in listOf("Cotă teren real" to ground,"Înălțime clădire" to height,"Înălțime suport antenă" to mast)) {
            form.addView(workspace.sectionLabel(label)); form.addView(field)
        }
        val confirm=CheckBox(host).apply { text="Confirm cotele în aceeași referință verticală ca rasterul"; isChecked=false }
        workspace.styleCheck(confirm)
        form.addView(confirm)
        val total=workspace.text("Cotă totală TX • —",18f,bold=true)
        form.addView(total)
        fun n(e:EditText)=e.text.toString().trim().replace(',','.').toDouble()
        fun preview() {
            val value=runCatching { SiteHeight.Roof(n(ground),n(height),n(mast),surface) }.getOrNull()
            total.text=if(value==null) "Cotă totală TX • —" else
                String.format(Locale.ROOT,"Cotă TX %.1f m • ITM %.1f m",value.amslM,value.modelAglM)
        }
        val watcher=object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) { preview() }
            override fun afterTextChanged(s:android.text.Editable?) {}
        }
        listOf(ground,height,mast).forEach { it.addTextChangedListener(watcher) }
        preview()
        val message=workspace.text("",12f,muted=true)
        form.addView(message)
        val apply=workspace.primary("Aplică înălțimile") {}
        form.addView(workspace.row(workspace.button("Renunță") { roofEditor.removeAllViews() },apply))
        workspace.reveal(locationCard)
        apply.setOnClickListener {
            try {
                require(confirm.isChecked)
                val r=SiteHeight.Roof(n(ground),n(height),n(mast),surface)
                require(r.usableByItm)
                captureDraft?.invoke(); captureDraft=null
                roof=r; roofPoint=center; discardTxHeight=false; saved["txAglM"]=r.modelAglM.toString()
                roofEditor.removeAllViews(); clearForm()
                updateRf(); updateSite()
                render()
            } catch(_:IllegalArgumentException) {
                message.text="Confirmă datum-ul și cotele; înălțimea față de raster trebuie să fie 0,5–3000 m."
            }
        }
    }

    private fun inspect(current:MapFrame,x:Float,y:Float) {
        val token = ++revision
        job?.cancel(true)
        profile.removeAllViews()
        status.text = "Se citește traseul…"
        val hz=calculatedHz;val threshold=calculatedThreshold
        cellInfo.text=current.plot?.inspect?.invoke(x,y) ?: "Celulă indisponibilă"
        val point = current.plot?.cellPoint?.invoke(x,y) ?: return
        pickedRx=point; map.invalidate(); dockProfile()
        val calculate = current.profiles ?: return
        job = worker.submit {
            val place=runCatching { placeText(current,point,hz,threshold) }.getOrNull()
            host.runOnUiThread { if(revision==token && dialog.isShowing) {
                placeInfo.text=place;placeInfo.visibility=if(place==null) View.GONE else View.VISIBLE
                status.text=place?.lines()?.take(2)?.joinToString("\n") ?: current.plot?.inspect?.invoke(x,y)
            } }
            val plots = runCatching { calculate(point) }.getOrNull()
            host.runOnUiThread {
                if (revision!=token || !dialog.isShowing) return@runOnUiThread
                if (plots==null) profile.addView(TextView(host).apply { text="Profil indisponibil" })
                plots?.forEachIndexed { index,plot ->
                    profile.addView(TextView(host).apply {
                        text = if(index==0) "Ieșire • TX → RX" else "Intrare • utilizator → repetor"
                        setTextColor(workspace.palette.accent)
                    })
                    plot.image?.let { bitmap ->
                        profile.addView(ImageView(host).apply {
                            adjustViewBounds = true
                            contentDescription = "Profil teren și Fresnel"
                            setImageBitmap(bitmap)
                        },LinearLayout.LayoutParams(-1,-2))
                    }
                    profile.addView(TextView(host).apply { text=plot.text })
                }
            }
        }
    }

    private fun exitBalcony() {
        if (balcony==null) return
        balcony = null
        pickedRx=null; map.invalidate()
        status.text = "Atinge harta pentru amplasare TX"
    }

    private fun render(link: Map<String,String>?=null, params: Map<String,String> = emptyMap(), openBalcony:Boolean=false,auto:Boolean=false) {
        placeInfo.visibility=View.GONE
        pickingRx = false
        balcony = null
        localInputs.clear()
        val token = ++revision
        job?.cancel(true)
        val point = center
        val confirmedRoof=roof?.takeIf { roofPoint==point && it.surfaceM==frame?.height }
        val relief = if (source.isChecked) imported else null
        val extra = if (overlay.isChecked) custom else null
        val r = radius
        val spacing = step
        frame = null
        completed=null;savedProject.visibility=View.GONE
        edges=emptyList();contourToggle.visibility=View.GONE
        reflected=null;reflectedDouble=null; pickedRx=null; dockProfile()
        map.setGrid(Grid(point,r,spacing),refitMap,startZoom)
        resumeCamera?.let { map.restoreCamera(it) }; resumeCamera=null
        refitMap=false; startZoom=1f
        // The form stays on the page while the map is read; it is rebuilt when the result arrives.
        captureDraft?.invoke()
        if(discardTxHeight) { saved.remove("txAglM");captureDraft=null;clearForm();discardTxHeight=false }
        roofEditor.removeAllViews()
        calculateButton?.isEnabled=false
        if(link==null) { calculatedLeftOut=emptySet();reach=null;again=null;calculatedExamples=emptySet();calculatedThreshold=null }
        exampleInfo.visibility=View.GONE
        progress.progress=0;progress.visibility=if(link!=null) View.VISIBLE else View.GONE
        siteInfo.text="Se citește amplasamentul…"; siteMetrics.removeAllViews(); resultMetrics.removeAllViews()
        volume.setBuilding(null,center,null,null); mountSketch.roof=null
        map.invalidate()
        cellInfo.text="Selectează RX după calcul."; colorKey.removeAllViews()
        profile.removeAllViews()
        profile.addView(workspace.text("Selectează RX după calcul pentru profilul real.",13f,muted=true))
        cancel.visibility = if (link!=null) View.VISIBLE else View.GONE
        status.text = if (link==null) "Se încarcă harta…" else "Se calculează acoperirea…"
        legend.text = ""
        resultInfo.text = if(link==null) "Nicio simulare rulată." else "Calcul ITM în curs…"
        if(link!=null) workspace.show(0)
        val note=listOfNotNull(exampleNote(calculatedExamples),leftOut(calculatedLeftOut)).joinToString("\n").ifEmpty { null }
        job = worker.submit {
            try {
                if (cities==null) cities = host.assets.open("romania-urban.geojson").use { LocalMap.read(it) }
                fun show(done:Int,what:String) { host.runOnUiThread { if (revision==token) {
                    progress.progress=done;status.text="$what $done%";calculateButton?.text="$what $done%"
                } } }
                var found:Reach?=null
                var used=params
                val next = compute(link) {
                    if(auto && link!=null) {
                        val end=findReach(host.assets,point,relief,link,params) { n,total -> if(total>0) show(n*25/total,"Caut până unde ajunge…") }
                        found=end
                        used=params+mapOf("radius" to end.radiusM.toString(),"step" to stepFor(end.radiusM).toString())
                    }
                    val start=if(auto) 25 else 0
                    plannerMap(host.assets,point,if(auto) used.getValue("radius").toInt() else r,if(auto) used.getValue("step").toInt() else spacing,relief,extra,link,used) { n,total ->
                        if(total>0) show(start+n*(100-start)/total,"Se calculează…")
                    }
                }
                val scenario=if(link!=null && next.plot!=null) plannerProject(link,used,next.plot,confirmedRoof,note) else null
                host.runOnUiThread {
                    if (revision==token && dialog.isShowing) {
                        cancel.visibility = View.GONE;progress.visibility=View.GONE
                        frame = next;reach=found
                        if(auto) { radius=next.grid.radiusM;step=next.grid.stepM;map.setGrid(next.grid,true,1f) }
                        completed=scenario
                        savedProject.visibility=if(scenario!=null && projects!=null) View.VISIBLE else View.GONE
                        moving = next.plot?.image==null
                        map.invalidate()
                        if(roof?.surfaceM!=null && roof?.surfaceM!=next.height) resetRoof()
                        updateSite(); updateRf(); showResults(next)
                        captureDraft?.invoke();captureDraft=null
                        clearForm();configure(reveal=false)
                        resumePanel?.let { panel ->
                            workspace.show(panel)
                            if(resumeExpanded && panel==0) workspace.toggleMapOnly()
                        }
                        resumePanel=null;resumeExpanded=false
                        if(currentBuildings().isNotEmpty() && roof==null && link==null)
                            resultInfo.text="Repetorul este pe o clădire. Scrie înălțimea antenei peste suprafața reliefului (%.0f m), care poate cuprinde deja clădirea.".format(next.height ?: 0.0)
                        val h = next.height?.let { " • suprafață %.1f m".format(it) }.orEmpty()
                        status.text = String.format(Locale.ROOT,"%.5f°, %.5f°%s\n%s",point.latitudeDeg,point.longitudeDeg,h,
                            if (moving) "Atinge harta ca să muți repetorul" else "Atinge harta ca să vezi nivelul într-un loc")
                        if(currentBuildings().isNotEmpty()) status.append("\nClădire identificată"+ (roof?.let { " • cotă antenă %.1f m".format(it.amslM) }.orEmpty()))
                        legend.text = next.info
                        credit.text = next.credit
                        if (openBalcony) balconyControl.performClick()
                    }
                }
            } catch (e: Throwable) {
                // A missing native library or exhausted memory is an Error: left uncaught it would end inside the Future
                // and the screen would claim to calculate for ever.
                val why=calculationFailure(e)
                host.runOnUiThread {
                    if (revision==token) {
                        cancel.visibility=View.GONE;progress.visibility=View.GONE
                        if (link!=null) render()
                        status.text = why
                        if (link!=null) Toast.makeText(host,why,Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun search() {
        val items = (custom?.search("").orEmpty()+cities?.search("").orEmpty()).distinct()
        val field = AutoCompleteTextView(host).apply {
            hint = "Scrie numele localității"
            threshold = 1
        }
        val choices = items.associate { (p,n) -> "$n • ${p.latitudeDeg}, ${p.longitudeDeg}" to p }
        field.setAdapter(ArrayAdapter(host,android.R.layout.simple_dropdown_item_1line,choices.keys.toList()))
        val box = AlertDialog.Builder(host).setTitle("Centru hartă").setView(field)
            .setNegativeButton("Renunță",null).show()
        field.setOnItemClickListener { parent,_,i,_ ->
            box.dismiss()
            selectPoint(choices.getValue(parent.getItemAtPosition(i).toString()))
        }
    }

    private fun input(label: String, value: String) = EditText(host).apply {
        hint = label
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        setText(value)
        workspace.styleInput(this)
    }

    private fun coordinates() {
        val lat = input("Latitudine",center.latitudeDeg.toString())
        val lon = input("Longitudine",center.longitudeDeg.toString())
        val form = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            addView(lat)
            addView(lon)
        }
        AlertDialog.Builder(host).setTitle("TX • latitudine și longitudine în grade").setView(form)
            .setNegativeButton("Renunță",null).setPositiveButton("Centrează") { _,_ ->
                val y = lat.text.toString().replace(',','.').toDoubleOrNull()
                val x = lon.text.toString().replace(',','.').toDoubleOrNull()
                if (y!=null && x!=null && y in -WebTileGrid.LIMIT..WebTileGrid.LIMIT && x in -180.0..180.0) {
                    selectPoint(GeoPoint(y,x))
                } else Toast.makeText(host,"Coordonate invalide",Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun configure(reveal:Boolean=true) {
        if(frame==null) { status.text="Așteaptă încărcarea hărții."; return }
        if(rfEditor.childCount>0) {
            if(reveal) workspace.reveal(rfCard)
            return
        }
        val form = rfEditor
        val fields = linkedMapOf<String,EditText>()
        var filling=false
        val message=workspace.text("",13f,bold=true).apply { accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE;visibility=View.GONE }
        val exampleTag=workspace.text("",12f,bold=true)
        fun tag() { val note=exampleNote(examples);exampleTag.text=note;exampleTag.visibility=if(note==null) View.GONE else View.VISIBLE }
        fun field(key: String,title: String,initial: String="",parent: LinearLayout=form,label:String=title) {
            parent.addView(workspace.sectionLabel(label))
            fields[key] = input(title,saved[key] ?: initial).also { box ->
                parent.addView(box)
                box.tag=key;box.contentDescription=title
                if(label!=title) box.hint=when(key) { "txPowerW" -> "opțional";"txAglM","mhz" -> "completează";else -> "necunoscut" }
                box.addTextChangedListener(object:android.text.TextWatcher {
                    override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
                    override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
                    override fun afterTextChanged(s:android.text.Editable?) {
                        box.error=null;message.visibility=View.GONE
                        if(!filling && examples.remove(key)) tag()
                    }
                })
            }
        }
        fun slider(key:String,name:String,stops:List<Double>)=fields.getValue(key).let { box ->
            stopSlider(workspace,name,stops,box.decimal()) { box.setText(plain(it)) }.also { bar ->
                box.addTextChangedListener(object:android.text.TextWatcher {
                    override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
                    override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
                    override fun afterTextChanged(s:android.text.Editable?) { box.decimal()?.let { v -> bar.progress=nearestStop(stops,v) } }
                })
            }
        }
        fun chips(vararg items:Pair<String,()->Unit>):View=workspace.row(*items.map { (name,run) ->
            workspace.button(name) { run() }.apply { workspace.style(this,false,true) } }.toTypedArray())
        val more=workspace.column()
        fun pair(a:LinearLayout,b:LinearLayout,parent:LinearLayout=more)=parent.addView(workspace.row(a,b))
        var radiusSlider:SeekBar?=null
        var radiusLabel:TextView?=null
        fun chooseRadius(km:Double) {
            val r=(km*1000).roundToInt()
            fields["radius"]?.setText(r.toString());fields["step"]?.setText(stepFor(r).toString())
        }
        val models = Catalog.entries.filter { !it.beam && it.confirmedDbi }
        val type = Spinner(host).apply {
            workspace.styleSpinner(this,listOf("Câștig scris manual")+models.map { "Diamond "+it.label })
            setSelection(antenna)
        }
        val verifiedRoof=roof?.takeIf { roofPoint==center && it.surfaceM==frame?.height }
        fun use(e:Example) {
            filling=true
            for((key,value) in e.values) {
                if(key=="txAglM" && verifiedRoof!=null) continue
                if(key=="txGainDbi") type.setSelection(0)
                fields.getValue(key).setText(value);examples.add(key)
            }
            filling=false;tag()
        }

        field("mhz","Frecvență • MHz (20–2000)")
        form.addView(chips(*bandChips.map { (name,mhz) -> name to { fields.getValue("mhz").setText(mhz) } }.toTypedArray()),
            LinearLayout.LayoutParams(-1,-2).apply { topMargin=workspace.px(6) })

        val power=workspace.column();val height=workspace.column()
        field("txPowerW","Putere TX • W",parent=power,label="Putere • W")
        power.addView(slider("txPowerW","Putere",powerStops))
        field("txAglM","Înălțime TX deasupra suprafeței modelului • m",parent=height,label="Înălțime antenă • m")
        if(verifiedRoof!=null) {
            fields.getValue("txAglM").setText(verifiedRoof.modelAglM.toString())
            fields.getValue("txAglM").isEnabled=false
            height.addView(workspace.text("Calculată de pe acoperiș.",12f,muted=true))
        } else height.addView(slider("txAglM","Înălțime antenă",heightStops))
        pair(power,height,form)
        form.addView(message)
        fun complain(text:String) { message.text=text;message.visibility=View.VISIBLE }
        val calculate=workspace.primary("Calculează acoperirea") {}
        calculateButton=calculate
        form.addView(calculate,LinearLayout.LayoutParams(-1,workspace.px(54)).apply { topMargin=workspace.px(8) })
        val moreToggle=workspace.button("") { showAdvanced(!advanced) }
        form.addView(moreToggle,LinearLayout.LayoutParams(-1,-2).apply { topMargin=workspace.px(8) })
        form.addView(more)
        advancedForm=moreToggle to more
        more.addView(workspace.text("Completează doar ce știi. Câmpurile goale nu intră în calcul.",12f,muted=true))
        more.addView(workspace.sectionLabel("Exemple, nu datele repetorului"))
        for(two in txExamples.chunked(2)) more.addView(chips(*two.map { e -> "${e.name}\n${e.note}" to { use(e) } }.toTypedArray()),
            LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=workspace.px(6) })
        more.addView(exampleTag);tag()
        val gain=workspace.column();val loss=workspace.column()
        field("txGainDbi","Câștig TX manual • dBi",parent=gain,label="Câștig antenă • dBi")
        field("txLossDb","Pierdere cablu TX • dB","",loss,"Pierdere cablu • dB")
        pair(gain,loss)
        val cables=ro.radioiot.propagation.core.CableLoss.entries
        val cable=Spinner(host).apply {
            workspace.styleSpinner(this,listOf("Pierdere scrisă manual")+cables.map { it.label })
            contentDescription="Cablu";setSelection((saved["cable"]?.toIntOrNull() ?: 0).coerceIn(0,cables.size))
        }
        val metres=input("Lungime • m",saved["cableM"].orEmpty())
        val cableNote=workspace.text("",12f,muted=true)
        fun updateCable() {
            val c=cables.getOrNull(cable.selectedItemPosition-1)
            saved["cable"]=cable.selectedItemPosition.toString();saved["cableM"]=metres.text.toString().trim()
            metres.visibility=if(c==null) View.GONE else View.VISIBLE
            fields.getValue("txLossDb").isEnabled=c==null
            if(c==null) { cableNote.visibility=View.GONE;return }
            val mhz=fields.getValue("mhz").decimal();val long=metres.decimal()?.takeIf { it in 0.0..1000.0 }
            val db=if(mhz!=null && mhz in 20.0..2000.0 && long!=null) c.lossDb((mhz*1e6).toLong(),long) else null
            cableNote.visibility=View.VISIBLE
            fields.getValue("txLossDb").setText(db?.let { String.format(Locale.ROOT,"%.2f",it) }.orEmpty())
            cableNote.text=when {
                mhz==null || long==null -> "Completează frecvența și lungimea."
                db==null -> "Producătorul nu dă pierderea la această frecvență. Scrie-o manual."
                else -> "Date: ${c.source}. Conectorii se adaugă separat."
            }
        }
        more.addView(workspace.row(cable,metres),LinearLayout.LayoutParams(-1,-2).apply { topMargin=workspace.px(6) })
        more.addView(cableNote)
        val cableWatch=object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
            override fun afterTextChanged(s:android.text.Editable?) { updateCable() }
        }
        metres.addTextChangedListener(cableWatch);fields.getValue("mhz").addTextChangedListener(cableWatch)
        cable.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent:AdapterView<*>,view:View?,position:Int,id:Long) { updateCable() }
            override fun onNothingSelected(parent:AdapterView<*>) {}
        }
        updateCable()

        more.addView(workspace.sectionLabel("Cine recepționează • exemple"))
        more.addView(chips(*rxExamples.map { e -> "${e.name}\n${e.note}" to { use(e) } }.toTypedArray()))
        val rxHeight=workspace.column();val rxGain=workspace.column()
        field("rxAglM","Înălțime RX • m",parent=rxHeight,label="Înălțime receptor • m")
        field("rxGainDbi","Câștig RX • dBi",parent=rxGain,label="Câștig receptor • dBi")
        pair(rxHeight,rxGain)
        field("rxSensitivityDbm","Sensibilitate RX • dBm (opțional pentru ieșire)",label="Sensibilitate receptor • dBm, dă pragul zonei",parent=more)

        radiusLabel=workspace.sectionLabel("").also { more.addView(it) }
        radiusSlider=stopSlider(workspace,"Raza calculului",radiusStops,saved["radius"]?.toDoubleOrNull()?.div(1000)) { chooseRadius(it) }
        more.addView(radiusSlider)
        more.addView(button("Rază automată, până unde ajunge semnalul") { fields["radius"]?.setText("");fields["step"]?.setText("") })

        val twoWay = CheckBox(host).apply { text = "Calculează și intrarea repetorului (ambele sensuri)"; isChecked = both }
        workspace.styleCheck(twoWay)
        more.addView(twoWay)
        val back=workspace.column();more.addView(back)
        back.addView(workspace.text("Pentru fiecare loc rămâne marja cea mai mică dintre cele două sensuri. Completează și sensibilitatea receptorului.",12f,muted=true))
        field("returnMHz","Intrare repetor • MHz",parent=back)
        field("uptxPowerW","Putere utilizator • W",parent=back)
        field("uptxGainDbi","Câștig TX utilizator • dBi",parent=back)
        field("uptxLossDb","Pierdere cablu utilizator • dB","0",back)
        field("uprxGainDbi","Câștig RX repetor • dBi",parent=back)
        field("uprxLossDb","Pierdere cablu repetor • dB","0",back)
        field("uprxSensitivityDbm","Sensibilitate RX repetor • dBm",parent=back)
        field("upadditionalLossDb","Alte pierderi intrare • dB","0",back)
        field("upfadeMarginDb","Rezervă intrare • dB","0",back)
        fun visibility() { back.visibility=if(twoWay.isChecked) View.VISIBLE else View.GONE }
        twoWay.setOnCheckedChangeListener { _,_-> visibility() }
        visibility()

        more.addView(workspace.sectionLabel("Model de antenă"))
        more.addView(type)
        type.onItemSelectedListener = object: AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>,view: View?,position: Int,id: Long) {
                fields.getValue("txGainDbi").isEnabled = position==0
            }
            override fun onNothingSelected(parent: AdapterView<*>) {}
        }
        field("rxLossDb","Pierdere cablu RX • dB","0",more)
        field("additionalLossDb","Pierderi suplimentare • dB","0",more)
        field("fadeMarginDb","Rezervă • dB","0",more)
        field("radius","Rază • m (1500–150000), gol = automată","",more)
        field("step","Pas • m (minimum 100 și raza/100), gol = automat","",more)
        field("eps","Permitivitate relativă","15",more)
        field("sigma","Conductivitate • S/m","0.008",more)
        field("n","Refractivitate","301",more)
        field("pol","Polarizare 0 orizontală / 1 verticală","1",more)
        field("climate","Climat ITM 1–7 • 5 temperat continental","5",more)
        more.addView(workspace.text("Variabilitate 12 • timp, locație și situație 50%. Primul kilometru nu se calculează. Pentru diagrame direcționale folosește formularul avansat.",12f,muted=true))
        fun radiusText() {
            val r=fields.getValue("radius").decimal();val s=fields.getValue("step").decimal()
            radiusLabel.text="Raza calculului • "+if(r!=null && s!=null) "${plain(r/1000)} km, celule de ${plain(s)} m" else if(r!=null) "${plain(r/1000)} km" else "automată"
        }
        val radiusWatch=object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
            override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
            override fun afterTextChanged(s:android.text.Editable?) {
                radiusText()
                fields.getValue("radius").decimal()?.let { m -> radiusSlider.progress=nearestStop(radiusStops,m/1000) }
            }
        }
        for(key in listOf("radius","step")) fields.getValue(key).addTextChangedListener(radiusWatch)
        radiusText()
        host.setupSlots(more,fields,type,twoWay,models.map { it.id },workspace)
        captureDraft = {
            fields.forEach { (key,field) -> saved[key]=field.text.toString().trim() }
            verifiedRoof?.let { saved["txAglM"]=it.modelAglM.toString() }
            antenna=type.selectedItemPosition
            both=twoWay.isChecked
        }
        showAdvanced(advanced)
        if(reveal) workspace.reveal(rfCard)
        calculate.setOnClickListener {
            try {
                val raw = fields.mapValues { it.value.text.toString().trim().replace(',','.') }
                val data = raw.toMutableMap()
                if(verifiedRoof!=null) data["txAglM"]=verifiedRoof.modelAglM.toString()
                val needed=linkedMapOf("mhz" to "frecvența","txAglM" to "înălțimea antenei")
                if(twoWay.isChecked) needed.putAll(mapOf("rxSensitivityDbm" to "sensibilitatea receptorului","returnMHz" to "frecvența de intrare","uptxPowerW" to "puterea utilizatorului",
                    "uptxGainDbi" to "câștigul utilizatorului","uprxGainDbi" to "câștigul RX al repetorului","uprxSensitivityDbm" to "sensibilitatea repetorului"))
                val absent=defaults.keys.filter { raw[it].isNullOrBlank() && !(it=="txGainDbi" && type.selectedItemPosition>0) }.toSet()
                for(key in defaults.keys) if(raw[key].isNullOrBlank()) data[key]=defaults.getValue(key)
                for(key in listOf("rxLossDb","additionalLossDb","fadeMarginDb","uptxLossDb","uprxLossDb","upadditionalLossDb","upfadeMarginDb"))
                    if(raw[key].isNullOrBlank()) data[key]="0"
                val auto=raw["radius"].isNullOrBlank()
                if(auto) data["radius"]=Grid.MAX_RADIUS_M.toString()
                if(auto || raw["step"].isNullOrBlank()) data["step"]=stepFor(data.getValue("radius").toInt()).toString()
                val blank=needed.filterKeys { data[it].isNullOrBlank() }
                if(blank.isNotEmpty()) {
                    blank.keys.forEach { fields.getValue(it).error="Completează" }
                    if(blank.keys.any { it!="mhz" && it!="txAglM" }) showAdvanced(true)
                    complain("Completează: "+blank.values.joinToString(", ")+".")
                    return@setOnClickListener
                }
                val model = models.getOrNull(type.selectedItemPosition-1)
                fun number(k: String) = data.getValue(k).toDouble().also { require(it.isFinite()) }
                fun integer(k: String) = data.getValue(k).toInt()
                val hz = data.getValue("mhz").toBigDecimal().movePointRight(6).longValueExact()
                require(hz in 20000000L..2000000000L && number("txPowerW")>0)
                require(number("txAglM") in .5..3000.0 && number("rxAglM") in .5..3000.0)
                require(number("txLossDb")>=0 && number("rxLossDb")>=0)
                require(integer("pol") in 0..1 && integer("climate") in 1..7)
                require(number("eps")>1 && number("sigma")>0 && number("n") in 250.0..400.0)
                val r = integer("radius")
                val s = integer("step")
                require(r in 1500..Grid.MAX_RADIUS_M && s in 100..r && r.toDouble()/s<=100)
                if (model!=null && !model.matches(hz)) {
                    Toast.makeText(host,"Frecvența nu corespunde benzii antenei.",Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                val gain = model?.gainDbi(hz) ?: number("txGainDbi")
                number("rxGainDbi")
                if (twoWay.isChecked || data.getValue("rxSensitivityDbm").isNotBlank()) number("rxSensitivityDbm")
                require(number("additionalLossDb")>=0 && number("fadeMarginDb")>=0)
                val link = data+mapOf("txLat" to center.latitudeDeg.toString(),"txLon" to center.longitudeDeg.toString(),
                    "frequencyHz" to hz.toString(),"txGainDbi" to gain.toString())
                val params = (data+mapOf("time" to "50","location" to "50","situation" to "50",
                    "mode" to "12","direction" to "down")).toMutableMap()
                if (model!=null) params["downTxCatalog"] = model.id.toString()
                if (twoWay.isChecked) {
                    val upHz = data.getValue("returnMHz").toBigDecimal().movePointRight(6).longValueExact()
                    require(upHz in 20000000L..2000000000L && number("uptxPowerW")>0)
                    for (k in listOf("uptxLossDb","uprxLossDb","upadditionalLossDb","upfadeMarginDb")) require(number(k)>=0)
                    for (k in listOf("uptxGainDbi","uprxGainDbi","uprxSensitivityDbm")) number(k)
                    params.putAll(mapOf("upfrequencyHz" to upHz.toString(),"uptxAglM" to data.getValue("rxAglM"),
                        "uprxAglM" to data.getValue("txAglM"),"uppol" to data.getValue("pol"),"direction" to "both"))
                }
                both = twoWay.isChecked
                saved.putAll(raw)
                calculatedLeftOut=absent;calculatedHz=hz
                antenna = type.selectedItemPosition
                message.visibility=View.GONE
                refitMap=true
                calculatedExamples=examples.filterTo(linkedSetOf()) { model==null || it!="txGainDbi" }
                calculatedThreshold=if(twoWay.isChecked) null else data.getValue("rxSensitivityDbm").toDoubleOrNull()?.plus(number("fadeMarginDb"))
                if(!auto) { radius = r;step = s }
                updateRf()
                val leftOut=absent;val fromExamples=calculatedExamples;val threshold=calculatedThreshold
                again={ full ->
                    calculatedLeftOut=leftOut;calculatedExamples=fromExamples;calculatedThreshold=threshold
                    radius=full;step=stepFor(full);refitMap=true
                    render(link,params+mapOf("radius" to "$full","step" to "$step"))
                }
                render(link,params,auto=auto)
            } catch (_: IllegalArgumentException) {
                showAdvanced(true)
                complain("Verifică valorile: una este în afara limitelor.")
            } catch (_: ArithmeticException) {
                complain("Introdu frecvența cu maximum șase zecimale.")
            }
        }
    }
}
