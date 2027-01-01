package ro.radioiot.propagationlab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.Grid
import ro.radioiot.propagation.terrain.OsmViewport
import kotlin.math.*

/** A single geographic viewport, compatible with the APRS native map's Web Mercator XYZ.
 * The map owns pan/zoom and inverse projection; data layers have no separate camera. */
internal class OsmMapView(context:Context):View(context) {
    private val dp=resources.displayMetrics.density.toDouble()
    private val tilePx=256*dp
    private var grid:Grid?=null
    private var camera:OsmViewport?=null
    private var initialFactor=1f
    private var fittedWorld=tilePx*4
    private var pendingFit=true
    private var pendingCamera:DoubleArray?=null
    private val basePaint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    var details:((Canvas,OsmViewport,Int)->Unit)?=null
    var select:((GeoPoint)->Unit)?=null
    val zoom get()=(camera?.world?.div(fittedWorld) ?: 1.0).toFloat()

    init {
        isFocusable=true
        isClickable=true
        BaseMap.load(context) { post { invalidate() } }
    }
    fun setGrid(g:Grid,recenter:Boolean=false,factor:Float=1f) {
        grid=g
        if(recenter || camera==null) {
            pendingFit=true; initialFactor=factor
            fitIfReady()
        } else if(width>0 && height>0) fittedWorld=OsmViewport.fit(g,width,height,dp).world
        invalidate()
    }
    private fun fitIfReady() {
        val g=grid ?: return
        if(width<=0 || height<=0) return
        if(pendingFit) {
            val fit=OsmViewport.fit(g,width,height,dp)
            fittedWorld=fit.world
            val restore=pendingCamera
            camera=if(restore!=null) fit.copy(cx=restore[0],cy=restore[1],world=(restore[2]*tilePx).coerceIn(tilePx*4,tilePx*(1 shl 19)))
                else fit.copy(world=(fit.world*initialFactor).coerceIn(tilePx*4,tilePx*(1 shl 19)))
            pendingCamera=null;pendingFit=false; initialFactor=1f
        } else {
            // Preserve geographic center and absolute scale on tab switch/DeX resize.
            fittedWorld=OsmViewport.fit(g,width,height,dp).world
            camera=camera?.copy(width=width,height=height)
        }
        invalidate()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) {
        super.onSizeChanged(w,h,oldw,oldh)
        fitIfReady()
    }
    fun cameraState():DoubleArray?=camera?.let { doubleArrayOf(it.cx,it.cy,it.world/tilePx) }
    fun restoreCamera(state:DoubleArray?) {
        if(state==null || state.size!=3 || !state.all { it.isFinite() } ||
            state[0] !in 0.0..1.0 || state[1] !in 0.0..1.0 || state[2] !in 4.0..(1 shl 19).toDouble()) return
        pendingCamera=state.copyOf();pendingFit=true;fitIfReady()
    }
    fun zoomBy(factor:Float,x:Double=width/2.0,y:Double=height/2.0) {
        if(factor<=0f) {
            pendingFit=true; initialFactor=1f; fitIfReady(); return
        }
        val v=camera ?: return
        camera=v.scaled((v.world*factor).coerceIn(tilePx*4,tilePx*(1 shl 19)),x,y)
        invalidate()
    }
    private val pinch=ScaleGestureDetector(context,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScale(detector:ScaleGestureDetector):Boolean {
            zoomBy(detector.scaleFactor,detector.focusX.toDouble(),detector.focusY.toDouble())
            return true
        }
    })
    private val gesture=GestureDetector(context,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onScroll(e1:MotionEvent?,e2:MotionEvent,dx:Float,dy:Float):Boolean{
            if(!pinch.isInProgress) { camera=camera?.translated(dx.toDouble(),dy.toDouble()); invalidate() }
            return true
        }
        override fun onDoubleTap(e:MotionEvent):Boolean{zoomBy(2f,e.x.toDouble(),e.y.toDouble());return true}
        override fun onSingleTapConfirmed(e:MotionEvent):Boolean {
            camera?.let { select?.invoke(it.point(e.x.toDouble(),e.y.toDouble())) }
            performClick();return true
        }
    })
    override fun onTouchEvent(event:MotionEvent):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_DOWN) requestFocus()
        parent?.requestDisallowInterceptTouchEvent(true)
        pinch.onTouchEvent(event); gesture.onTouchEvent(event)
        if(event.actionMasked==MotionEvent.ACTION_UP || event.actionMasked==MotionEvent.ACTION_CANCEL)
            parent?.requestDisallowInterceptTouchEvent(false)
        return true
    }
    override fun performClick():Boolean { super.performClick(); return true }
    override fun onGenericMotionEvent(event:MotionEvent):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_SCROLL) {
            val delta=event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if(delta!=0f) { zoomBy(if(delta>0) 2f else .5f,event.x.toDouble(),event.y.toDouble());return true }
        }
        return super.onGenericMotionEvent(event)
    }
    override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean {
        if(event.isCtrlPressed || event.isAltPressed) return super.onKeyDown(keyCode,event)
        when(keyCode) {
            KeyEvent.KEYCODE_PLUS,KeyEvent.KEYCODE_EQUALS,KeyEvent.KEYCODE_NUMPAD_ADD->zoomBy(2f)
            KeyEvent.KEYCODE_MINUS,KeyEvent.KEYCODE_NUMPAD_SUBTRACT->zoomBy(.5f)
            KeyEvent.KEYCODE_0,KeyEvent.KEYCODE_NUMPAD_0->zoomBy(0f)
            KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_DPAD_CENTER->camera?.let { select?.invoke(it.point(width/2.0,height/2.0)) }
            KeyEvent.KEYCODE_DPAD_LEFT->camera=camera?.translated(-width*.1,0.0)
            KeyEvent.KEYCODE_DPAD_RIGHT->camera=camera?.translated(width*.1,0.0)
            KeyEvent.KEYCODE_DPAD_UP->camera=camera?.translated(0.0,-height*.1)
            KeyEvent.KEYCODE_DPAD_DOWN->camera=camera?.translated(0.0,height*.1)
            else->return super.onKeyDown(keyCode,event)
        }
        invalidate();return true
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val v=camera ?: run { canvas.drawColor(0xff14222c.toInt());return }
        val z=round(log2(v.world/tilePx)).toInt().coerceIn(2,19)
        val data=BaseMap.data
        if(data==null) canvas.drawColor(0xff14222c.toInt())
        else BaseMap.draw(canvas,data,v.cx,v.cy,v.world,z,v.width,v.height,dp.toFloat(),basePaint)
        details?.invoke(canvas,v,z)
    }
}

