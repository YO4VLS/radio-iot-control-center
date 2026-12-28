package ro.radioiot.control

import android.content.Context
import android.graphics.BitmapFactory
import android.hardware.*
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Reads the direction of the phone. Nothing leaves the phone and nothing runs with the page closed. */
class AimSensor(c: Context, private val changed: () -> Unit) : SensorEventListener {
    private val m = c.getSystemService(SensorManager::class.java); private val turn = m?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR); private val field = m?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    /** Gyroscope and accelerometer only: its zero is arbitrary, but iron and magnets do not touch it. */
    private val free = m?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR); private var loose: FloatArray? = null
    val available get() = turn != null || free != null
    val gyro get() = free != null
    /** When set, the magnetic field is ignored and the direction comes from the gyroscope alone. */
    var held: CompassHold? = null; private set
    /** The phone looks now exactly towards [azimuth]. False when there is no gyroscope reading yet. */
    fun hold(side: AntennaAim.Side, azimuth: Double, now: Long): Boolean { val g = loose ?: return false; held = CompassHold.of(g, side, azimuth, now); return true }
    fun release() { held = null }
    /** The direction, compensated when the owner has asked for it. */
    fun aim(side: AntennaAim.Side, declination: Double, azimuthOffset: Double, elevationOffset: Double): AntennaAim.Aim? { val h = held; val g = loose
        if (h != null && g != null) return AntennaAim.aim(g, side, 0.0, h.offset, elevationOffset); return AntennaAim.aim(matrix ?: return null, side, declination, azimuthOffset, elevationOffset) }
    var matrix: FloatArray? = null; private set
    /** Strength of the magnetic field, microtesla. */
    var strength: Double? = null; private set
    var accuracy = SensorManager.SENSOR_STATUS_ACCURACY_HIGH; private set
    /** Error of the heading announced by Android, degrees; not every phone announces it. */
    var error: Double? = null; private set
    fun start() { stop(); free?.let { m?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }; turn?.let { m?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }; field?.let { m?.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) } }
    /** The zero of the gyroscope is not kept while the sensor is off, so the compensation ends too. */
    fun stop() { m?.unregisterListener(this); held = null; loose = null }
    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) { strength = Math.sqrt((e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]).toDouble()); return }
        // Some older phones reject vectors longer than four values.
        val v = if (e.values.size > 4) e.values.copyOf(4) else e.values; val r = FloatArray(9); SensorManager.getRotationMatrixFromVector(r, v)
        if (e.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR) { loose = r; if (held != null || turn == null) changed(); return }; matrix = r; if (held != null) return; error = e.values.getOrNull(4)?.takeIf { it > 0 }?.let { Math.toDegrees(it.toDouble()) }; changed()
    }
    override fun onAccuracyChanged(s: Sensor, a: Int) { if (s.type == Sensor.TYPE_MAGNETIC_FIELD) accuracy = a }
}

/** Elevation tiles from the open archive on AWS, downloaded only for a path the owner asked for and kept on the phone. */
class TerrainStore(c: Context) {
    companion object { const val HOST = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/"; const val LIMIT = 80L * 1024 * 1024; const val SOURCE = "Relief: Terrain Tiles pe AWS (SRTM, EU-DEM, GMTED2010, ETOPO1 și altele)" }
    private val dir = File(c.filesDir, "terrain")
    private fun tile(z: Int, x: Int, y: Int): File { val f = File(dir, "$z-$x-$y.png"); if (f.length() > 0) { f.setLastModified(System.currentTimeMillis()); return f }; dir.mkdirs()
        val h = URL("$HOST$z/$x/$y.png").openConnection() as HttpURLConnection
        try { h.connectTimeout = 12000; h.readTimeout = 20000; h.setRequestProperty("User-Agent", "RadioIoTControlCenter"); require(h.responseCode == 200) { "Serverul de relief a răspuns cu ${h.responseCode}" }
            val t = File(dir, f.name + ".part"); h.inputStream.use { i -> t.outputStream().use { o -> val b = ByteArray(32768); var n = 0; while (true) { val k = i.read(b); if (k < 0) break; n += k; require(n < 2_000_000) { "Răspuns prea mare" }; o.write(b, 0, k) } } }; check(t.renameTo(f)) { "Relieful nu poate fi salvat" } } finally { h.disconnect() }
        trim(); return f }
    private fun trim() { val l = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return; var n = 0L; for (f in l) { n += f.length(); if (n > LIMIT) f.delete() } }
    /** Call on a worker thread. */
    fun profile(a: Pair<Double, Double>, b: Pair<Double, Double>, zoom: Int? = null, say: (String) -> Unit): List<Terrain.Point> {
        val d = AprsProtocol.distance(a.first, a.second, b.first, b.second); require(d in .2..500.0) { "Profilul se calculează pentru 0,2–500 km; aici sunt ${Terrain.km(d)}" }
        val z = zoom ?: Terrain.zoom(d); val n = (d / .05).toInt().coerceIn(40, 800); val at = (0..n).map { Terrain.between(a, b, it / n.toDouble()) }; val cells = at.map { (y, x) -> Terrain.cell(y, x, z) }; val out = DoubleArray(n + 1); val groups = cells.indices.groupBy { cells[it].x to cells[it].y }; var k = 0
        for ((t, l) in groups) { say("Citesc relieful: ${++k} din ${groups.size}"); val f = tile(z, t.first, t.second); val m = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPremultiplied = false }) ?: run { f.delete(); error("Relief ilizibil; încearcă din nou") }
            try { check(m.width == 256 && m.height == 256) { "Relief în alt format" }; for (i in l) out[i] = Terrain.height(m.getPixel(cells[i].px, cells[i].py)) } finally { m.recycle() } }
        return out.mapIndexed { i, h -> Terrain.Point(d * i / n, at[i].first, at[i].second, h) }
    }
    /** The highest ground within about 1 km. Call on a worker thread. */
    fun top(lat: Double, lon: Double, zoom: Int): Double { val near = ArrayList<Pair<Double, Double>>(); for (y in -5..5) for (x in -5..5) near += lat + y * .0018 to lon + x * .0025
        return near.map { (y, x) -> Terrain.cell(y, x, zoom) }.groupBy { it.x to it.y }.maxOf { (t, l) -> val f = tile(zoom, t.first, t.second); val m = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPremultiplied = false }) ?: run { f.delete(); error("Relief ilizibil; încearcă din nou") }
            try { l.maxOf { Terrain.height(m.getPixel(it.px, it.py)) } } finally { m.recycle() } } }
    /** Terrain towards every place of repeaters. The coarse tiles keep the download to a few megabytes. */
    fun around(from: Pair<Double, Double>, to: List<Pair<Double, Double>>, stopped: () -> Boolean, say: (Int, Int) -> Unit): List<Portable.Ground> { val out = ArrayList<Portable.Ground>()
        for ((i, b) in to.withIndex()) { if (stopped()) throw java.io.InterruptedIOException("Oprit"); say(i + 1, to.size); val d = AprsProtocol.distance(from.first, from.second, b.first, b.second); val z = if (d < 25) 10 else 9; val h = top(b.first, b.second, z)
            out += Portable.Ground(b.first, b.second, if (d < 1) listOf(Terrain.Point(d, b.first, b.second, h)) else Portable.raised(profile(from, b, z) {}, h)) }
        return out }
}
