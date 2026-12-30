package ro.radioiot.control

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** Small monochrome, scalable icons for the local navigation and dashboard. */
class ModuleIcon(context: Context, kind: String, color: Int) : View(context) {
    var kind = kind; set(v) { field = v; invalidate() }
    fun tint(color: Int) { pen.color = color; invalidate() }
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color; style = Paint.Style.STROKE; strokeWidth = 1.65f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24 * scale) / 2f, (height - 24 * scale) / 2f)
        canvas.scale(scale, scale)
        fun line(x: Float, y: Float, xx: Float, yy: Float) = canvas.drawLine(x, y, xx, yy, pen)
        fun rect(x: Float, y: Float, xx: Float, yy: Float) = canvas.drawRoundRect(x, y, xx, yy, 2f, 2f, pen)
        fun circle(x: Float, y: Float, r: Float) = canvas.drawCircle(x, y, r, pen)
        fun path(vararg points: Float) {
            val p = Path(); p.moveTo(points[0], points[1])
            for (i in 2 until points.size step 2) p.lineTo(points[i], points[i+1])
            canvas.drawPath(p, pen)
        }
        when (kind) {
            "chip" -> { rect(7f,7f,17f,17f); circle(12f,12f,2f); for (k in intArrayOf(9, 12, 15)) { val v = k.toFloat(); line(v,3f,v,7f); line(v,17f,v,21f); line(3f,v,7f,v); line(17f,v,21f,v) } }
            "qr" -> { rect(3f,3f,10f,10f); rect(14f,3f,21f,10f); rect(3f,14f,10f,21f); rect(14f,14f,17f,17f); line(21f,14f,21f,17f); line(14f,21f,17f,21f); line(20f,20.5f,21f,21f) }
            "sound" -> { path(4f,9.5f,8f,9.5f,13f,5f,13f,19f,8f,14.5f,4f,14.5f,4f,9.5f); canvas.drawArc(11f,7.5f,18f,16.5f,-55f,110f,false,pen); canvas.drawArc(11f,4f,22f,20f,-55f,110f,false,pen) }
            "mute" -> { path(4f,9.5f,8f,9.5f,13f,5f,13f,19f,8f,14.5f,4f,14.5f,4f,9.5f); line(16.5f,9.5f,21.5f,14.5f); line(21.5f,9.5f,16.5f,14.5f) }
            "star" -> path(12f,3f,14.7f,9f,21f,9.7f,16.3f,14f,17.6f,20.5f,12f,17.2f,6.4f,20.5f,7.7f,14f,3f,9.7f,9.3f,9f,12f,3f)
            "starred" -> { pen.style = Paint.Style.FILL_AND_STROKE; path(12f,3f,14.7f,9f,21f,9.7f,16.3f,14f,17.6f,20.5f,12f,17.2f,6.4f,20.5f,7.7f,14f,3f,9.7f,9.3f,9f,12f,3f); pen.style = Paint.Style.STROKE }
            "map" -> { path(3f,6f,9f,3.5f,15f,6f,21f,3.5f,21f,18f,15f,20.5f,9f,18f,3f,20.5f,3f,6f); line(9f,3.5f,9f,18f); line(15f,6f,15f,20.5f) }
            "list" -> for (y in floatArrayOf(6f, 12f, 18f)) { circle(4.5f,y,.5f); line(8.5f,y,21f,y) }
            "chat" -> path(4f,4.5f,20f,4.5f,20f,16f,9.5f,16f,5f,20f,5f,16f,4f,16f,4f,4.5f)
            "person" -> { circle(12f,8f,4f); canvas.drawArc(4.5f,14f,19.5f,28f,-180f,180f,false,pen) }
            "send" -> { path(3f,11f,21f,3f,14f,21f,11f,13.5f,3f,11f); line(11f,13.5f,21f,3f) }
            "layers" -> { path(12f,3.5f,21f,8.5f,12f,13.5f,3f,8.5f,12f,3.5f); path(3f,12.5f,12f,17.5f,21f,12.5f); path(3f,16.5f,12f,21.5f,21f,16.5f) }
            "full" -> { path(4f,9f,4f,4f,9f,4f); path(15f,4f,20f,4f,20f,9f); path(20f,15f,20f,20f,15f,20f); path(9f,20f,4f,20f,4f,15f) }
            "split" -> { rect(3f,4.5f,21f,19.5f); line(14f,4.5f,14f,19.5f) }
            "close" -> { line(6f,6f,18f,18f); line(18f,6f,6f,18f) }
            "back" -> path(14.5f,5f,8f,12f,14.5f,19f)
            "next" -> path(9.5f,5f,16f,12f,9.5f,19f)
            "search" -> { circle(10.5f,10.5f,6.5f); line(15.5f,15.5f,21f,21f) }
            "note" -> { path(4f,20f,5f,15.5f,16f,4.5f,19.5f,8f,8.5f,19f,4f,20f); line(13.5f,7f,17f,10.5f) }
            "power" -> { line(12f,3f,12f,12f); path(7.5f,6f,5f,9f,4.5f,13f,6f,17f,9.5f,19.7f,14.5f,19.7f,18f,17f,19.5f,13f,19f,9f,16.5f,6f) }
            "gear" -> { line(4f,7f,13f,7f); circle(15f,7f,2f); line(17f,7f,20f,7f); line(4f,17f,7f,17f); circle(9f,17f,2f); line(11f,17f,20f,17f) }
            "menu" -> { line(4f,7f,20f,7f); line(4f,12f,20f,12f); line(4f,17f,20f,17f) }
            "sun" -> { circle(12f,12f,4f); for (n in 0..7) { val t = n * Math.PI / 4; val c = Math.cos(t).toFloat(); val s = Math.sin(t).toFloat(); line(12f+7f*c,12f+7f*s,12f+9.5f*c,12f+9.5f*s) } }
            "mesh" -> { circle(5f,6f,2f); circle(19f,6f,2f); circle(12f,19f,2f); line(7f,6f,17f,6f); line(6f,8f,11f,17f); line(18f,8f,13f,17f) }
            "home" -> { path(3f,11f,12f,3f,21f,11f); path(6f,10f,6f,21f,18f,21f,18f,10f); rect(10f,14f,14f,21f) }
            "radio" -> { circle(12f,9f,2f); path(7f,21f,12f,11f,17f,21f); line(9f,17f,15f,17f); canvas.drawArc(5f,2f,19f,16f,136f,88f,false,pen); canvas.drawArc(5f,2f,19f,16f,-44f,88f,false,pen) }
            "camera" -> { rect(3f,7f,17f,19f); circle(10f,13f,3.3f); path(17f,11f,22f,8f,22f,18f,17f,15f) }
            "plug" -> { path(8f,3f,8f,9f,16f,9f,16f,3f); path(5f,9f,19f,9f,19f,13f,12f,19f,5f,13f,5f,9f); line(12f,19f,12f,22f) }
            "router" -> { rect(3f,12f,21f,19f);line(7f,12f,7f,4f);line(17f,12f,17f,4f);circle(7f,15.5f,.5f);circle(11f,15.5f,.5f) }
            "phone" -> {rect(6f,2f,18f,22f);line(10f,19f,14f,19f)}
            "server" -> {rect(3f,4f,21f,11f);rect(3f,13f,21f,20f);circle(6f,7.5f,.6f);circle(6f,16.5f,.6f)}
            "printer" -> {rect(4f,8f,20f,17f);path(7f,8f,7f,3f,17f,3f,17f,8f);rect(7f,14f,17f,21f)}
            "network" -> { circle(12f,5f,2.4f); circle(5f,18f,2.4f); circle(19f,18f,2.4f); line(12f,8f,12f,12f); path(5f,15f,5f,12f,19f,12f,19f,15f) }
            "iot" -> { rect(6f,6f,18f,18f); rect(10f,10f,14f,14f); for (n in listOf(9f,15f)){line(n,3f,n,6f);line(n,18f,n,21f);line(3f,n,6f,n);line(18f,n,21f,n)} }
            "more" -> { circle(5f,12f,1.3f); circle(12f,12f,1.3f); circle(19f,12f,1.3f) }
            "globe" -> { circle(12f,12f,9f); line(3f,12f,21f,12f); canvas.drawOval(8f,3f,16f,21f,pen) }
            "satellite" -> { path(9.5f,8.5f,14.5f,8.5f,14.5f,15.5f,9.5f,15.5f,9.5f,8.5f); path(1.5f,9f,7f,9f,7f,15f,1.5f,15f,1.5f,9f); path(17f,9f,22.5f,9f,22.5f,15f,17f,15f,17f,9f); line(7f,12f,9.5f,12f); line(14.5f,12f,17f,12f); line(12f,15.5f,12f,18f); canvas.drawArc(8.5f,17f,15.5f,23f,190f,160f,false,pen) }
            "balloon" -> { circle(12f,8.5f,6f); line(9f,13.7f,10.7f,18f); line(15f,13.7f,13.3f,18f); rect(10f,18f,14f,21.5f) }
            "bars" -> { line(4f,10f,4f,14f); line(8f,6f,8f,18f); line(12f,3.5f,12f,20.5f); line(16f,7.5f,16f,16.5f); line(20f,10f,20f,14f) }
            "signal" -> { line(4.5f,20f,4.5f,16.5f); line(9.5f,20f,9.5f,12.5f); line(14.5f,20f,14.5f,8.5f); line(19.5f,20f,19.5f,4f) }
            "mic" -> { canvas.drawRoundRect(9f,3f,15f,13.5f,3f,3f,pen); canvas.drawArc(5.5f,5f,18.5f,17f,0f,180f,false,pen); line(12f,17f,12f,21f); line(8.5f,21f,15.5f,21f) }
            "headset" -> { canvas.drawArc(4f,4f,20f,20f,180f,180f,false,pen); rect(3f,12f,7f,19f); rect(17f,12f,21f,19f) }
            "alert" -> { path(12f,3.5f,21.5f,20f,2.5f,20f,12f,3.5f); line(12f,9.5f,12f,14.5f); circle(12f,17.2f,.4f) }
            "wave" -> path(2f,13f,5f,13f,8f,5f,12f,20f,16f,8f,19f,13f,22f,13f)
            "terminal" -> { rect(3f,5f,21f,19f); path(6f,9f,10f,12f,6f,15f); line(12f,15f,17f,15f) }
            "pin" -> { circle(12f,9f,3f); val p = Path(); p.moveTo(12f,22f); p.cubicTo(3f,13f,1f,3f,12f,2f); p.cubicTo(23f,3f,21f,13f,12f,22f); canvas.drawPath(p,pen) }
            "usb" -> { path(12f,3f,12f,18f); path(9f,6f,12f,3f,15f,6f); path(5f,9f,5f,13f,12f,16f); circle(5f,7f,2f); path(19f,10f,19f,13f,12f,16f); rect(17f,6f,21f,10f); circle(12f,20f,2f) }
            "inventory" -> { rect(3f,5f,21f,20f); line(3f,10f,21f,10f); line(9f,15f,15f,15f) }
            "diagnostic" -> { rect(5f,3f,19f,21f); line(9f,8f,15f,8f); line(9f,12f,15f,12f); line(9f,16f,13f,16f) }
            else -> { rect(4f,4f,20f,20f); line(8f,12f,16f,12f); line(12f,8f,12f,16f) }
        }
        canvas.restore()
    }
}