/** Draw genuine metric grid pixels in the shared geographic camera (never recompute RF in Mercator).
 * The mesh aligns the azimuthal equidistant grid to the map even at high latitude. */
internal fun drawGridLayer(canvas:Canvas,image:Bitmap,grid:Grid,v:OsmViewport,paint:Paint) {
    val (cx,cy)=v.screen(grid.origin)
    // Avoid wrapped polygons crossing the viewport when the grid is on the other side of the globe.
    if(abs(cx-v.width/2.0)>v.world*.45 || abs(cy-v.height/2.0)>v.world*.45) return
    val mesh=32
    val vertices=FloatArray((mesh+1)*(mesh+1)*2)
    var i=0
    for(row in 0..mesh) for(col in 0..mesh) {
        val (x,y)=v.screen(grid.unproject(col.toDouble()/mesh,row.toDouble()/mesh))
        vertices[i++]=x.toFloat();vertices[i++]=y.toFloat()
    }
    // The layer keeps the map readable under the result; a mesh does not apply the alpha of its paint everywhere.
    val layer=canvas.saveLayerAlpha(0f,0f,v.width.toFloat(),v.height.toFloat(),paint.alpha)
    canvas.drawBitmapMesh(image,mesh,mesh,vertices,0,null,0,Paint(paint).apply { alpha=255 })
    canvas.restoreToCount(layer)
}

/** Both map consumers use the same cell-edge geometry; dashed = limit/no data. */
internal fun drawContours(canvas:Canvas,edges:List<ro.radioiot.propagation.terrain.CoverageEdge>,v:OsmViewport,dp:Float) {
    val lower=android.graphics.Path()
    val limit=android.graphics.Path()
    for(e in edges) {
        val (x1,y1)=v.screen(e.start);val (x2,y2)=v.screen(e.end)
        if(abs(x2-x1)>v.world*.5 || max(x1,x2)<0 || min(x1,x2)>v.width ||
            max(y1,y2)<0 || min(y1,y2)>v.height) continue
        val path=if(e.kind==ro.radioiot.propagation.terrain.BoundaryKind.LOWER) lower else limit
        path.moveTo(x1.toFloat(),y1.toFloat());path.lineTo(x2.toFloat(),y2.toFloat())
    }
    val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE; strokeWidth=1.5f*dp; color=0xfff1fffa.toInt() }
    canvas.drawPath(lower,pen)
    pen.color=0xffffbd62.toInt();pen.pathEffect=android.graphics.DashPathEffect(floatArrayOf(3*dp,3*dp),0f)
    canvas.drawPath(limit,pen)
}

/** Raster bounds, not RF coverage or a claim that every pixel has a sample. */
internal fun urbanFootprint(v:OsmViewport,tile:ro.radioiot.propagation.terrain.UrbanDtm):android.graphics.RectF {
    val lon=(tile.west+tile.east)/2
    val x=v.screen(GeoPoint((tile.north+tile.south)/2,lon)).first
    val half=(tile.east-tile.west)/360*v.world/2
    val y1=v.screen(GeoPoint(tile.north,lon)).second
    val y2=v.screen(GeoPoint(tile.south,lon)).second
    return android.graphics.RectF((x-half).toFloat(),y1.toFloat(),(x+half).toFloat(),y2.toFloat())
}
internal fun drawUrbanFootprints(canvas:Canvas,v:OsmViewport,tiles:List<ro.radioiot.propagation.terrain.UrbanDtm>,datum:String?,dp:Float) {
    val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    for(tile in tiles.sortedBy { it.datum==datum }) {
        val r=urbanFootprint(v,tile)
        if(r.right<0 || r.bottom<0 || r.left>v.width || r.top>v.height) continue
        val active=tile.datum==datum
        paint.style=Paint.Style.FILL;paint.color=if(active) 0x2238d991 else 0x229baab4.toInt()
        canvas.drawRect(r,paint)
        paint.style=Paint.Style.STROKE;paint.strokeWidth=2*dp;paint.color=if(active) 0xff38d991.toInt() else 0xff9baab4.toInt()
        paint.pathEffect=android.graphics.DashPathEffect(floatArrayOf(6*dp,4*dp),0f)
        canvas.drawRect(r,paint);paint.pathEffect=null
        if(r.width()>85*dp && r.height()>24*dp && r.left>=0 && r.top>=0) {
            paint.style=Paint.Style.FILL;paint.textSize=11*dp
            canvas.drawText("DTM %.1f m".format(java.util.Locale.ROOT,tile.nativeCellM),r.left+4*dp,r.top+14*dp,paint)
        }
    }
}
