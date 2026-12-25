package ro.radioiot.control

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.*
import android.hardware.camera2.*
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.*
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/** Reads codes with the camera or from a picture. Frames stay in memory, nothing is stored or sent. */
object CodeScanner {
    const val PERMISSION = 7991; const val PICTURE = 7992
    private var waiting: ((ReadCode) -> Unit)? = null; internal var view: ScanDialog? = null
    fun allowed(c: Context) = c.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    /** Called only from a button. The permission is asked here, at first use. */
    fun open(a: Activity, done: (ReadCode) -> Unit) { waiting = done
        if (!a.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) { Notice.makeText(a, "Fără cameră pe acest dispozitiv. Alege o imagine cu codul.", Notice.LENGTH_LONG).show(); picture(a, done); return }
        if (allowed(a)) camera(a) else a.requestPermissions(arrayOf(Manifest.permission.CAMERA), PERMISSION) }
    fun picture(a: Activity, done: (ReadCode) -> Unit) { waiting = done; runCatching { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), PICTURE) }.onFailure { Notice.makeText(a, "Nu există aplicație pentru alegerea imaginilor.", Notice.LENGTH_LONG).show() } }
    private fun camera(a: Activity) { val f = waiting ?: return; view?.dismiss(); view = ScanDialog(a) { waiting = null; f(it) }.also { it.setOnDismissListener { _ -> (it).release(); if (view === it) view = null }; it.show() } }
    fun permissionResult(a: Activity, code: Int) { if (code != PERMISSION) return; if (allowed(a)) camera(a) else Notice.makeText(a, "Fără acces la cameră. Poți folosi „Citește din imagine” sau permite camera din setările Android ale aplicației.", Notice.LENGTH_LONG).show() }
    fun close() { view?.dismiss() }
    fun fileResult(a: Activity, ok: Boolean, uri: Uri?) { val f = waiting ?: return; if (!ok || uri == null) return; val io = Executors.newSingleThreadExecutor()
        io.execute { val r = runCatching { read(a, uri) }; a.runOnUiThread { if (a.isDestroyed) return@runOnUiThread; val c = r.getOrNull(); if (c != null) { waiting = null; f(c) } else Notice.makeText(a, if (r.isFailure) "Imaginea nu poate fi deschisă" else "Nu am găsit niciun cod în imagine", Notice.LENGTH_LONG).show() } }; io.shutdown() }
    private fun read(c: Context, uri: Uri): ReadCode? { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; c.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, o) }; require(o.outWidth > 0 && o.outHeight > 0)
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > 2600) s *= 2
        val b = c.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.ARGB_8888 }) } ?: error("Imagine necunoscută")
        val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); val w = b.width; val h = b.height; b.recycle(); return Codes.picture(p, w, h) }
}

