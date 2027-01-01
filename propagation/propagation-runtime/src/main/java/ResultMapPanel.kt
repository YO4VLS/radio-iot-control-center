package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.Grid
import ro.radioiot.propagation.terrain.project
import ro.radioiot.propagation.terrain.CoverageEdge

/** Advanced and comparison results use the same OSM camera and tile provider as the planner.
 * A plot is only a layer, not a second map or screenshot. */
internal class ResultMapPanel(private val activity:Activity,private val grid:Grid,
                              private val raster:Bitmap,private val vector:Bitmap?=null,
                              private val edges:List<CoverageEdge> = emptyList(),
                              private val sites:List<GeoPoint> = listOf(grid.origin),
                              private val allowOnline:Boolean=true,
                              private val selectCell:(Float,Float)->Unit):LinearLayout(activity) {
    private val map=OsmMapView(activity)
    private val status=TextView(activity).apply { text="Natural Earth • © OpenStreetMap contributors" }
    private val onlineButton=Button(activity)
    private val prefs=activity.getSharedPreferences("rpl_map_v1",android.content.Context.MODE_PRIVATE)
    private var backdrop:RasterBackdrop?=null
    private var picked:GeoPoint?=null
    private var showRaster=true
    private var showContours=false
    private val geoPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply { alpha=165 }
    private val linePaint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp=resources.displayMetrics.density
    init {
        orientation=VERTICAL
        val row=LinearLayout(activity)
        fun action(title:String,run:()->Unit) {
            row.addView(Button(activity).apply { text=title;setOnClickListener{run()} },LayoutParams(0,-2,1f))
        }
        onlineButton.setOnClickListener { toggle() }
        if(allowOnline) row.addView(onlineButton,LayoutParams(0,-2,2f))
        action("−"){map.zoomBy(.5f)}
        action("＋"){map.zoomBy(2f)}
        action("⌂"){map.zoomBy(0f)}
        addView(row)
        addView(status)
        val overlayRow=LinearLayout(activity)
        overlayRow.addView(android.widget.CheckBox(activity).apply {
            text="Rezultat RF";isChecked=true;setOnCheckedChangeListener { _,enabled -> showRaster=enabled;map.invalidate() }
        },LayoutParams(0,-2,1f))
        if(edges.isNotEmpty()) overlayRow.addView(android.widget.CheckBox(activity).apply {
            text="Contur prag";setOnCheckedChangeListener { _,enabled -> showContours=enabled;map.invalidate() }
        },LayoutParams(0,-2,1f))
        addView(overlayRow)
        addView(map,LayoutParams(-1,(340*dp).toInt()))
        map.contentDescription="Hartă OpenStreetMap cu rezultat RF"
        map.setGrid(grid,true)
        map.select={ point ->
            val (x,y)=grid.project(point)
            if(x in 0.0..1.0 && y in 0.0..1.0) {
                val col=(x*grid.side).toInt().coerceIn(0,grid.side-1)
                val row=(y*grid.side).toInt().coerceIn(0,grid.side-1)
                picked=grid.point(row*grid.side+col)
                selectCell(x.toFloat(),y.toFloat())
                map.invalidate()
            }
        }
        map.details={ canvas,v,z ->
            backdrop?.draw(canvas,v,z)
            vector?.let { drawGridLayer(canvas,it,grid,v,geoPaint) }
            if(showRaster) drawGridLayer(canvas,raster,grid,v,geoPaint)
            if(showContours) drawContours(canvas,edges,v,dp)
            val (tx,ty)=v.screen(grid.origin)
            linePaint.color=0xffee4058.toInt()
            linePaint.style=Paint.Style.FILL
            for((index,site) in sites.withIndex()) {
                val (sx,sy)=v.screen(site)
                linePaint.color=0xffee4058.toInt()
                canvas.drawCircle(sx.toFloat(),sy.toFloat(),6*dp,linePaint)
                if(sites.size>1) {
                    linePaint.color=Color.WHITE;linePaint.textSize=12*dp
                    canvas.drawText((index+1).toString(),sx.toFloat()+8*dp,sy.toFloat()-5*dp,linePaint)
                }
            }
            picked?.let { p ->
                val (x,y)=v.screen(p)
                linePaint.color=0xff10263a.toInt(); linePaint.strokeWidth=5*dp
                canvas.drawLine(tx.toFloat(),ty.toFloat(),x.toFloat(),y.toFloat(),linePaint)
                linePaint.color=0xff00c8ff.toInt();linePaint.strokeWidth=2*dp
                canvas.drawLine(tx.toFloat(),ty.toFloat(),x.toFloat(),y.toFloat(),linePaint)
                canvas.drawCircle(x.toFloat(),y.toFloat(),5*dp,linePaint)
            }
        }
    }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if(!allowOnline) return
        backdrop=RasterBackdrop(java.io.File(activity.cacheDir,"rpl_osm_tiles"),{map.invalidate()}) {
            status.text="$it • Natural Earth • © OpenStreetMap contributors"
        }
        setOnline(prefs.getBoolean("mapOnline",false))
    }
    override fun onDetachedFromWindow() {
        backdrop?.close();backdrop=null
        super.onDetachedFromWindow()
    }
    private fun setOnline(enabled:Boolean) {
        onlineButton.text=if(enabled) "OSM online" else "Detalii OSM"
        backdrop?.setOnline(enabled)
    }
    private fun toggle() {
        if(backdrop?.online==true) {
            prefs.edit().putBoolean("mapOnline",false).apply()
            setOnline(false)
        } else AlertDialog.Builder(activity).setTitle("Încarci detaliile OpenStreetMap?")
            .setMessage("OpenStreetMap primește cererile tile ale zonei vizibile și adresa IP. Calculul RF rămâne local. Alegerea se păstrează.")
            .setNegativeButton("Renunță",null).setPositiveButton("Activează") { _,_->
                prefs.edit().putBoolean("mapOnline",true).apply();setOnline(true)
            }.show()
    }
}
