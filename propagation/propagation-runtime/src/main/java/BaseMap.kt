// Adapted from YO4VLS/radio-iot-control-center BaseMap.kt at df19a5bfae400a495b2cfbacc6ca39a9806286bc (Apache-2.0).
// Changes: independent namespace, neutral dark palette, no host logging or theme dependencies.
package ro.radioiot.propagationlab

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.max
import kotlin.math.min

/** One line or area of the built-in map, in Web Mercator units 0..2^23. */
internal class MapShape(val kind: Int, val zoom: Int, val xy: IntArray) {
    val x0: Int; val y0: Int; val x1: Int; val y1: Int
    init { var a = Int.MAX_VALUE; var b = Int.MAX_VALUE; var c = Int.MIN_VALUE; var d = Int.MIN_VALUE; for (i in xy.indices step 2) { a = min(a, xy[i]); c = max(c, xy[i]); b = min(b, xy[i + 1]); d = max(d, xy[i + 1]) }; x0 = a; y0 = b; x1 = c; y1 = d }
}
internal class MapLabel(val zoom: Int, val rank: Int, val x: Int, val y: Int, val name: String)
internal class MapData(val shapes: List<MapShape>, val labels: List<MapLabel>)

/** Reader of basemap.dat, written by tools/build-basemap.py. */
internal object MapFile {
    const val UNITS = 1 shl 23; const val LAND = 1; const val LAKE = 2; const val RIVER = 3; const val ROAD = 4; const val HIGHWAY = 5; const val BORDER = 6; const val COUNTY = 7; const val COAST = 8; const val LABEL = 9
    fun read(raw: InputStream): MapData {
        val d = DataInputStream(GZIPInputStream(raw, 65536).buffered(65536)); val head = ByteArray(4); d.readFully(head); require(String(head, Charsets.US_ASCII) == "RIB1") { "Hartă de bază necunoscută" }
        fun step(): Int { var v = 0; var s = 0; while (true) { val b = d.readUnsignedByte(); v = v or ((b and 127) shl s); if (b < 128) break; s += 7; require(s < 35) { "Hartă de bază deteriorată" } }; return (v ushr 1) xor -(v and 1) }
        val shapes = ArrayList<MapShape>(); val labels = ArrayList<MapLabel>()
        while (true) { val kind = d.read(); if (kind < 0) break; val zoom = d.readUnsignedByte()
            if (kind == LABEL) { val rank = d.readUnsignedByte(); val x = d.readInt(); val y = d.readInt(); val b = ByteArray(d.readUnsignedByte()); d.readFully(b); labels += MapLabel(zoom, rank, x, y, String(b, Charsets.UTF_8)); continue }
            val n = d.readInt(); require(kind in LAND..COAST && n in 2..2_000_000) { "Hartă de bază deteriorată" }; val p = IntArray(n * 2); p[0] = d.readInt(); p[1] = d.readInt()
            for (i in 1 until n) { p[2 * i] = p[2 * i - 2] + step(); p[2 * i + 1] = p[2 * i - 1] + step() }; shapes += MapShape(kind, zoom, p) }
        return MapData(shapes.sortedBy { order(it.kind) }, labels.sortedBy { it.rank })
    }
    /** Areas first, then water, then lines on top. */
    private fun order(k: Int) = when (k) { LAND -> 0; LAKE -> 1; RIVER -> 2; COAST -> 3; COUNTY -> 4; ROAD -> 5; HIGHWAY -> 6; else -> 7 }
}

/** The map that is always there: coast, borders, counties, rivers, main roads and towns, stored in the application. Needs no internet and no permission. */
internal object BaseMap {
    @Volatile var data: MapData? = null; private set
    @Volatile private var started = false; private val waiting = java.util.Collections.synchronizedSet(HashSet<() -> Unit>())
    fun load(c: Context, ready: () -> Unit) { if (data != null) { ready(); return }; waiting += ready; synchronized(this) { if (started) return; started = true }; val app = c.applicationContext
        Thread({ runCatching { data = app.assets.open("basemap.dat").use(MapFile::read) }.onFailure { started = false; android.util.Log.w("RplBaseMap", "Offline basemap unavailable") }
            synchronized(waiting) { waiting.toList().also { waiting.clear() } }.forEach { it() } }, "basemap").start() }

