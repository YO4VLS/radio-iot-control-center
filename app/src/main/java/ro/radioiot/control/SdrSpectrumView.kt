package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.View
import java.util.Locale
import kotlin.math.*

class SdrSpectrumView(context: Context): View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val line=Paint(Paint.ANTI_ALIAS_FLAG).apply {style=Paint.Style.STROKE;strokeWidth=1.7f;color=Color.rgb(101,223,196)}
    private val count=1024
    private val depth=120
    private val pixels=IntArray(count*depth){Color.rgb(8,13,28)}
    private val waterfall=Bitmap.createBitmap(count,depth,Bitmap.Config.ARGB_8888)
    private var spectrum:FloatArray?=null
    private var center=439075000L
    private var rate=1024000
    private var source="FĂRĂ SEMNAL"
    private val minDb=-85f
    private val maxDb=0f
    fun reset(frequency:Long, sampleRate:Int, label:String) {
        center=frequency;rate=sampleRate;source=label;spectrum=null
        pixels.fill(Color.rgb(8,13,28));waterfall.setPixels(pixels,0,count,0,0,count,depth);invalidate()
    }
    fun frame(values:FloatArray) {
        if(values.size!=count) return
        spectrum=values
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
        super.onDraw(canvas);canvas.drawColor(Color.rgb(10,17,28))
        val d=resources.displayMetrics.density
        val l=43*d;val r=width-10*d;val top=34*d;val bottom=height*0.49f;val wfTop=bottom+37*d;val wfBottom=height-10*d
        if(r<=l||bottom<=top||wfBottom<=wfTop)return
        fun label(s:String,x:Float,y:Float,col:Int=Color.rgb(157,176,190),size:Float=11f){paint.color=col;paint.style=Paint.Style.FILL;paint.textSize=size*d;canvas.drawText(s,x,y,paint)}
        label(source,l,19*d,Color.rgb(101,223,196),11f)
        val data=spectrum
        for(k in 0..4){
            val y=top+(bottom-top)*k/4;paint.color=Color.rgb(37,51,68);canvas.drawLine(l,y,r,y,paint)
            label((maxDb-(maxDb-minDb)*k/4).toInt().toString(),3*d,y+4*d)
        }
        for(k in 0..4){val x=l+(r-l)*k/4;paint.color=Color.rgb(37,51,68);canvas.drawLine(x,top,x,bottom,paint)
            if(k%2==0){val hz=center-rate/2.0+rate*k/4.0;val f=String.format(Locale.US,"%.3f",hz/1e6);paint.textSize=10*d;val tw=paint.measureText(f);label(f,(x-tw/2).coerceIn(l,r-tw),bottom+16*d,size=10f)}
        }
        val mid=(l+r)/2;paint.color=Color.rgb(78,108,124);canvas.drawLine(mid,top,mid,bottom,paint)
        if(data!=null) {
            val path=Path()
            for(i in data.indices){
                val x=l+(r-l)*i/(data.size-1);val y=bottom-(bottom-top)*((data[i]-minDb)/(maxDb-minDb)).coerceIn(0f,1f)
                if(i==0)path.moveTo(x,y) else path.lineTo(x,y)
            }
            canvas.drawPath(path,line)
        }else label("Pornește recepția sau modul DEMO",l+8*d,top+25*d)
        label("WATERFALL  ·  timp ↓",l,wfTop-6*d)
        paint.isFilterBitmap=false
        canvas.drawBitmap(waterfall,null,RectF(l,wfTop,r,wfBottom),paint)
        paint.color=Color.rgb(37,51,68);paint.style=Paint.Style.STROKE;canvas.drawRect(l,wfTop,r,wfBottom,paint);paint.style=Paint.Style.FILL
    }
}
