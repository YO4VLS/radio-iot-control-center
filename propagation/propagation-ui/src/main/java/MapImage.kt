package ro.radioiot.propagation.ui

import android.content.Context
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.ImageView
import kotlin.math.abs

class MapImage(context: Context) : ImageView(context) {
    private val viewport = MapViewport()
    private val threshold = ViewConfiguration.get(context).scaledTouchSlop
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    var select: ((Float,Float)->Unit)? = null
    var navigable = false
        set(value) {
            field = value
            isFocusable = value
        }

    /** Optional vector renderer, in screen coordinates. Existing consumers keep 8× behavior. */
    data class Projection(val zoom:Float,val left:Float,val top:Float,val width:Int,val height:Int) {
        fun x(normalized:Double) = ((normalized*zoom-left)*width).toFloat()
        fun y(normalized:Double) = ((normalized*zoom-top)*height).toFloat()
    }
    var details: ((Canvas,Projection)->Unit)? = null
    var maxZoom: Float = 8f
        set(value) { field=value; viewport.maxZoom(value); invalidate() }
    val zoom get() = viewport.zoom()

    private var span = 0f

    private fun pinch(event: MotionEvent) {
        val x = (event.getX(0)+event.getX(1))/2f
        val y = (event.getY(0)+event.getY(1))/2f
        val next = kotlin.math.hypot(event.getX(0)-event.getX(1),event.getY(0)-event.getY(1))
        viewport.pinch(span,next,lastX/width,lastY/height,x/width,y/height)
        span = next
        lastX = x
        lastY = y
        invalidate()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!navigable || event.isCtrlPressed || event.isAltPressed)
            return super.onKeyDown(keyCode,event)
        when (keyCode) {
            KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_NUMPAD_ADD -> zoomBy(2f)
            KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> zoomBy(.5f)
            KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> zoomBy(0f)
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_CENTER ->
                select?.invoke(viewport.mapX(.5f),viewport.mapY(.5f))
            else -> {
                if (viewport.zoom()<=1) return super.onKeyDown(keyCode,event)
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> viewport.pan(.1f,0f)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> viewport.pan(-.1f,0f)
                    KeyEvent.KEYCODE_DPAD_UP -> viewport.pan(0f,.1f)
                    KeyEvent.KEYCODE_DPAD_DOWN -> viewport.pan(0f,-.1f)
                    else -> return super.onKeyDown(keyCode,event)
                }
                invalidate()
            }
        }
        return true
    }

    fun zoomBy(factor: Float, x: Float = .5f, y: Float = .5f) {
        viewport.scale(factor,x,y)
        invalidate()
    }

    override fun draw(canvas: Canvas) {
        val saved = canvas.save()
        canvas.clipRect(0,0,width,height)
        canvas.translate(-viewport.left()*width,-viewport.top()*height)
        canvas.scale(viewport.zoom(),viewport.zoom())
        super.draw(canvas)
        canvas.restoreToCount(saved)
        val overlay = canvas.save()
        canvas.clipRect(0,0,width,height)
        details?.invoke(canvas,Projection(viewport.zoom(),viewport.left(),viewport.top(),width,height))
        canvas.restoreToCount(overlay)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (navigable && event.action == MotionEvent.ACTION_SCROLL && width>0 && height>0) {
            val delta = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (delta != 0f) {
                zoomBy(if (delta>0) 1.25f else .8f,event.x/width,event.y/height)
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (select == null || width==0 || height==0) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                span = 0f
                dragging = false
                lastX = event.x
                lastY = event.y
                if (viewport.zoom()>1) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                dragging = true
                span = 0f
                if (navigable) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (event.pointerCount == 2) pinch(event)
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                span = 0f
                val remaining = if (event.actionIndex == 0) 1 else 0
                lastX = event.getX(remaining)
                lastY = event.getY(remaining)
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) {
                    if (navigable && event.pointerCount == 2) pinch(event)
                    return true
                }
                val dx = event.x-lastX
                val dy = event.y-lastY
                if (dragging || abs(dx)>threshold || abs(dy)>threshold) {
                    dragging = true
                    viewport.pan(dx/width,dy/height)
                    lastX = event.x
                    lastY = event.y
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!dragging && event.actionMasked==MotionEvent.ACTION_UP &&
                    event.x in 0f..width.toFloat() && event.y in 0f..height.toFloat()) {
                    select?.invoke(viewport.mapX(event.x/width),viewport.mapY(event.y/height))
                    performClick()
                }
            }
        }
        return true
    }
}