class ScanDialog(private val a: Activity, private val found: (ReadCode) -> Unit) : Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
    private val ui = PanelUi(a); private val main = Handler(Looper.getMainLooper()); private val thread = HandlerThread("cod-qr").apply { start() }; private val work = Handler(thread.looper)
    private val texture = TextureView(a); private val hint = TextView(a).apply { setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER; text = "Ține codul în cadru, la 10–30 cm" }
    private var device: CameraDevice? = null; private var session: CameraCaptureSession? = null; private var reader: ImageReader? = null; private var request: CaptureRequest.Builder? = null; private var preview: Surface? = null
    private var size = android.util.Size(1280, 720); private var light = false; @Volatile private var closed = false; private var opening = false; private var hasLight = false; private var frames = 0; private var last = ""
    override fun onCreate(state: android.os.Bundle?) { super.onCreate(state); window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val lamp = ui.button("Lanternă") { light = !light; torch() }.apply { visibility = View.GONE; tag = "scan:light" }
        val bar = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(16)); setBackgroundColor(0xB0000000.toInt()); addView(hint, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(8) }) }
        ui.rows(bar, listOf(lamp, ui.button("Din imagine") { val f = found; dismiss(); CodeScanner.picture(a, f) }, ui.button("Închide") { dismiss() }.apply { tag = "scan:close" }), 3, 0)
        val root = FrameLayout(a); root.addView(texture, FrameLayout.LayoutParams(-1, -1)); root.addView(Target(a), FrameLayout.LayoutParams(-1, -1)); root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        bar.setOnApplyWindowInsetsListener { v, i -> @Suppress("DEPRECATION") v.setPadding(ui.dp(16) + i.systemWindowInsetLeft, ui.dp(12), ui.dp(16) + i.systemWindowInsetRight, ui.dp(16) + i.systemWindowInsetBottom); i }
        setContentView(root); this.lamp = lamp
        texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(s: SurfaceTexture, w: Int, h: Int) = start(); override fun onSurfaceTextureSizeChanged(s: SurfaceTexture, w: Int, h: Int) = turn(); override fun onSurfaceTextureUpdated(s: SurfaceTexture) {}
            override fun onSurfaceTextureDestroyed(s: SurfaceTexture) = true }
    }
    private var lamp: View? = null
    private class Target(c: Context) : View(c) { private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = AppTheme.palette.accent; strokeWidth = 4 * resources.displayMetrics.density }
        override fun onDraw(g: Canvas) { val s = minOf(width, height) * .68f; val x = (width - s) / 2; val y = (height - s) / 2 - height * .05f; g.drawRoundRect(x, y, x + s, y + s, 24f, 24f, p) } }
    private fun say(s: String) { main.post { if (!closed) hint.text = s } }
    private fun fail(e: Throwable) { AppLog.event(a, "COD", "Camera nu a pornit: ${e.javaClass.simpleName}"); say("Camera nu poate fi folosită acum. Poate o folosește altă aplicație. Încearcă „Din imagine”.") }
    @SuppressLint("MissingPermission") private fun start() {
        if (closed || opening) return; opening = true
        try { val m = a.getSystemService(CameraManager::class.java); val all = m.cameraIdList.map { it to m.getCameraCharacteristics(it) }
            val (id, c) = all.firstOrNull { it.second.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK } ?: all.firstOrNull() ?: error("fără cameră")
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: error("fără formate"); val shown = map.getOutputSizes(SurfaceTexture::class.java).toSet()
            size = map.getOutputSizes(ImageFormat.YUV_420_888).filter { it in shown && it.width <= 1920 && it.height <= 1088 }.maxByOrNull { it.width.toLong() * it.height } ?: error("fără rezoluție potrivită")
            hasLight = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true; val focus = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true; turn()
            m.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { if (closed) { d.close(); return }; device = d; try { capture(d, focus) } catch (e: Exception) { fail(e) } }
                override fun onDisconnected(d: CameraDevice) { d.close(); main.post { if (!closed) dismiss() } }
                override fun onError(d: CameraDevice, code: Int) { d.close(); device = null; fail(IllegalStateException("eroare $code")) } }, work)
        } catch (e: Exception) { fail(e) }
    }
    @Suppress("DEPRECATION") private fun capture(d: CameraDevice, focus: Boolean) {
        val t = texture.surfaceTexture ?: return; t.setDefaultBufferSize(size.width, size.height); val s = Surface(t); preview = s
        val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2); reader = r; r.setOnImageAvailableListener({ look(it) }, work)
        val q = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(s); addTarget(r.surface); if (focus) set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE) }; request = q
        d.createCaptureSession(listOf(s, r.surface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(c: CameraCaptureSession) { if (closed) return; session = c; try { c.setRepeatingRequest(q.build(), null, work); main.post { if (hasLight) lamp?.visibility = View.VISIBLE } } catch (e: Exception) { fail(e) } }
            override fun onConfigureFailed(c: CameraCaptureSession) = fail(IllegalStateException("sesiune refuzată")) }, work)
    }
    private fun torch() = work.post { val q = request ?: return@post; q.set(CaptureRequest.FLASH_MODE, if (light) CameraMetadata.FLASH_MODE_TORCH else CameraMetadata.FLASH_MODE_OFF); try { session?.setRepeatingRequest(q.build(), null, work) } catch (_: Exception) {} }
    /** Runs on the camera thread, so frames that arrive meanwhile are skipped. */
    private fun look(r: ImageReader) { if (closed) return; val i = try { r.acquireLatestImage() } catch (e: IllegalStateException) { null } ?: return
        val w = i.width; val h = i.height; val y = ByteArray(w * h)
        try { val p = i.planes[0]; val b = p.buffer; for (k in 0 until h) { b.position(k * p.rowStride); b.get(y, k * w, w) } } finally { i.close() }
        val c = Codes.frame(y, w, h, frames++) ?: return
        // Bar codes have weak checks: the same value must be read twice.
        if (Codes.isBars(c) && c.text != last) { last = c.text; return }
        main.post { if (!closed) { val f = found; texture.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); dismiss(); f(c) } } }
    /** Fills the view without stretching, for each rotation of the screen. */
    @Suppress("DEPRECATION") private fun turn() { val vw = texture.width.toFloat(); val vh = texture.height.toFloat(); if (vw < 1 || vh < 1) return; val m = Matrix(); val bw = size.width.toFloat(); val bh = size.height.toFloat(); val turned = a.windowManager.defaultDisplay.rotation
        if (turned == Surface.ROTATION_90 || turned == Surface.ROTATION_270) { val v = RectF(0f, 0f, vw, vh); val b = RectF(0f, 0f, bh, bw); b.offset(v.centerX() - b.centerX(), v.centerY() - b.centerY()); m.setRectToRect(v, b, Matrix.ScaleToFit.FILL); val s = maxOf(vh / bh, vw / bw); m.postScale(s, s, v.centerX(), v.centerY()); m.postRotate(90f * (turned - 2), v.centerX(), v.centerY()) }
        else { val s = maxOf(vw / bh, vh / bw); m.setScale(bh * s / vw, bw * s / vh, vw / 2, vh / 2); if (turned == Surface.ROTATION_180) m.postRotate(180f, vw / 2, vh / 2) }
        texture.setTransform(m) }
    fun release() { if (closed) return; closed = true; main.removeCallbacksAndMessages(null)
        work.post { runCatching { session?.close() }; runCatching { device?.close() }; runCatching { reader?.close() }; runCatching { preview?.release() }; thread.quitSafely() } }
}
