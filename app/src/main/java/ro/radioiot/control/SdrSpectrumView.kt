package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.KeyEvent
import android.view.View
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import java.util.Locale
import kotlin.math.*

class SdrSpectrumView(context: Context): View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val line=Paint(Paint.ANTI_ALIAS_FLAG).apply {style=Paint.Style.STROKE;strokeWidth=1.7f;color=AppTheme.palette.accent}
    private val count=1024
    private val depth=240
    private val pixels=IntArray(count*depth){Color.rgb(8,13,28)}
    private val waterfall=Bitmap.createBitmap(count,depth,Bitmap.Config.ARGB_8888)
    private var spectrum:FloatArray?=null
    private var maxTrace:FloatArray?=null
    var peakHold=false;set(value){field=value;maxTrace=null;invalidate()}
    var average=false;set(value){field=value;spectrum=null;invalidate()}
    fun clearPeak(){maxTrace=null;invalidate()}
    fun peakInView():Pair<Long,Float>?{
        val v=spectrum?:return null
        val a=(from*(count-1)).roundToInt();val b=((from+span)*(count-1)).roundToInt().coerceAtMost(count-1)
        val best=(a..b).maxByOrNull{v[it]}?:return null
        return (center-rate/2.0+rate*best/count.toDouble()).roundToLong() to v[best]
    }
    private var center=439075000L
    private var rate=1024000
    private var source="FĂRĂ SEMNAL"
    private var selected=439075000L
    private var from=0f;private var span=1f
    private var downX=0f;private var lastX=0f;private var dragging=false;private var scaled=false
    var onTune:((Long)->Unit)?=null
    /** The band was dragged past its edge: the new centre wanted, in Hz. */
    var onShift:((Long)->Unit)?=null
    val centerHz get()=center
    /** Saved frequencies, shown as named flags above the graph; a touch near one reports its place in the list. */
    var marks:List<Pair<Long,String>> =emptyList();set(v){if(field!=v){field=v;invalidate()}}
    var onMark:((Int)->Unit)?=null
    private fun markX(hz:Long):Float{val f=((hz-(center-rate/2.0))/rate-from)/span;return if(f in 0.0..1.0)chartLeft()+(chartRight()-chartLeft())*f.toFloat() else -1f}
    private fun markAt(x:Float,y:Float):Int{
        val d=resources.displayMetrics.density;if(onMark==null||y>60*d)return -1
        return marks.indices.filter{markX(marks[it].first)>=0}.minByOrNull{abs(markX(marks[it].first)-x)}?.takeIf{abs(markX(marks[it].first)-x)<18*d}?:-1
    }
    /** Shows another band at once; data follows when the receiver gets there. */
    fun place(hz:Long){if(center==hz)return;center=hz;spectrum=null;maxTrace=null;resetZoom()}
    private fun chartLeft()=43*resources.displayMetrics.density
    private fun chartRight()=width-10*resources.displayMetrics.density
    private fun fraction(x:Float)=((x-chartLeft())/(chartRight()-chartLeft()).coerceAtLeast(1f)).coerceIn(0f,1f)
    private val scale=ScaleGestureDetector(context,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScaleBegin(detector:ScaleGestureDetector):Boolean{scaled=true;parent?.requestDisallowInterceptTouchEvent(true);return true}
        override fun onScale(detector:ScaleGestureDetector):Boolean{zoom(detector.scaleFactor,fraction(detector.focusX));return true}
    })
    fun tune(hz:Long){if(selected!=hz){selected=hz;invalidate()}}
    /** Level at the tuned frequency, relative dBFS; null without data. */
    fun level():Float?=spectrum?.getOrNull(((selected-(center-rate/2.0))*count/rate).roundToInt())
    /** Arrow keys after a click on the graph; true = up. */
    var onStep:((Boolean)->Unit)?=null
    init{isFocusable=true;isFocusableInTouchMode=true;defaultFocusHighlightEnabled=false}
    override fun onKeyDown(keyCode:Int,event:KeyEvent):Boolean{
        when(keyCode){
            KeyEvent.KEYCODE_DPAD_RIGHT->{onStep?.invoke(true);return true}
            KeyEvent.KEYCODE_DPAD_LEFT->{onStep?.invoke(false);return true}
        };return super.onKeyDown(keyCode,event)
    }
    /** Mouse wheel zoom for DeX, at the pointer. */
    override fun onGenericMotionEvent(event:MotionEvent):Boolean{
        if(event.actionMasked==MotionEvent.ACTION_SCROLL){
            val v=event.getAxisValue(MotionEvent.AXIS_VSCROLL);if(v!=0f){zoom(if(v>0)1.25f else .8f,fraction(event.x));return true}
        };return super.onGenericMotionEvent(event)
    }
    fun zoom(factor:Float,focus:Float=.5f){val anchor=from+span*focus;span=(span/factor).coerceIn(1f/16f,1f);from=(anchor-span*focus).coerceIn(0f,1f-span);invalidate()}
    fun resetZoom(){from=0f;span=1f;invalidate()}
    override fun onTouchEvent(event:MotionEvent):Boolean{
        scale.onTouchEvent(event)
        when(event.actionMasked){
            MotionEvent.ACTION_DOWN->{downX=event.x;lastX=event.x;dragging=false;scaled=false;parent?.requestDisallowInterceptTouchEvent(true);return true}
            MotionEvent.ACTION_MOVE->{if(!scale.isInProgress&&event.pointerCount==1&&!scaled){if(abs(event.x-downX)>8*resources.displayMetrics.density)dragging=true;if(dragging){val delta=(event.x-lastX)/(chartRight()-chartLeft()).coerceAtLeast(1f);from=(from-delta*span).let{if(onShift==null)it.coerceIn(0f,1f-span) else it.coerceIn(-1f,2f-span)};invalidate()}};lastX=event.x;return true}
            MotionEvent.ACTION_UP->{val out=if(from<0f)from else if(from+span>1f)from+span-1f else 0f
                if(dragging&&out!=0f){if(abs(out)>span*.08f){val hz=(center+rate*(from+span/2-.5)).roundToLong();onShift?.invoke(hz)};from=from.coerceIn(0f,1f-span);invalidate()}
                if(!dragging&&!scaled&&event.x in chartLeft()..chartRight()&&event.y>30*resources.displayMetrics.density){val mark=markAt(event.x,event.y);if(mark>=0){onMark?.invoke(mark);performClick();return true};val f=from+span*fraction(event.x);val hz=(center-rate/2.0+rate*f).roundToLong();selected=hz;onTune?.invoke(hz);invalidate();requestFocus();performClick()};parent?.requestDisallowInterceptTouchEvent(false);return true}
            MotionEvent.ACTION_CANCEL->{from=from.coerceIn(0f,1f-span);invalidate();parent?.requestDisallowInterceptTouchEvent(false);return true}
        };return true
    }
    override fun performClick():Boolean{super.performClick();return true}
    private val minDb=-85f
    private val maxDb=0f
    fun label(text:String){source=text;invalidate()}
    fun reset(frequency:Long, sampleRate:Int, label:String) {
        center=frequency;selected=frequency;rate=sampleRate;source=label;spectrum=null;maxTrace=null;resetZoom()
        pixels.fill(Color.rgb(8,13,28));waterfall.setPixels(pixels,0,count,0,0,count,depth);invalidate()
    }
    fun frame(values:FloatArray) {
        if(values.size!=count) return
        spectrum=if(average&&spectrum!=null)FloatArray(count){i->(10*log10(.75*10.0.pow(spectrum!![i]/10.0)+.25*10.0.pow(values[i]/10.0))).toFloat()}else values
        if(peakHold){val old=maxTrace;maxTrace=if(old==null)values.copyOf()else FloatArray(count){max(old[it],values[it])}}
        System.arraycopy(pixels,0,pixels,count,count*(depth-1))
        for(i in 0 until count) pixels[i]=palette(values[i])
        waterfall.setPixels(pixels,0,count,0,0,count,depth)
        invalidate()
    }
    private fun palette(db:Float):Int {
        val x=((db-minDb)/(maxDb-minDb)).coerceIn(0f,1f)
        val stops=intArrayOf(Color.rgb(8,13,28),Color.rgb(18,37,105),Color.rgb(17,145,169),Color.rgb(230,196,57),Color.rgb(255,73,55))
        val a=min(3,(x*4).toInt());val t=x*4-a
        fun mix(u:Int,v:Int)=(u+(v-u)*t).toInt()
        return Color.rgb(mix(Color.red(stops[a]),Color.red(stops[a+1])),mix(Color.green(stops[a]),Color.green(stops[a+1])),mix(Color.blue(stops[a]),Color.blue(stops[a+1])))
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas);canvas.drawColor(AppTheme.palette.surface)
        val d=resources.displayMetrics.density
        val l=43*d;val r=width-10*d;val top=34*d;val bottom=height*0.40f;val wfTop=bottom+37*d;val wfBottom=height-10*d
        if(r<=l||bottom<=top||wfBottom<=wfTop)return
        fun label(s:String,x:Float,y:Float,col:Int=AppTheme.palette.muted,size:Float=11f){paint.color=col;paint.style=Paint.Style.FILL;paint.textSize=size*d;canvas.drawText(s,x,y,paint)}
        label(source,l,19*d,AppTheme.palette.accent,11f)
        val data=spectrum
        for(k in 0..4){
            val y=top+(bottom-top)*k/4;paint.color=AppTheme.palette.stroke;canvas.drawLine(l,y,r,y,paint)
            label((maxDb-(maxDb-minDb)*k/4).toInt().toString(),3*d,y+4*d)
        }
        for(k in 0..4){val x=l+(r-l)*k/4;paint.color=AppTheme.palette.stroke;canvas.drawLine(x,top,x,bottom,paint)
            if(k%2==0){val hz=center-rate/2.0+rate*(from+span*k/4.0);val f=String.format(Locale.US,"%.3f",hz/1e6);paint.textSize=10*d;val tw=paint.measureText(f);label(f,(x-tw/2).coerceIn(l,r-tw),bottom+16*d,size=10f)}
        }
        val target=(selected-(center-rate/2.0))/rate
        if(target>=from&&target<=from+span){val mid=l+(r-l)*((target-from)/span).toFloat();paint.color=AppTheme.palette.warn;canvas.drawLine(mid,top,mid,bottom,paint)}
        var free=l
        marks.indices.sortedBy{marks[it].first}.forEach{i->val x=markX(marks[i].first);if(x>=0){
            paint.color=AppTheme.palette.good;paint.strokeWidth=1.5f*d;canvas.drawLine(x,top,x,bottom,paint);paint.strokeWidth=0f
            val name=marks[i].second.take(14);paint.textSize=11*d;val w=paint.measureText(name);val at=(x+3*d).coerceAtMost(r-w)
            // A name that would cover the previous one is left out; its line stays.
            if(at>=free){label(name,at,top+13*d,AppTheme.palette.good);free=at+w+6*d}}}
        if(data!=null) {
            val path=Path()
            val first=(from*(data.size-1)).roundToInt().coerceAtLeast(0);val last=((from+span)*(data.size-1)).roundToInt().coerceAtMost(data.lastIndex)
            fun at(i:Int)=l+(r-l)*(i/(data.size-1f)-from)/span
            for(i in first..last){
                val x=at(i);val y=bottom-(bottom-top)*((data[i]-minDb)/(maxDb-minDb)).coerceIn(0f,1f)
                if(i==first)path.moveTo(x,y) else path.lineTo(x,y)
            }
            canvas.drawPath(path,line)
            maxTrace?.let{hold->
                val p=Path();for(i in first..last){val x=at(i);val y=bottom-(bottom-top)*((hold[i]-minDb)/(maxDb-minDb)).coerceIn(0f,1f)
                    if(i==first)p.moveTo(x,y)else p.lineTo(x,y)}
                val old=line.color;line.color=AppTheme.palette.warn;canvas.drawPath(p,line);line.color=old
            }
            val k=((selected-(center-rate/2.0))*count/rate).roundToInt().coerceIn(0,count-1)
            label("%.1f dBFS • FFT Δ %.0f Hz".format(data[k],rate/count.toDouble()),l,top-5*d,size=10f)
        }else label("Pornește recepția sau modul DEMO",l+8*d,top+25*d)
        label("WATERFALL  ·  timp ↓",l,wfTop-6*d)
        paint.isFilterBitmap=false;val a0=from.coerceIn(0f,1f);val a1=(from+span).coerceIn(0f,1f)
        if(a1-a0>.002f)canvas.drawBitmap(waterfall,Rect((a0*count).toInt(),0,(a1*count).toInt().coerceIn(1,count),depth),RectF(l+(r-l)*(a0-from)/span,wfTop,l+(r-l)*(a1-from)/span,wfBottom),paint)
        paint.color=AppTheme.palette.stroke;paint.style=Paint.Style.STROKE;canvas.drawRect(l,wfTop,r,wfBottom,paint);paint.style=Paint.Style.FILL
    }
}
