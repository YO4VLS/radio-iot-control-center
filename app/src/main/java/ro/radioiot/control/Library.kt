package ro.radioiot.control

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** WAV written while the sound arrives. The header is corrected now and then, so a stopped application loses at most a few seconds. */
class WavFile(val file: File, private val rate: Int = 48000) : AutoCloseable {
    private val f = RandomAccessFile(file, "rw"); private var bytes = 0L; private var marked = 0L; private var closed = false
    val seconds get() = bytes / 2.0 / rate
    init { f.setLength(0); f.write(SdrCapture.wavHeader(0)); head() }
    private fun head() { val at = f.filePointer; f.seek(0); f.write(header(bytes, rate)); f.seek(maxOf(at, 44)); marked = bytes }
    fun write(pcm: ShortArray, n: Int = pcm.size) { check(!closed); val b = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN); for (i in 0 until n) b.putShort(pcm[i]); f.write(b.array()); bytes += n * 2; if (bytes - marked >= rate * 2L * 5) head() }
    override fun close() { if (closed) return; closed = true; try { head() } finally { f.close() } }
    companion object {
        fun header(bytes: Long, rate: Int): ByteArray { require(bytes in 0..4_000_000_000L); return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt((36 + bytes).toInt()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes.toInt()).array() }
        /** Header of a file cut by a crash: it must describe what is really in the file. */
        fun repair(file: File): Boolean { if (file.length() < 44) return false; RandomAccessFile(file, "rw").use { r -> val h = ByteArray(44); r.readFully(h); val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN); if (String(h, 0, 4) != "RIFF" || String(h, 36, 4) != "data") return false
            val real = (file.length() - 44) / 2 * 2; if ((b.getInt(40).toLong() and 0xffffffffL) == real) return false; r.seek(0); r.write(header(real, b.getInt(24))); return true } }
        fun seconds(file: File): Double = ((file.length() - 44).coerceAtLeast(0)) / 96000.0
        /** Reads a file made here piece by piece, so that a long pass does not fill the memory. */
        fun stream(file: File, block: Int = 48000, go: (ShortArray) -> Boolean) { file.inputStream().buffered(1 shl 16).use { s -> val h = ByteArray(44); var k = 0; while (k < 44) { val n = s.read(h, k, 44 - k); if (n < 0) return; k += n }
            val b = ByteArray(block * 2); while (true) { var n = 0; while (n < b.size) { val r = s.read(b, n, b.size - n); if (r < 0) break; n += r }; if (n < 2) return; val out = ShortArray(n / 2); ByteBuffer.wrap(b, 0, n / 2 * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(out); if (!go(out)) return } } }
    }
}

