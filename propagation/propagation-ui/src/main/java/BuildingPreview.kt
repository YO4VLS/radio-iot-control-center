package ro.radioiot.propagation.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Obstacle
import kotlin.math.*

/** Geometric extrusion of a supplied footprint. No fabricated windows, texture or height. */
class BuildingPreview(context:Context):View(context) {
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
    private var shape:Obstacle?=null
    private var origin:GeoPoint?=null
    private var heightM:Double?=null
    private var mastM:Double?=null
    private var azimuth=35.0
    init { visibility=GONE; contentDescription="Vedere geometrică a clădirii" }
    fun setBuilding(building:Obstacle?,pin:GeoPoint,height:Double?,mast:Double?) {
        shape=building; origin=pin
        heightM=height?.takeIf { it.isFinite() && it>0 }
        mastM=mast?.takeIf { it.isFinite() && it>=0 }
        visibility=if(building==null) GONE else VISIBLE
        contentDescription=if(heightM==null) "Amprentă GIS 2D, cotă necunoscută" else "Volum GIS 3D, înălțime disponibilă ${heightM} metri"
        invalidate()
    }
    fun rotate() { azimuth=(azimuth+45)%360; invalidate() }
    private data class Point(val x:Double,val y:Double)
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val building=shape ?: return
        val pin=origin ?: return
        val dp=resources.displayMetrics.density
        if(width<32*dp || height<60*dp) return
        val h=heightM
        val iso=h!=null
        val a=Math.toRadians(azimuth)
        fun project(p:GeoPoint,z:Double):Point {
            val east=Math.toRadians(Math.IEEEremainder(p.longitudeDeg-pin.longitudeDeg,360.0))*6371000*cos(Math.toRadians(pin.latitudeDeg))
            val north=Math.toRadians(p.latitudeDeg-pin.latitudeDeg)*6371000
            return if(!iso) Point(east,-north) else Point(east*cos(a)-north*sin(a),(east*sin(a)+north*cos(a))*.55-z*.83)
        }
        val base=building.rings.map { ring -> ring.map { project(it,0.0) } }
        val roof=building.rings.map { ring -> ring.map { project(it,h ?: 0.0) } }
        val tip=project(pin,(h ?: 0.0)+(mastM ?: 0.0))
        val roofPin=project(pin,h ?: 0.0)
        val points=base.flatten()+roof.flatten()+tip
        val minX=points.minOf { it.x }; val maxX=points.maxOf { it.x }
        val minY=points.minOf { it.y }; val maxY=points.maxOf { it.y }
        val usableW=width-24*dp; val usableH=height-36*dp
        val scale=min(usableW/(maxX-minX).coerceAtLeast(.1),usableH/(maxY-minY).coerceAtLeast(.1))
        fun x(p:Point)=(width/2+(p.x-(minX+maxX)/2)*scale).toFloat()
        fun y(p:Point)=(height/2+(p.y-(minY+maxY)/2)*scale-6*dp).toFloat()
        fun path(rings:List<List<Point>>)=Path().apply {
            fillType=Path.FillType.EVEN_ODD
            rings.forEach { ring ->
                if(ring.isNotEmpty()) { moveTo(x(ring.first()),y(ring.first())); ring.drop(1).forEach { lineTo(x(it),y(it)) }; close() }
            }
        }
        if(iso) {
            val faces=base.indices.flatMap { i -> (0 until base[i].lastIndex).map { j ->
                listOf(base[i][j],base[i][j+1],roof[i][j+1],roof[i][j])
            } }.sortedBy { it.map { p->p.y }.average() }
            for(face in faces) {
                val p=path(listOf(face)); pen.style=Paint.Style.FILL; pen.color=0xff37566d.toInt(); canvas.drawPath(p,pen)
                pen.color=0xff182c39.toInt(); pen.style=Paint.Style.STROKE; pen.strokeWidth=dp; canvas.drawPath(p,pen)
            }
        }
        val top=path(roof)
        pen.style=Paint.Style.FILL; pen.color=0xff57798b.toInt(); canvas.drawPath(top,pen)
        pen.style=Paint.Style.STROKE; pen.strokeWidth=2*dp; pen.color=0xff42d9ff.toInt(); canvas.drawPath(top,pen)
        pen.style=Paint.Style.FILL
        pen.color=0xfff15b65.toInt(); pen.strokeWidth=2*dp
        canvas.drawLine(x(roofPin),y(roofPin),x(tip),y(tip),pen)
        canvas.drawCircle(x(tip),y(tip),5*dp,pen)
        pen.textSize=11*dp; pen.color=0xffa5bccd.toInt()
        canvas.drawText(if(iso) "Volum GIS • geometrie, nu fotografie" else "Amprentă 2D • înălțime necunoscută",8*dp,height-7*dp,pen)
    }
}