    private val path = Path(); private val box = RectF(); private val taken = ArrayList<RectF>()
    /** [cx], [cy]: centre as 0..1; [world]: width of the whole world in pixels. Main thread only. */
    fun draw(c: Canvas, d: MapData, cx: Double, cy: Double, world: Double, zoom: Int, w: Int, h: Int, density: Float, p: Paint) {
        val light = false; val k = world / MapFile.UNITS; val halfW = w / 2.0; val halfH = h / 2.0
        c.drawColor(if (light) 0xffb9d6e8.toInt() else 0xff14222c.toInt()); p.pathEffect = null
        val left = (cx * world - halfW) / k; val right = (cx * world + halfW) / k; val top = (cy * world - halfH) / k; val bottom = (cy * world + halfH) / k
        // The world repeats sideways, so a view over the date line shows both ends.
        for (turn in -1..1) { val o = turn * MapFile.UNITS.toDouble(); if (right < o || left > o + MapFile.UNITS) continue
            for (s in d.shapes) { if (s.zoom > zoom || s.x1 + o < left || s.x0 + o > right || s.y1 < top || s.y0 > bottom) continue
                path.rewind(); val v = s.xy; var lx = Float.NaN; var ly = Float.NaN; val area = s.kind == MapFile.LAND || s.kind == MapFile.LAKE
                for (i in v.indices step 2) { val x = ((v[i] + o) * k - cx * world + halfW).toFloat(); val y = (v[i + 1] * k - cy * world + halfH).toFloat()
                    if (i == 0) path.moveTo(x, y) else if (i < v.size - 2 && kotlin.math.abs(x - lx) < density && kotlin.math.abs(y - ly) < density) continue else path.lineTo(x, y); lx = x; ly = y }
                // Without smoothing the cells of one area meet without visible seams.
                p.isAntiAlias = !area; p.style = if (area) Paint.Style.FILL else Paint.Style.STROKE
                p.color = when (s.kind) { MapFile.LAND -> if (light) 0xfff3f0e8.toInt() else 0xff232c31.toInt(); MapFile.LAKE -> if (light) 0xffb9d6e8.toInt() else 0xff14222c.toInt(); MapFile.RIVER -> if (light) 0xff8fbbd6.toInt() else 0xff2e5468.toInt()
                    MapFile.COAST -> if (light) 0xff7fa6bd.toInt() else 0xff45636f.toInt(); MapFile.BORDER -> if (light) 0xff7a6f86.toInt() else 0xffa7a0b5.toInt(); MapFile.COUNTY -> if (light) 0xffc3bccb.toInt() else 0xff4b4d5a.toInt()
                    MapFile.HIGHWAY -> if (light) 0xffe0a04c.toInt() else 0xff9a743d.toInt(); else -> if (light) 0xffcfc6b2.toInt() else 0xff4d5250.toInt() }
                p.strokeWidth = density * when (s.kind) { MapFile.BORDER -> 1.6f; MapFile.HIGHWAY -> if (zoom >= 9) 2.6f else 1.6f; MapFile.ROAD -> if (zoom >= 9) 1.8f else 1.1f; MapFile.RIVER -> if (zoom >= 9) 1.8f else 1f; else -> 1f }
                c.drawPath(path, p) } }
        p.isAntiAlias = true; p.style = Paint.Style.FILL; taken.clear()
        for (turn in -1..1) { val o = turn * MapFile.UNITS.toDouble()
            for (l in d.labels) { if (l.zoom > zoom || l.rank == 0 && zoom > 7 || l.x + o < left || l.x + o > right || l.y < top || l.y > bottom) continue
                val x = ((l.x + o) * k - cx * world + halfW).toFloat(); val y = (l.y * k - cy * world + halfH).toFloat(); p.textSize = density * (if (l.rank <= 1) 13f else if (l.rank == 2) 12f else 11f); val t = p.measureText(l.name)
                val country = l.rank == 0; box.set(if (country) x - t / 2 else x - 3 * density, y - 13 * density, if (country) x + t / 2 else x + t + 7 * density, y + 5 * density); if (taken.any { RectF.intersects(it, box) }) continue; taken += RectF(box)
                if (!country) { p.color = if (light) 0xff5d6468.toInt() else 0xffaab4ba.toInt(); c.drawCircle(x, y, 2.4f * density, p) }
                val tx = if (country) x - t / 2 else x + 5 * density; val ty = y + 4 * density
                p.style = Paint.Style.STROKE; p.strokeWidth = 3 * density; p.color = if (light) 0xccf3f0e8.toInt() else 0xcc14181b.toInt(); c.drawText(l.name, tx, ty, p); p.style = Paint.Style.FILL
                p.color = if (country) (if (light) 0xff7a6f86.toInt() else 0xffb7b0c5.toInt()) else if (light) 0xff343b3f.toInt() else 0xffd5dce0.toInt(); c.drawText(l.name, tx, ty, p) } }
    }
}

