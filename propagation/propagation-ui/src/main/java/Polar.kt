package ro.radioiot.propagation.ui

import android.graphics.*
import kotlin.math.*
import ro.radioiot.propagation.core.Pattern

internal fun polar(pattern: Pattern): Bitmap {
    val bitmap=Bitmap.createBitmap(480,480,Bitmap.Config.ARGB_8888)
    val canvas=Canvas(bitmap)
    val p=Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=20f; textAlign=Paint.Align.CENTER }
    p.color=0xff64849a.toInt()
    p.style=Paint.Style.STROKE
    p.strokeWidth=2f
    for (r in 1..4) canvas.drawCircle(240f,240f,50f*r,p)
    canvas.drawLine(40f,240f,440f,240f,p)
    canvas.drawLine(240f,40f,240f,440f,p)
    val path=Path()
    for (i in 0..360) {
        val rad=Math.toRadians(i.toDouble())
        val radius=5*(40+pattern.gain(0.0,i.toDouble(),0.0).coerceAtLeast(-40.0))
        val x=(240+radius*sin(rad)).toFloat()
        val y=(240-radius*cos(rad)).toFloat()
        if (i==0) path.moveTo(x,y) else path.lineTo(x,y)
    }
    p.color=0xff68e4d1.toInt()
    p.strokeWidth=5f
    canvas.drawPath(path,p)
    p.style=Paint.Style.FILL
    p.color=Color.WHITE
    canvas.drawText("0°",240f,24f,p)
    canvas.drawText("90°",458f,246f,p)
    canvas.drawText("180°",240f,470f,p)
    canvas.drawText("270°",22f,246f,p)
    return bitmap
}
