package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.*
import android.util.LruCache
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import kotlin.math.*

data class AprsMapPoint(val key:String,val label:String,val pos:AprsPosition,val source:String,val time:Long,val own:Boolean=false,val trail:List<AprsPosition> = emptyList(),val tint:Int?=null){
    companion object{
        fun key(p:AprsPacket):String=when{
            p.info.startsWith(";")&&p.info.length>10->p.source+"/O/"+p.info.substring(1,10).trim()
            p.info.startsWith(")")&&itemEnd(p.info) in 2..10->p.source+"/I/"+p.info.substring(1,itemEnd(p.info))
            else->p.source
        }
        private fun itemEnd(info:String)=info.indexOfFirst{it=='!'||it=='_'}
        fun deleted(p:AprsPacket)=p.info.startsWith(";")&&p.info.getOrNull(10)=='_' ||
            p.info.startsWith(")")&&p.info.getOrNull(itemEnd(p.info))=='_'
        fun label(p:AprsPacket):String=key(p).let{if(it==p.source)p.source else it.substringAfterLast('/')+" ("+p.source+")"}
    }
}
object AprsMercator{
    fun x(lon:Double)=(lon+180.0)/360.0
    fun y(lat:Double):Double{
        val r=Math.toRadians(lat.coerceIn(-85.05112878,85.05112878))
        return ((1.0-ln(tan(r)+1.0/cos(r))/Math.PI)/2.0).coerceIn(0.0,1.0)
    }
    fun lon(x:Double)=x*360.0-180.0
    fun lat(y:Double)=Math.toDegrees(atan(sinh(Math.PI*(1-2*y))))
    fun wrap(x:Double)=x-floor(x)
    fun diff(x:Double,center:Double):Double{val d=x-center;return d-round(d)}
}
/** The built-in map is always drawn first; OpenStreetMap details come over it when allowed.
 * Only the visible viewport is requested, using HTTPS, identifying UA and a bounded
 * cache respecting response freshness/conditional revalidation. No offline downloads. */