/** Sounds, pictures and texts kept by the application, in its own folder. Nothing leaves the phone by itself. */
object Library {
    enum class Kind(val ext: String, val title: String) { SOUND("wav", "Înregistrări audio"), PICTURE("png", "Imagini"), TEXT("txt", "Texte decodate") }
    class Item(val file: File) { val kind = Kind.entries.firstOrNull { it.ext == file.extension }; val size get() = file.length(); val at get() = file.lastModified(); val title = file.nameWithoutExtension.substringAfter('_').replace('_', ' ') }
    /** Space the recordings may take; at the limit recording stops, nothing is deleted by itself. */
    val limits = listOf(512, 1024, 2048, 5120, 10240)
    private const val RESERVE = 300L shl 20
    private fun prefs(c: Context) = c.getSharedPreferences("library", Context.MODE_PRIVATE)
    fun limit(c: Context) = prefs(c).getInt("limitMb", 2048); fun setLimit(c: Context, mb: Int) = prefs(c).edit().putInt("limitMb", mb).apply()
    fun auto(c: Context) = prefs(c).getBoolean("auto", true); fun setAuto(c: Context, on: Boolean) = prefs(c).edit().putBoolean("auto", on).apply()
    fun sound(c: Context) = prefs(c).getBoolean("sound", true); fun setSound(c: Context, on: Boolean) = prefs(c).edit().putBoolean("sound", on).apply()
    fun dir(c: Context) = File(c.filesDir, "recordings").apply { mkdirs() }
    fun items(c: Context) = dir(c).listFiles().orEmpty().filter { it.isFile }.map(::Item).filter { it.kind != null }.sortedByDescending { it.at }
    fun used(c: Context) = dir(c).listFiles().orEmpty().sumOf { it.length() }
    fun room(c: Context): Long = minOf((limit(c).toLong() shl 20) - used(c), dir(c).usableSpace - RESERVE)
    /** Date first, so that the names sort; only letters and digits after it. */
    fun name(at: Long, title: String, ext: String) = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(at)) + "_" + title.map { if (it.isLetterOrDigit() || it == '-') it else '_' }.joinToString("").replace(Regex("_+"), "_").trim('_').take(60).ifEmpty { "captura" } + "." + ext
    private fun fresh(c: Context, title: String, k: Kind): File { val n = name(System.currentTimeMillis(), title, k.ext); var f = File(dir(c), n); var i = 2; while (f.exists()) f = File(dir(c), n.removeSuffix("." + k.ext) + "_${i++}." + k.ext); return f }
    /** The name is taken at once, so two savings in the same second do not meet. */
    @Synchronized fun file(c: Context, title: String, k: Kind): File = fresh(c, title, k).also { require(room(c) > 0) { "Spațiul pentru înregistrări este plin" }; it.createNewFile() }
    fun picture(c: Context, title: String, b: Bitmap): File { val f = file(c, title, Kind.PICTURE); try { f.outputStream().use { require(b.compress(Bitmap.CompressFormat.PNG, 100, it)) } } catch (e: Exception) { f.delete(); throw e }; return f }
    fun text(c: Context, title: String, s: String): File { val f = file(c, title, Kind.TEXT); try { f.writeText(s) } catch (e: Exception) { f.delete(); throw e }; return f }
    fun sound(c: Context, title: String, pcm: ShortArray): File { require(pcm.size * 2L < room(c)) { "Spațiul pentru înregistrări este plin" }; val f = file(c, title, Kind.SOUND); try { WavFile(f).use { it.write(pcm) } } catch (e: Exception) { f.delete(); throw e }; return f }
    /** Copies into the pictures, music or downloads of the phone; possible without a permission from Android 10. */
    fun export(c: Context, i: Item): String { check(Build.VERSION.SDK_INT >= 29); val r = c.contentResolver
        val (base, folder, mime) = when (i.kind!!) { Kind.PICTURE -> Triple(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_PICTURES, "image/png"); Kind.SOUND -> Triple(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_MUSIC, "audio/x-wav"); Kind.TEXT -> Triple(MediaStore.Downloads.EXTERNAL_CONTENT_URI, Environment.DIRECTORY_DOWNLOADS, "text/plain") }
        val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, i.file.name); put(MediaStore.MediaColumns.MIME_TYPE, mime); put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Radio IoT"); put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val uri = r.insert(base, v) ?: error("Android nu permite salvarea"); try { r.openOutputStream(uri)?.use { o -> i.file.inputStream().use { it.copyTo(o) } } ?: error("Fișier indisponibil"); v.clear(); v.put(MediaStore.MediaColumns.IS_PENDING, 0); r.update(uri, v, null, null) } catch (e: Exception) { r.delete(uri, null, null); throw e }
        return "$folder/Radio IoT" }
}

/** Records what the receiver plays, straight to a file, for as long as needed. */
object RxRecorder {
    private class Job(val file: File, val wav: WavFile, val until: Long)
    @Volatile private var job: Job? = null; private val queue = ArrayBlockingQueue<ShortArray>(200); @Volatile private var thread: Thread? = null
    @Volatile var last = ""; private set
    val active get() = job != null
    val seconds get() = job?.wav?.seconds ?: 0.0
    val file get() = job?.file
    /** [until] ends the recording by itself, even with the page closed; 0 means until it is stopped. */
    @Synchronized fun start(c: Context, title: String, until: Long = 0) { if (active) return; val app = c.applicationContext; thread?.join(2000); val f = Library.file(app, title, Library.Kind.SOUND); queue.clear(); val j = Job(f, try { WavFile(f) } catch (e: Exception) { f.delete(); throw e }, until); job = j; last = ""
        AppLog.note("ÎNREGISTRARE", "pornită"); thread = Thread({ run(app, j) }, "RadioIoT-record").apply { isDaemon = true; start() } }
    fun feed(pcm: ShortArray) { if (job != null && !queue.offer(pcm)) last = "S-au pierdut bucăți: telefonul scrie prea încet" }
    @Synchronized fun stop() { job = null }
    private fun run(c: Context, j: Job) {
        var why = "oprită"; var room = Library.room(c)
        try { while (job === j || queue.isNotEmpty()) { if (j.until in 1..System.currentTimeMillis()) { why = "încheiată la ora stabilită"; break }; val p = queue.poll(300, TimeUnit.MILLISECONDS) ?: continue; j.wav.write(p); room -= p.size * 2; if (room <= 0) { why = "oprită: spațiul pentru înregistrări este plin"; AppLog.problem("ÎNREGISTRARE", why); break } } }
        catch (e: Exception) { why = "oprită: ${e.message}"; AppLog.problem("ÎNREGISTRARE", why) }
        finally { if (job === j) job = null; runCatching { j.wav.close() }; if (j.wav.seconds < 1) { j.file.delete(); last = "Nu a fost sunet de înregistrat" } else last = "Înregistrare $why: ${SatGuide.span((j.wav.seconds * 1000).toLong())}"; AppLog.note("ÎNREGISTRARE", "$why, ${j.wav.seconds.toInt()} s") }
    }
}

