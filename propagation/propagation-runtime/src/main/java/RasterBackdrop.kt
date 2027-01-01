package ro.radioiot.propagationlab

import ro.radioiot.propagation.runtime.PropagationRuntime
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import ro.radioiot.propagation.terrain.OsmViewport
import ro.radioiot.propagation.terrain.WebTile
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Same standard OSM XYZ tiles as APRS, with explicit consent and only visible requests.
 * Natural Earth remains the background under unavailable tiles. Overlay never depends on network. */
internal class RasterBackdrop(
    private val cacheDir:File,
    private val invalidate:()->Unit,
    private val notify:(String)->Unit
) {
    private val ui=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private var running:Future<*>?=null
    private var debounce:Runnable?=null
    private var epoch=0L
    private var plan:List<WebTile> = emptyList()
    private val cache=object:LruCache<WebTile,Bitmap>(32*1024*1024) {
        override fun sizeOf(key:WebTile,value:Bitmap)=value.byteCount
    }
    private var closed=false
    var online=false
        private set
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val userAgent=PropagationRuntime.host?.userAgent ?:
        "RadioPropagationLab/${PropagationRuntime.VERSION} (+https://github.com/YO4VLS/radio-propagation-lab)"
    private data class CacheMeta(val expires:Long,val etag:String,val modified:String)
    private fun canonical(t:WebTile)=WebTile(t.z,t.wrappedX,t.y)

    fun setOnline(enabled:Boolean) {
        if(closed) return
        epoch++
        running?.cancel(true)
        debounce?.let(ui::removeCallbacks)
        debounce=null
        online=enabled
        plan=emptyList()
        if(!enabled) cache.evictAll()
        notify(if(enabled) "OpenStreetMap • se încarcă" else "Hartă de bază • offline")
        invalidate()
    }
    fun close() {
        closed=true
        epoch++
        debounce?.let(ui::removeCallbacks)
        running?.cancel(true)
        worker.shutdownNow()
        cache.evictAll()
    }
    fun retry() { if(online) setOnline(true) }

    /** Draw every available tile immediately and use exact parent tiles while loading.
     * Always draw all overlays afterwards, even when some tiles are missing. */
    fun draw(canvas:Canvas,v:OsmViewport,z:Int):Int {
        if(!online || closed) return 0
        val visible=v.visible(z)
        val wanted=visible.map(::canonical).distinct()
        if(wanted!=plan) {
            plan=wanted
            val token=++epoch
            running?.cancel(true)
            debounce?.let(ui::removeCallbacks)
            val missing=wanted.filter { cache.get(it)==null }
            val task=Runnable {
                if(token!=epoch || closed) return@Runnable
                if(missing.isEmpty()) { notify("OpenStreetMap • Z$z"); return@Runnable }
                notify("OpenStreetMap • se încarcă")
                running=worker.submit {
                    for(tile in missing) {
                        if(Thread.currentThread().isInterrupted) return@submit
                        val bitmap=runCatching { fetch(tile) }.getOrNull()
                        if(bitmap!=null) ui.post {
                            if(token==epoch && !closed) {
                                cache.put(tile,bitmap)
                                invalidate()
                            }
                        }
                    }
                    ui.post {
                        if(token==epoch && !closed) {
                            notify(if(wanted.all { cache.get(it)!=null }) "OpenStreetMap • Z$z"
                                else "OpenStreetMap • detalii incomplete")
                            invalidate()
                        }
                    }
                }
            }
            debounce=task
            ui.postDelayed(task,200)
        }
        var drawn=0
        for(tile in visible) {
            val b=v.tileBounds(tile)
            val dst=RectF(b[0].toFloat(),b[1].toFloat(),b[2].toFloat(),b[3].toFloat())
            val exact=cache.get(canonical(tile))
            if(exact!=null) { canvas.drawBitmap(exact,null,dst,paint); drawn++; continue }
            for(up in 1..3) {
                if(tile.z-up<2) break
                val x=tile.wrappedX; val y=tile.y
                val parent=cache.get(WebTile(tile.z-up,x shr up,y shr up)) ?: continue
                val parts=1 shl up
                val size=parent.width/parts
                if(size<1) break
                val ox=(x and (parts-1))*size; val oy=(y and (parts-1))*size
                canvas.drawBitmap(parent,Rect(ox,oy,ox+size,oy+size),dst,paint)
                drawn++; break
            }
        }
        return drawn
    }
    private fun readBounded(connection:HttpURLConnection):ByteArray {
        require(connection.contentLength<2_000_000)
        return connection.inputStream.use { input ->
            val out=java.io.ByteArrayOutputStream()
            val buffer=ByteArray(8192)
            while(true) {
                if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
                val n=input.read(buffer)
                if(n<0) break
                require(out.size()+n<=2_000_000)
                out.write(buffer,0,n)
            }
            out.toByteArray()
        }
    }
    private fun decode(bytes:ByteArray):Bitmap? {
        val options=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
        if(options.outWidth !in 128..1024 || options.outHeight!=options.outWidth) return null
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size)
    }
    private fun fetch(tile:WebTile):Bitmap? {
        val name="${tile.z}-${tile.wrappedX}-${tile.y}"
        val file=File(cacheDir,"$name.img")
        val info=File(cacheDir,"$name.json")
        val meta=if(file.isFile && info.isFile) runCatching {
            val json=JSONObject(info.readText())
            CacheMeta(json.getLong("expires"),json.optString("etag"),json.optString("modified"))
        }.getOrNull() else null
        fun cached()=runCatching { if(file.length() in 1L..2_000_000L) decode(file.readBytes()) else null }.getOrNull()
        if(meta!=null && meta.expires>System.currentTimeMillis()) cached()?.let { return it }
        val url="https://tile.openstreetmap.org/${tile.z}/${tile.wrappedX}/${tile.y}.png"
        val connection=URL(url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects=false
        connection.connectTimeout=6000; connection.readTimeout=6000
        connection.setRequestProperty("User-Agent",userAgent)
        connection.setRequestProperty("Accept","image/png,image/jpeg,image/webp")
        meta?.etag?.takeIf { it.isNotBlank() }?.let { connection.setRequestProperty("If-None-Match",it) }
        meta?.modified?.takeIf { it.isNotBlank() }?.let { connection.setRequestProperty("If-Modified-Since",it) }
        try {
            val code=connection.responseCode
            if(code!=200 && code!=304) return null
            val bytes=if(code==304) null else readBounded(connection)
            val bitmap=if(bytes==null) cached() else decode(bytes)
            if(bitmap==null) return null
            run {
                val cc=connection.getHeaderField("Cache-Control").orEmpty().lowercase(java.util.Locale.ROOT)
                if("no-store" in cc) { file.delete(); info.delete() }
                else {
                    val now=System.currentTimeMillis()
                    val maxAge=Regex("max-age=(\\d+)").find(cc)?.groupValues?.get(1)?.toLongOrNull()
                    val expiry=when {
                        "no-cache" in cc -> now
                        maxAge!=null -> now+maxAge.coerceIn(0,31536000)*1000
                        connection.expiration>0 -> connection.expiration
                        else -> now+7*24*60*60*1000L
                    }
                    // Personal device cache only; keep it bounded and obey freshness headers.
                    runCatching {
                        cacheDir.mkdirs()
                        if(bytes!=null) file.writeBytes(bytes)
                        info.writeText(JSONObject().put("expires",expiry)
                            .put("etag",connection.getHeaderField("ETag") ?: meta?.etag.orEmpty())
                            .put("modified",connection.getHeaderField("Last-Modified") ?: meta?.modified.orEmpty()).toString())
                        val files=cacheDir.listFiles().orEmpty().filter { it.extension=="img" }.sortedBy { it.lastModified() }
                        var size=files.sumOf { it.length() }
                        for(old in files) {
                            if(size<=64L*1024*1024) break
                            size-=old.length()
                            File(cacheDir,old.nameWithoutExtension+".json").delete()
                            old.delete()
                        }
                    }
                }
            }
            return bitmap
        } finally { connection.disconnect() }
    }
}