class AprsMapView(context:Context,private val select:(AprsMapPoint)->Unit={},online:Boolean=true,private val limit:Int=200):View(context){
    /** When false no request leaves the phone and only the built-in map is drawn. */
    var online=online;set(value){field=value;invalidate()}
    private data class Tile(val z:Int,val x:Int,val y:Int){val name get()="${z}_${x}_${y}"}
    private data class Entry(val image:Bitmap,val expires:Long)
    private val cache=object:LruCache<Tile,Entry>(32*1024*1024){override fun sizeOf(key:Tile,value:Entry)=value.image.byteCount}
    private val disk=File(context.cacheDir,"aprs-osm-tiles").apply{mkdirs()}
    private val pool=ThreadPoolExecutor(2,2,20,TimeUnit.SECONDS,ArrayBlockingQueue(24))
    private val pending=hashSetOf<Tile>()
    private val retry=hashMapOf<Tile,Long>()
    private val failures=hashMapOf<Tile,Int>()
    @Volatile private var trouble="";private var told=false
    @Volatile private var visibleKeys:Set<Tile> = emptySet()
    @Volatile private var closed=false
    private val density=resources.displayMetrics.density
    private val tilePx=256.0*density
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    /** Distance circles in kilometres, the antenna beam (direction, width, length) and one direct line, drawn under the stations. */
    class Overlay(val center:Pair<Double,Double>,val rings:List<Double>,val beam:Triple<Double,Double,Double>?=null,val to:Pair<Double,Double>?=null,val lines:List<Triple<Double,Double,Int>> = emptyList())
    var overlay:Overlay?=null;set(value){field=value;invalidate()}
    /** Coloured squares under the stations, each with a sign, so that the meaning does not depend on colours. */
    var areas:List<AprsArea> = emptyList();set(value){field=value;if(!fitted&&value.isNotEmpty()&&width>0)fit();invalidate()}
    /** A touch away from stations and tracks gives the latitude and longitude. */
    var tap:((Double,Double)->Unit)?=null
    /** A long press gives the latitude and longitude under the finger. */
    var hold:((Double,Double)->Unit)?=null
    /** The touched place of a track: station and position in its track. */
    private var touched:Pair<String,Int>?=null
    val onTrack get()=touched!=null
    /** The station card takes a part of the map; the touched place must stay in what remains. */
    private fun keepTouched(){touched?.let{(k,i)->points.firstOrNull{it.key==k}?.trail?.getOrNull(i)?.let{t->cx=AprsMercator.x(t.lon);cy=AprsMercator.y(t.lat);invalidate()}}}
    private fun lineOf(p:AprsMapPoint)=p.trail.map{t->(width/2.0+AprsMercator.diff(AprsMercator.x(t.lon),cx)*world).toFloat() to (height/2.0+(AprsMercator.y(t.lat)-cy)*world).toFloat()}
    private var cx=AprsMercator.x(25.0);private var cy=AprsMercator.y(45.9)
    private var zoom=6
    private var points:List<AprsMapPoint> = emptyList()
    private var selected:String?=null
    private var fitted=false
    private var scaleAccum=1f
    private val world get()=tilePx*(1 shl zoom)
    private val load=Runnable{if(!closed&&isAttachedToWindow&&online)for(t in visibleKeys)request(t)}
    init{BaseMap.load(context){post{invalidate()}}}
    private val pinch=ScaleGestureDetector(context,object:ScaleGestureDetector.SimpleOnScaleGestureListener(){
        override fun onScaleBegin(detector:ScaleGestureDetector):Boolean{scaleAccum=1f;return true}
        override fun onScale(detector:ScaleGestureDetector):Boolean{
            scaleAccum*=detector.scaleFactor
            if(scaleAccum>1.35f){zoomAt(1,detector.focusX,detector.focusY);scaleAccum=1f}
            if(scaleAccum<.74f){zoomAt(-1,detector.focusX,detector.focusY);scaleAccum=1f}
            return true
        }
    })
    private val gesture=GestureDetector(context,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onScroll(e1:MotionEvent?,e2:MotionEvent,dx:Float,dy:Float):Boolean{
            if(!pinch.isInProgress){cx=AprsMercator.wrap(cx+dx/world);cy=(cy+dy/world).coerceIn(0.0,1.0);fitted=true;invalidate()}
            return true
        }
        override fun onLongPress(e:MotionEvent){val f=hold?:return;performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);give(e,f)}
        override fun onDoubleTap(e:MotionEvent):Boolean{zoomAt(1,e.x,e.y);return true}
        override fun onSingleTapConfirmed(e:MotionEvent):Boolean{
            val p=points.minByOrNull{(screenX(it)-e.x).pow(2)+(screenY(it)-e.y).pow(2)}
            if(p!=null&&hypot(screenX(p)-e.x,screenY(p)-e.y)<=32*density){selected=p.key;touched=null;select(p);invalidate()}
            // Away from every symbol, the nearest track within a finger width answers.
            else points.filter{it.trail.size>1}.mapNotNull{q->AprsTrack.nearest(lineOf(q),e.x,e.y){i->q.trail[i].start}?.let{q to it}}.minByOrNull{it.second.first}?.takeIf{it.second.first<=20*density}.let{h->if(h!=null){val(q,hit)=h;selected=q.key;touched=q.key to hit.second;select(q);invalidate()} else tap?.let{f->give(e,f)}}
            performClick();return true
        }
    })
    private fun give(e:MotionEvent,f:(Double,Double)->Unit)=f(AprsMercator.lat((cy+(e.y-height/2.0)/world).coerceIn(0.0,1.0)),AprsMercator.lon(AprsMercator.wrap(cx+(e.x-width/2.0)/world)))
    override fun performClick():Boolean{super.performClick();return true}
    override fun onTouchEvent(event:MotionEvent):Boolean{
        parent?.requestDisallowInterceptTouchEvent(true)
        pinch.onTouchEvent(event);gesture.onTouchEvent(event)
        if(event.actionMasked==MotionEvent.ACTION_UP||event.actionMasked==MotionEvent.ACTION_CANCEL)parent?.requestDisallowInterceptTouchEvent(false)
        return true
    }
    fun setPoints(values:List<AprsMapPoint>){
        points=values.filter{it.pos.lat.isFinite()&&it.pos.lon.isFinite()&&it.pos.lat in -90.0..90.0&&it.pos.lon in -180.0..180.0}.takeLast(limit+1)
        if(!fitted&&points.isNotEmpty()&&width>0)fit()
        invalidate()
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){super.onSizeChanged(w,h,oldw,oldh);keepTouched();if(!fitted&&(points.isNotEmpty()||areas.isNotEmpty()))fit()}
    fun fit()=fit(points.map{it.pos}+areas.flatMap{listOf(AprsPosition(it.south,it.west,'/','.'),AprsPosition(it.north,it.east,'/','.'))})
    /** Brings the whole observed track of a station on the screen; false when it has a single position. */
    fun fitTrail(key:String):Boolean{val p=points.firstOrNull{it.key==key}?:return false;if(p.trail.size<2)return false;selected=key;fit(p.trail);return true}
    /** Brings all the given positions on the screen. */
    fun fitTo(places:List<Pair<Double,Double>>)=fit(places.map{AprsPosition(it.first,it.second,'/','.')})
    private fun fit(at:List<AprsPosition>){
        if(at.isEmpty()){invalidate();return}
        val ref=AprsMercator.x(at.first().lon)
        val xs=at.map{ref+AprsMercator.diff(AprsMercator.x(it.lon),ref)}
        val ys=at.map{AprsMercator.y(it.lat)}
        cx=AprsMercator.wrap((xs.minOrNull()!!+xs.maxOrNull()!!)/2)
        cy=(ys.minOrNull()!!+ys.maxOrNull()!!)/2
        val sx=(xs.maxOrNull()!!-xs.minOrNull()!!).coerceAtLeast(.0001)
        val sy=(ys.maxOrNull()!!-ys.minOrNull()!!).coerceAtLeast(.0001)
        zoom=floor(log2(min((width*.74).coerceAtLeast(1.0)/(tilePx*sx),(height*.74).coerceAtLeast(1.0)/(tilePx*sy)))).toInt().coerceIn(2,15)
        if(at.size==1)zoom=12
        fitted=true;invalidate()
    }
    fun show(key:String):Boolean{
        val p=points.firstOrNull{it.key==key}?:return false
        selected=key;cx=AprsMercator.wrap(AprsMercator.x(p.pos.lon));cy=AprsMercator.y(p.pos.lat);zoom=max(zoom,10);fitted=true;invalidate();return true
    }
    /** Mouse wheel zoom for DeX, at the pointer. */
    override fun onGenericMotionEvent(event:MotionEvent):Boolean{
        if(event.actionMasked==MotionEvent.ACTION_SCROLL){
            val v=event.getAxisValue(MotionEvent.AXIS_VSCROLL);if(v!=0f){zoomAt(if(v>0)1 else -1,event.x,event.y);return true}
        }
        return super.onGenericMotionEvent(event)
    }
    fun centerOwn():Boolean{
        val p=points.lastOrNull{it.own}?:return false
        cx=AprsMercator.wrap(AprsMercator.x(p.pos.lon));cy=AprsMercator.y(p.pos.lat);zoom=max(zoom,13);fitted=true;invalidate();return true
    }
    fun zoomBy(delta:Int)=zoomAt(delta,width/2f,height/2f)
    private fun zoomAt(delta:Int,px:Float,py:Float){
        val before=world
        val x=cx+(px-width/2.0)/before;val y=cy+(py-height/2.0)/before
        zoom=(zoom+delta).coerceIn(2,17)
        cx=AprsMercator.wrap(x-(px-width/2.0)/world);cy=(y-(py-height/2.0)/world).coerceIn(0.0,1.0)
        fitted=true;invalidate()
    }
    private fun screenX(p:AprsMapPoint)=(width/2.0+AprsMercator.diff(AprsMercator.x(p.pos.lon),cx)*world).toFloat()
    private fun screenY(p:AprsMapPoint)=(height/2.0+(AprsMercator.y(p.pos.lat)-cy)*world).toFloat()
    override fun onDraw(c:Canvas){
        val n=1 shl zoom;val left=cx*world-width/2.0;val top=cy*world-height/2.0
        val x0=floor(left/tilePx).toInt();val x1=floor((left+width-1)/tilePx).toInt()
        val y0=floor(top/tilePx).toInt();val y1=floor((top+height-1)/tilePx).toInt()
        val visible=linkedSetOf<Tile>();var drawn=0
        if(online)for(ty in y0..y1)if(ty in 0 until n)for(tx in x0..x1)visible.add(Tile(zoom,Math.floorMod(tx,n),ty))
        // The built-in map is skipped only when details cover the whole view.
        if(visible.isEmpty()||y0<0||y1>=n||visible.any{cache.get(it)==null}){val d=BaseMap.data;if(d==null)c.drawColor(AppTheme.palette.surface2) else BaseMap.draw(c,d,cx,cy,world,zoom,width,height,density,paint)}
        if(online)for(ty in y0..y1)if(ty in 0 until n)for(tx in x0..x1){
            val t=Tile(zoom,Math.floorMod(tx,n),ty)
            val x=(tx*tilePx-left).toFloat();val y=(ty*tilePx-top).toFloat();val to=RectF(x,y,x+tilePx.toFloat(),y+tilePx.toFloat());val b=cache.get(t)?.image
            if(b!=null){c.drawBitmap(b,null,to,paint);drawn++}
            else for(up in 1..3){if(zoom-up<2)break
                // Until the exact tile arrives, the part of a coarser one already downloaded is enlarged.
                val a=cache.get(Tile(zoom-up,t.x shr up,t.y shr up))?.image?:continue;val part=1 shl up;val s=a.width/part;if(s<1)break;val ox=(t.x and(part-1))*s;val oy=(t.y and(part-1))*s
                c.drawBitmap(a,Rect(ox,oy,ox+s,oy+s),to,paint);drawn++;break}
        }
        if(visible!=visibleKeys){visibleKeys=visible;removeCallbacks(load);postDelayed(load,200)}
        val missing=visible.any{cache.get(it)==null}
        val note=if(!online||!missing)"" else if(trouble.isEmpty())"Se încarcă detaliile" else "Fără detalii: $trouble"
        if(note.isNotEmpty()){paint.textSize=12*density;val w=paint.measureText(note);paint.color=0xe9101c27.toInt();c.drawRoundRect(RectF(8*density,height-44*density,w+20*density,height-22*density),6*density,6*density,paint);paint.color=Color.WHITE;c.drawText(note,14*density,height-29*density,paint)}
        if(areas.isNotEmpty())drawAreas(c)
        overlay?.let{drawOverlay(c,it)}
        for(p in points)if(p.trail.size>1){
            val path=Path();p.trail.forEachIndexed{i,t->
                val x=(width/2.0+AprsMercator.diff(AprsMercator.x(t.lon),cx)*world).toFloat();val y=(height/2.0+(AprsMercator.y(t.lat)-cy)*world).toFloat()
                if(i==0||t.start)path.moveTo(x,y)else path.lineTo(x,y)}
            paint.style=Paint.Style.STROKE;paint.strokeJoin=Paint.Join.ROUND
            paint.color=Color.BLACK;paint.strokeWidth=(if(p.key==selected)6f else 4f)*density;c.drawPath(path,paint)
            paint.color=if(p.own)0xff64a9ff.toInt() else if(p.source=="RF")0xffffbd5b.toInt() else 0xff25b987.toInt();paint.strokeWidth=(if(p.key==selected)3.5f else 2f)*density;c.drawPath(path,paint)
            paint.style=Paint.Style.FILL
        }
        val now=System.currentTimeMillis();val labelBoxes=mutableListOf<RectF>()
        touched?.let{(k,i)->val p=points.firstOrNull{it.key==k};val at=p?.let{lineOf(it).getOrNull(i)};if(p!=null&&at!=null){val(x,y)=at;paint.color=Color.BLACK;c.drawCircle(x,y,7*density,paint);paint.color=Color.WHITE;c.drawCircle(x,y,5*density,paint)
            paint.textSize=12*density;val a=p.label.take(35);val b=AprsTrack.point(p.trail,i,now);val w=max(paint.measureText(a),paint.measureText(b))+14*density;val l=(x-w/2).coerceIn(4*density,max(4*density,width-w-4*density));val t=if(y>60*density)y-50*density else y+12*density
            val r=RectF(l,t,l+w,t+38*density);paint.color=0xf0101c27.toInt();c.drawRoundRect(r,6*density,6*density,paint);paint.color=Color.WHITE;paint.isFakeBoldText=true;c.drawText(a,l+7*density,t+15*density,paint);paint.isFakeBoldText=false;c.drawText(b,l+7*density,t+31*density,paint);labelBoxes.add(r)}}
        for(p in points.sortedWith(compareBy<AprsMapPoint>{it.own}.thenBy{it.key==selected})){
            val x=screenX(p);val y=screenY(p)
            if(x !in -20f..(width+20f)||y !in -20f..(height+20f))continue
            // Far out only dots fit; closer the APRS symbol is drawn. Stations silent for over an hour are dimmed.
            val icon=p.own||p.key==selected||zoom>=8
            val radius=(if(!icon)5f else if(p.own||p.key==selected)14f else 11f)*density
            val old=!p.own&&p.key!=selected&&now-p.time>3_600_000L;val layer=if(old)c.saveLayerAlpha(x-radius*2,y-radius*2,x+radius*2,y+radius*2,120) else 0
            p.pos.course?.takeIf{icon&&(p.pos.speedKnots?:0)>0}?.let{d->
                c.save();c.rotate(d.toFloat(),x,y);val q=Path();q.moveTo(x,y-radius-8*density);q.lineTo(x-5*density,y-radius+density);q.lineTo(x+5*density,y-radius+density);q.close();paint.color=Color.BLACK;c.drawPath(q,paint);c.restore()}
            paint.color=Color.BLACK;c.drawCircle(x,y,radius+1.5f*density,paint)
            paint.color=p.tint?:when{p.own->0xff64a9ff.toInt();p.source=="RF"->0xffffbd5b.toInt();else->0xff25b987.toInt()}
            c.drawCircle(x,y,radius,paint)
            if(icon){paint.color=0xff0b141b.toInt();AprsGlyph.draw(c,p.pos.table,p.pos.symbol,x,y,radius*.82f,paint)}
            if(old)c.restoreToCount(layer)
            if(p.own||p.key==selected||zoom>=10){
                paint.textSize=11*density;val label=p.label.take(35)
                val w=paint.measureText(label)
                val rect=RectF(x+radius+2*density,y-15*density,x+radius+w+10*density,y+3*density)
                if(p.own||p.key==selected||labelBoxes.none{RectF.intersects(it,rect)}){
                    paint.color=0xe9101c27.toInt();c.drawRoundRect(rect,3*density,3*density,paint)
                    paint.color=Color.WHITE;c.drawText(label,rect.left+3*density,y-2*density,paint);labelBoxes.add(rect)
                }
            }
        }
        // Attribution is also provided as a clickable label in the enclosing map dialog.
        paint.textSize=11*density
        val attr=if(drawn>0)"© OpenStreetMap contributors" else "Natural Earth"
        val aw=paint.measureText(attr)+10*density
        paint.color=0xe9101c27.toInt();c.drawRect(width-aw,height-18*density,width.toFloat(),height.toFloat(),paint)
        paint.color=Color.WHITE;c.drawText(attr,width-aw+5*density,height-4*density,paint)
    }
    private fun drawAreas(c:Canvas){
        for(q in areas){
            val l=(width/2.0+AprsMercator.diff(AprsMercator.x(q.west),cx)*world).toFloat();val r=l+((q.east-q.west)/360*world).toFloat();val t=(height/2.0+(AprsMercator.y(q.north)-cy)*world).toFloat();val b=(height/2.0+(AprsMercator.y(q.south)-cy)*world).toFloat()
            if(r<0||l>width||b<0||t>height)continue
            // From far away a square is still a visible dot.
            val grow=max(0f,(4*density-(r-l))/2);val box=RectF(l-grow,t-grow,r+grow,b+grow);val colour=when(q.level){AprsArea.Level.HEARD->0x1f9e78;AprsArea.Level.SOMETIMES->0xe8a02c;AprsArea.Level.SILENT->0xd84a4a;AprsArea.Level.FEW->0x7b8794}
            paint.style=Paint.Style.FILL;paint.color=colour or(0x78 shl 24);c.drawRect(box,paint);paint.style=Paint.Style.STROKE;paint.strokeWidth=density;paint.color=colour or(0xff shl 24);c.drawRect(box,paint);paint.style=Paint.Style.FILL
            if(r-l>=18*density){paint.textSize=min(20*density,(r-l)*.6f);paint.isFakeBoldText=true;val s=q.level.mark;val x=(l+r)/2-paint.measureText(s)/2;val y=(t+b)/2+paint.textSize*.35f;paint.color=Color.WHITE;paint.style=Paint.Style.STROKE;paint.strokeWidth=3*density;c.drawText(s,x,y,paint);paint.style=Paint.Style.FILL;paint.color=0xff101c27.toInt();c.drawText(s,x,y,paint);paint.isFakeBoldText=false}
        }
    }
    private fun drawOverlay(c:Canvas,o:Overlay){
        fun at(q:Pair<Double,Double>)=PointF((width/2.0+AprsMercator.diff(AprsMercator.x(q.second),cx)*world).toFloat(),(height/2.0+(AprsMercator.y(q.first)-cy)*world).toFloat())
        fun point(az:Double,km:Double)=at(Terrain.away(o.center,az,km))
        val me=at(o.center)
        // Long links follow the great circle; a jump over the edge of the map starts a new piece.
        for((y,x,colour)in o.lines){val az=AprsGeo.bearing(o.center.first,o.center.second,y,x);val km=AprsProtocol.distance(o.center.first,o.center.second,y,x);val n=(km/250).toInt().coerceIn(2,48);val q=Path();var last=me.x;q.moveTo(me.x,me.y)
            for(i in 1..n){val z=point(az,km*i/n);if(abs(z.x-last)>world/2)q.moveTo(z.x,z.y)else q.lineTo(z.x,z.y);last=z.x};paint.style=Paint.Style.STROKE;paint.strokeWidth=(if(o.lines.size==1)3f else 1.4f)*density;paint.color=if(o.lines.size==1)colour else(colour and 0xffffff)or(0xa0 shl 24);c.drawPath(q,paint)}
        o.beam?.let{(az,w,km)->val q=Path();q.moveTo(me.x,me.y);for(i in 0..24){val z=point(az-w/2+w*i/24,km);q.lineTo(z.x,z.y)};q.close();paint.style=Paint.Style.FILL;paint.color=0x5525b987;c.drawPath(q,paint);paint.style=Paint.Style.STROKE;paint.strokeWidth=1.5f*density;paint.color=0xff0b7a57.toInt();c.drawPath(q,paint)}
        paint.style=Paint.Style.STROKE;paint.strokeWidth=1.6f*density
        for(r in o.rings){val q=Path();for(i in 0..72){val z=point(i*5.0,r);if(i==0)q.moveTo(z.x,z.y)else q.lineTo(z.x,z.y)};paint.color=0xff2f6fd0.toInt();c.drawPath(q,paint)}
        o.to?.let{t->val z=at(t);paint.color=Color.BLACK;paint.strokeWidth=4.5f*density;c.drawLine(me.x,me.y,z.x,z.y,paint);paint.color=0xffffffff.toInt();paint.strokeWidth=2.2f*density;c.drawLine(me.x,me.y,z.x,z.y,paint)}
        paint.style=Paint.Style.FILL;paint.textSize=11*density
        for(r in o.rings){val z=point(0.0,r);val s=Terrain.km(r);val w=paint.measureText(s);paint.color=0xe9101c27.toInt();c.drawRoundRect(RectF(z.x-w/2-4*density,z.y-8*density,z.x+w/2+4*density,z.y+7*density),4*density,4*density,paint);paint.color=Color.WHITE;c.drawText(s,z.x-w/2,z.y+4*density,paint)}
    }
    private fun request(t:Tile){
        val now=System.currentTimeMillis()
        if(closed||t !in visibleKeys||cache.get(t)?.let{it.expires>now}==true||t in pending||(retry[t]?:0)>now)return
        if(pending.size>=24)return
        pending.add(t)
        try{pool.execute{
            var entry:Entry?=null
            if(!closed&&t in visibleKeys)entry=runCatching{readTile(t)}.onFailure{trouble=when(it){is java.net.UnknownHostException->"fără internet";is java.net.SocketTimeoutException->"serverul nu răspunde";else->"conexiune întreruptă"}}.getOrNull()
            post{
                pending.remove(t)
                if(!closed){
                    val result=entry;if(result!=null){cache.put(t,result);retry.remove(t);failures.remove(t);trouble=""} else if(t in visibleKeys){
                        // Tried again by itself: after 4, 15 and then every 60 seconds.
                        val k=failures[t]?:0;failures[t]=k+1;val wait=if(k==0)4_000L else if(k==1)15_000L else 60_000L;retry[t]=System.currentTimeMillis()+wait;removeCallbacks(load);postDelayed(load,wait+100)
                        if(retry.size>400)retry.keys.first().let{retry.remove(it);failures.remove(it)}
                        if(!told&&trouble.isNotEmpty()){told=true;AppLog.event(context,"HARTĂ","Detaliile OpenStreetMap nu se descarcă: $trouble")}}
                    invalidate()
                    // Drain remaining currently visible tiles only.
                    visibleKeys.forEach{request(it)}
                }
            }
        }}catch(_:Exception){pending.remove(t)}
    }
    private fun readTile(t:Tile):Entry?{
        val f=File(disk,t.name+".png");val meta=File(disk,t.name+".json")
        val m=runCatching{JSONObject(meta.readText())}.getOrDefault(JSONObject())
        val old=if(f.isFile)BitmapFactory.decodeFile(f.path) else null
        val expires=m.optLong("expires")
        val now=System.currentTimeMillis()
        if(old!=null&&expires>now){f.setLastModified(now);return Entry(old,expires)}
        val conn=URL("https://tile.openstreetmap.org/${t.z}/${t.x}/${t.y}.png").openConnection() as HttpURLConnection
        conn.connectTimeout=6000;conn.readTimeout=6000;conn.instanceFollowRedirects=false
        conn.setRequestProperty("User-Agent","RadioIoTControlCenter/0.11 (+https://github.com/YO4VLS/radio-iot-control-center)")
        conn.setRequestProperty("Accept","image/png")
        if(old!=null){m.optString("etag").takeIf{it.isNotBlank()}?.let{conn.setRequestProperty("If-None-Match",it)}
            m.optString("modified").takeIf{it.isNotBlank()}?.let{conn.setRequestProperty("If-Modified-Since",it)}}
        try{
            val code=conn.responseCode
            if(code!=200&&code!=304){trouble="serverul a răspuns $code"}
            if(code!=200&&code!=304)return old?.let{Entry(it,now+60_000L)}
            val cc=conn.getHeaderField("Cache-Control").orEmpty()
            val seconds=Regex("max-age=(\\d+)",RegexOption.IGNORE_CASE).find(cc)?.groupValues?.get(1)?.toLongOrNull()
            val exp=when{
                cc.contains("no-cache",true)||cc.contains("no-store",true)->now
                seconds!=null->now+seconds.coerceIn(0,30*86400)*1000L
                conn.expiration>now->conn.expiration
                else->now+7*86400_000L
            }
            val image:Bitmap
            if(code==304)image=old?:return null
            else{
                val buffer=java.io.ByteArrayOutputStream()
                conn.inputStream.use{input->val bytes=ByteArray(8192);while(true){val k=input.read(bytes);if(k<0)break;if(buffer.size()+k>1024*1024)return null;buffer.write(bytes,0,k)}}
                val data=buffer.toByteArray()
                val options=BitmapFactory.Options().apply{inJustDecodeBounds=true};BitmapFactory.decodeByteArray(data,0,data.size,options)
                if(options.outWidth !in 1..512||options.outHeight !in 1..512)return null
                image=BitmapFactory.decodeByteArray(data,0,data.size)?:return null
                if(!cc.contains("no-store",true)){
                    runCatching{val tmp=File(disk,t.name+".tmp");tmp.writeBytes(data);tmp.renameTo(f)}
                }
            }
            if(!cc.contains("no-store",true)){
                runCatching{meta.writeText(JSONObject().put("expires",exp).put("etag",conn.getHeaderField("ETag")?:m.optString("etag"))
                    .put("modified",conn.getHeaderField("Last-Modified")?:m.optString("modified")).toString());f.setLastModified(now);trimDisk()}
            }else{f.delete();meta.delete()}
            // Prevent repeat requests within a single visible rendering even with no-cache.
            return Entry(image,max(exp,now+60_000L))
        }finally{conn.disconnect()}
    }
    private fun trimDisk(){
        val files=disk.listFiles{f->f.extension=="png"}?.sortedBy{it.lastModified()}?:return
        var size=files.sumOf{it.length()};for(f in files){if(size<=64L*1024*1024)break;size-=f.length();f.delete();File(disk,f.nameWithoutExtension+".json").delete()}
    }
    fun close(){closed=true;visibleKeys=emptySet();removeCallbacks(load);pool.shutdownNow();cache.evictAll()}
    override fun onDetachedFromWindow(){if(!PageKeep.moving)close();super.onDetachedFromWindow()}
}
