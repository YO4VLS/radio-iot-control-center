package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Projects stay in the private folder of the application. One queue keeps saves in order; its thread ends when idle. */
object SiteStore {
    data class Entry(val id: String, val name: String, val changed: Long, val problem: String? = null)
    private const val PLAN = "plan.json"; private const val PIXELS = 2400; private const val BYTES = 60_000_000L
    val queue = ThreadPoolExecutor(1, 1, 3, TimeUnit.SECONDS, LinkedBlockingQueue()).apply { allowCoreThreadTimeOut(true) }
    private fun root(c: Context) = File(c.filesDir, "site")
    private fun folder(c: Context, id: String) = File(root(c), id)
    fun newId() = System.currentTimeMillis().toString(36)

    fun list(c: Context): List<Entry> = root(c).listFiles { f -> f.isDirectory }.orEmpty().map { d -> val f = File(d, PLAN)
        runCatching { Entry(d.name, PlanJson.read(f.readText()).name, f.lastModified()) }.getOrElse { Entry(d.name, "Proiect necitibil", f.lastModified(), it.message ?: "fișier deteriorat") } }.sortedByDescending { it.changed }
    fun load(c: Context, id: String): SiteProject { val p = PlanJson.read(File(folder(c, id), PLAN).readText()); val used = p.levels.mapNotNull { it.image?.file }.toSet()
        // Images kept only for undo in an earlier session.
        folder(c, id).listFiles().orEmpty().filter { it.name != PLAN && it.name !in used }.forEach { it.delete() }; return p }
    fun save(c: Context, id: String, p: SiteProject) { val d = folder(c, id); check(d.isDirectory || d.mkdirs()) { "Folder indisponibil" }; val t = File(d, "$PLAN.tmp")
        java.io.FileOutputStream(t).use { it.write(PlanJson.write(p).toByteArray()); it.fd.sync() }; check(t.renameTo(File(d, PLAN))) { "Salvare nereușită" } }
    fun delete(c: Context, id: String) { folder(c, id).deleteRecursively() }
    fun image(c: Context, id: String, file: String): Bitmap = BitmapFactory.decodeFile(File(folder(c, id), file).path) ?: error("Imagine lipsă sau deteriorată")

    /** Copies the chosen document first: cloud providers do not offer the random access a PDF needs. */
    fun fetch(c: Context, uri: Uri): File { val f = File.createTempFile("site", ".in", c.cacheDir)
        try { (c.contentResolver.openInputStream(uri) ?: error("Fișier indisponibil")).use { i -> f.outputStream().use { o -> val b = ByteArray(65536); var total = 0L
            while (true) { val n = i.read(b); if (n < 0) break; total += n; require(total <= BYTES) { "Fișierul depășește 60 MB" }; o.write(b, 0, n) } } }; return f } catch (e: Exception) { f.delete(); throw e } }
    private fun isPdf(f: File) = f.inputStream().use { i -> ByteArray(5).let { i.read(it) == 5 && String(it, Charsets.US_ASCII) == "%PDF-" } }
    private fun <T> pdf(f: File, use: (PdfRenderer) -> T): T { val d = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = try { PdfRenderer(d) } catch (e: SecurityException) { d.close(); error("PDF protejat cu parolă") } catch (e: Exception) { d.close(); error("PDF care nu poate fi citit") }
        return r.use(use) }
    /** Number of pages, or 0 for an ordinary image. */
    fun pages(f: File) = if (isPdf(f)) pdf(f) { it.pageCount } else 0
    /** Stores a reduced copy without metadata such as the position where the photo was taken; the original is not touched. */
    fun import(c: Context, id: String, f: File, page: Int): Triple<String, Int, Int> {
        val paper = isPdf(f); val b = if (paper) pdf(f) { r -> r.openPage(page.coerceIn(0, r.pageCount - 1)).use { p -> val k = PIXELS.toDouble() / max(p.width, p.height)
            Bitmap.createBitmap(max(1, (p.width * k).roundToInt()), max(1, (p.height * k).roundToInt()), Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } } } else photo(f)
        val name = "i" + newId() + if (paper) ".png" else ".jpg"; val d = folder(c, id); check(d.isDirectory || d.mkdirs()) { "Folder indisponibil" }; val out = File(d, name)
        try { check(out.outputStream().use { b.compress(if (paper) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it) }) { "Imagine nesalvată" } } catch (e: Exception) { out.delete(); throw e }
        return Triple(name, b.width, b.height).also { b.recycle() }
    }
    private fun photo(f: File): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); require(o.outWidth > 0 && o.outHeight > 0) { "Fișierul nu este o imagine sau un PDF" }
        var sample = 1; while (max(o.outWidth, o.outHeight) / (sample * 2) >= PIXELS) sample *= 2
        val raw = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("Imagine care nu poate fi citită")
        val m = Matrix(); val k = PIXELS.toFloat() / max(raw.width, raw.height); if (k < 1) m.postScale(k, k)
        when (runCatching { ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)) { 2 -> m.postScale(-1f, 1f); 3 -> m.postRotate(180f); 4 -> m.postScale(1f, -1f); 5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }; 6 -> m.postRotate(90f); 7 -> { m.postRotate(270f); m.postScale(-1f, 1f) }; 8 -> m.postRotate(270f) }
        val turned = if (m.isIdentity) raw else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also { if (it !== raw) raw.recycle() }
        if (!turned.hasAlpha()) return turned
        // JPEG has no transparency; without this a transparent plan would become black.
        return Bitmap.createBitmap(turned.width, turned.height, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(Color.WHITE); drawBitmap(turned, 0f, 0f, null) }; turned.recycle() }
    }
}
