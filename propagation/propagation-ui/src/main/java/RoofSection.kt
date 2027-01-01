package ro.radioiot.propagation.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import ro.radioiot.propagation.core.SiteHeight

/** Schematic vertical section; not remotely sensed imagery or a 3D terrain model. */
class RoofSection(context:Context):View(context) {
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
    var roof:SiteHeight.Roof?=null
        set(value) {
            field=value
            visibility=if(value==null) GONE else VISIBLE
            contentDescription=value?.let {
                "Schemă: teren ${it.groundM} metri, clădire ${it.buildingM} metri, suport ${it.mastM} metri, cotă antenă ${it.amslM} metri."
            }
            invalidate()
        }
    init { visibility=GONE }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val r=roof ?: return
        val d=resources.displayMetrics.density
        val x0=12*d; val xr=width*.43f
        val low=height-20*d
        val scale=(height-38*d)/(r.groundAglM.coerceAtLeast(.1)).toFloat()
        val top=low-r.buildingM.toFloat()*scale
        val antenna=low-r.groundAglM.toFloat()*scale
        pen.color=0xff4c6172.toInt()
        canvas.drawRect(x0,top,xr,low,pen)
        pen.color=0xff97bbd1.toInt()
        pen.strokeWidth=2*d
        canvas.drawLine(x0,top,xr,top,pen)
        pen.color=0xff00c8f4.toInt()
        canvas.drawLine((x0+xr)/2,top,(x0+xr)/2,antenna,pen)
        canvas.drawCircle((x0+xr)/2,antenna,3*d,pen)
        pen.color=0xffa6bed1.toInt()
        canvas.drawLine(x0,low,width-6*d,low,pen)
        pen.textSize=11*d
        canvas.drawText("Teren %.1f m".format(r.groundM),xr+6*d,low-4*d,pen)
        canvas.drawText("Clădire %.1f m".format(r.buildingM),xr+6*d,(top+low)/2,pen)
        pen.color=0xff70ecdf.toInt()
        canvas.drawText("TX %.1f m".format(r.amslM),xr+6*d,antenna+5*d,pen)
        pen.color=0xffa6bed1.toInt()
        canvas.drawText("Schemă cote • nu imagine 3D",x0,height-4*d,pen)
    }
}
