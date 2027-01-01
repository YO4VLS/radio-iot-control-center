package ro.radioiot.propagationlab

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import ro.radioiot.propagation.core.HfBand
import kotlin.math.roundToInt

internal class HfChart(context: Context, initial: HfBand, private val update: (Int,String)->Unit) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp = resources.displayMetrics.density
    private val font = 12f*resources.displayMetrics.scaledDensity
    private val leftEdge = 4.5f*font
    private val rightEdge get() = width-font
    private var band = initial
    private var metric = 0
    private var index = 0
    private var values = DoubleArray(24)
    private var comparison: HfBand? = null
    private var other = DoubleArray(0)
    private val dash = android.graphics.DashPathEffect(floatArrayOf(5*dp,3*dp),0f)
    private var low = 0.0
    private var high = 100.0

    init {
        isFocusable = true
        show(initial,0)
    }

    fun show(selected: HfBand, mode: Int, second: HfBand? = null) {
        require(selected.hours.size==24 && mode in 0..2)
        band = selected
        metric = mode
        comparison = second?.takeIf { mode!=2 && it.mhz!=selected.mhz }
        fun series(source: HfBand) = DoubleArray(24) {
            val row = source.hours[it]
            require(row.utc==it+1)
            when (metric) {
                0 -> row.reliability*100
                1 -> row.snr.toDouble()
                else -> row.mufMHz
            }
        }
        values = series(selected)
        other = comparison?.let { series(it) } ?: DoubleArray(0)
        low = minOf(0.0,values.min(),other.minOrNull() ?: 0.0)
        high = if (metric==0) 100.0 else maxOf(0.0,values.max(),other.maxOrNull() ?: 0.0)
        if (high==low) high = low+1
        selectHour(index)
    }

    private fun selectHour(i: Int) {
        index = i.coerceIn(0,23)
        val row = band.hours[index]
        val label = String.format(Locale.ROOT,"%02d UTC • REL %.0f%% • SNR %d dB • MUF %.1f MHz",
            row.utc,row.reliability*100,row.snr,row.mufMHz)
        val extra = comparison?.let {
            val b = it.hours[index]
            String.format(Locale.ROOT,
                "\n● %.2f MHz • linie continuă\n□ %.2f MHz • linie întreruptă • REL %.0f%% • SNR %d dB\nDiferență (□ − ●) • REL %+.0f pp • SNR %+d dB",
                band.mhz,it.mhz,b.reliability*100,b.snr,(b.reliability-row.reliability)*100,b.snr-row.snr)
        } ?: if (metric==2) "\nMUF este comună tuturor frecvențelor." else ""
        contentDescription = label+extra
        update(row.utc,label+extra)
        invalidate()
    }

    override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> selectHour(index-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> selectHour(index+1)
            else -> return super.onKeyDown(code,event)
        }
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (rightEdge<=leftEdge) return false
        if (event.actionMasked==MotionEvent.ACTION_UP) {
            selectHour(((event.x-leftEdge)*23/(rightEdge-leftEdge)).roundToInt())
            performClick()
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(0xff102134.toInt())
        if (rightEdge<=leftEdge || height<4*font) return
        val top = font
        val bottom = height-2*font
        fun x(i: Int) = leftEdge+(rightEdge-leftEdge)*i/23
        fun y(v: Double) = bottom-(bottom-top)*((v-low)/(high-low)).toFloat()
        pen.textSize = font
        pen.textAlign = Paint.Align.RIGHT
        pen.strokeWidth = dp
        for (i in 0..2) {
            val v = low+(high-low)*i/2
            pen.color = 0xff526879.toInt()
            canvas.drawLine(leftEdge,y(v),rightEdge,y(v),pen)
            pen.color = 0xffe6eef4.toInt()
            canvas.drawText(String.format(Locale.ROOT,"%.1f",v),leftEdge-4*dp,y(v)+font*.3f,pen)
        }
        pen.textAlign = Paint.Align.CENTER
        val ticks = if (rightEdge-leftEdge>14*font) listOf(0,5,11,17,23) else listOf(0,11,23)
        for (i in ticks) canvas.drawText((i+1).toString(),x(i),height-font*.45f,pen)
        pen.color = 0xff68e4d1.toInt()
        pen.strokeWidth = 2*dp
        for (i in 1..23) canvas.drawLine(x(i-1),y(values[i-1]),x(i),y(values[i]),pen)
        for (i in 0..23) canvas.drawCircle(x(i),y(values[i]),2*dp,pen)
        if (other.isNotEmpty()) {
            pen.color = 0xfff89bc2.toInt()
            pen.pathEffect = dash
            for (i in 1..23) canvas.drawLine(x(i-1),y(other[i-1]),x(i),y(other[i]),pen)
            pen.pathEffect = null
            pen.style = Paint.Style.STROKE
            for (i in 0..23) {
                val r = if (i==index) 7*dp else 3*dp
                val cy = y(other[i])
                canvas.drawRect(x(i)-r,cy-r,x(i)+r,cy+r,pen)
            }
            pen.style = Paint.Style.FILL
        }
        pen.color = 0xffffce64.toInt()
        canvas.drawLine(x(index),top,x(index),bottom,pen)
        canvas.drawCircle(x(index),y(values[index]),5*dp,pen)
    }
}