/** Finds SSTV pictures in a continuous sound: waits for the header, gathers one transmission, hands it over and waits again. No Android in it. */
class SstvWatch(private val found: (SstvRx.Mode) -> Unit = {}, private val done: (SstvRx.Mode, ShortArray, Boolean) -> Unit) {
    private var look = ShortArray(LOOK); private var n = 0; private var mode: SstvRx.Mode? = null; private var shot = ShortArray(0); private var k = 0
    val busy get() = mode; val part get() = if (shot.isEmpty()) 0 else k * 100 / shot.size
    fun feed(pcm: ShortArray) { var at = 0
        while (at < pcm.size) { val m = mode
            if (m != null) { val c = minOf(shot.size - k, pcm.size - at); pcm.copyInto(shot, k, at, at + c); k += c; at += c; if (k == shot.size) end(true) }
            else { val c = minOf(LOOK - n, pcm.size - at); pcm.copyInto(look, n, at, at + c); n += c; at += c; if (n == LOOK) search() } } }
    private fun search() { val h = SstvRx.header(look, 48000)
        if (h == null) { look.copyInto(look, 0, LOOK - KEEP, LOOK); n = KEEP; return }
        val from = ((h.second - 700) * 48).toInt().coerceAtLeast(0); mode = h.first; shot = ShortArray(((CaptureTime.transmission(h.first) + 2.5) * 48000).toInt()); k = n - from; look.copyInto(shot, 0, from, n); n = 0; found(h.first) }
    private fun end(whole: Boolean) { val m = mode ?: return; val s = if (whole) shot else shot.copyOf(k); mode = null; shot = ShortArray(0); k = 0; done(m, s, whole) }
    /** The sound stopped: a picture begun is still shown as far as it goes. */
    fun finish() { if (mode != null && k > 48000 * 8) end(false); mode = null; shot = ShortArray(0); k = 0; n = 0 }
    companion object { private const val LOOK = 48000 * 3; private const val KEEP = 48000 * 13 / 10 }
}

/** Watches the receiver for SSTV pictures and keeps them, also with the screen off. */
object SstvAuto {
    private val queue = ArrayBlockingQueue<ShortArray>(400); private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "RadioIoT-sstv-save").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }; private val END = ShortArray(0)
    @Volatile private var thread: Thread? = null; @Volatile private var turn = 0; @Volatile var status = ""; private set
    @Volatile var saved = 0; private set
    @Volatile var on = false; private set
    @Synchronized fun set(c: Context, v: Boolean) { if (v == on) return; on = v; if (!v) { queue.offer(END); status = ""; return }; val mine = ++turn; val app = c.applicationContext; val old = thread; status = "Aștept o imagine SSTV"
        thread = Thread({ old?.join(3000); queue.clear(); var part = 0; val w = SstvWatch({ status = "Primesc ${it.label}…"; AppLog.note("SSTV", "antet ${it.label}") }) { m, s, whole -> save(app, m, s, whole) }
            while (true) { val p = try { queue.poll(if (w.busy == null) 60 else 5, TimeUnit.SECONDS) } catch (_: InterruptedException) { break }; if (p == null) { w.finish(); if (!on || turn != mine) break; continue }; if (p === END) { w.finish(); if (!on || turn != mine) break; continue }
                w.feed(p); w.busy?.let { if (w.part != part) { part = w.part; status = "Primesc ${it.label}: $part%" } } }
        }, "RadioIoT-sstv").apply { isDaemon = true; start() } }
    fun feed(pcm: ShortArray) { if (on) queue.offer(pcm) }
    /** The receiver moved or stopped. */
    fun cut() { if (on) queue.offer(END) }
    fun save(c: Context, m: SstvRx.Mode, s: ShortArray, whole: Boolean): java.util.concurrent.Future<*> = io.submit { try { status = "Decodez ${m.label}…"; val i = SstvRx.decode(s, 48000, null); val b = Bitmap.createBitmap(i.pixels, i.mode.width, i.mode.height, Bitmap.Config.ARGB_8888); val name = "SSTV ${i.mode.label.substringBefore(" •")}"; Library.picture(c, name, b); if (Library.sound(c)) Library.sound(c, name, s); saved++
        status = "Imagine salvată: ${i.mode.label}, ${i.rows} din ${i.mode.height} linii"; AppLog.note("SSTV", "salvat ${i.mode.label}, ${i.rows} linii${if (whole) "" else ", întreruptă"}") } catch (e: Exception) { status = "Imaginea nu a putut fi salvată: ${e.message}"; AppLog.problem("SSTV", status) } }
}
