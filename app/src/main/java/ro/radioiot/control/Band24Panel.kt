package ro.radioiot.control

import android.app.Activity
import android.content.Context
import android.graphics.*
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.DataInputStream

/** Airtime per MHz above, the last sweeps below; Wi-Fi channels and the Bluetooth LE advertising channels as reference. */
class Band24View(c: Context, private val ui: PanelUi) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var duty = FloatArray(Band24.SLOTS); private val rows = 70
    private val image = Bitmap.createBitmap(Band24.SLOTS, rows, Bitmap.Config.ARGB_8888); private val line = IntArray(Band24.SLOTS); private val all = IntArray(Band24.SLOTS * rows); private val target = RectF()
    init { tag = "band24:view"; contentDescription = "Spectru 2,4 GHz, fără date" }
    fun show(b: Band24) { duty = b.duty; val pal = AppTheme.palette
        for (i in line.indices) { val v = (b.last[i] / 35f).coerceIn(0f, 1f); line[i] = mix(pal.surface2, if (v < .5f) pal.accent else pal.danger, if (v < .5f) v * 2 else .6f + (v - .5f) * .8f) }
        System.arraycopy(all, 0, all, Band24.SLOTS, all.size - Band24.SLOTS); System.arraycopy(line, 0, all, 0, line.size); image.setPixels(all, 0, Band24.SLOTS, 0, 0, Band24.SLOTS, rows)
        contentDescription = b.verdict(); invalidate() }
    private fun mix(a: Int, b: Int, t: Float): Int { val part = t.coerceIn(0f, 1f)
        fun k(s: Int): Int { val x = (a shr s) and 255; val y = (b shr s) and 255; return (x + (y - x) * part).toInt() shl s }
        return (255 shl 24) or k(16) or k(8) or k(0) }
    override fun onDraw(c: Canvas) {
        val pal = AppTheme.palette; val left = ui.dp(34).toFloat(); val right = width - ui.dp(6).toFloat(); val w = (right - left) / Band24.SLOTS; val wifiH = ui.dp(20).toFloat(); val top = ui.dp(4) + wifiH; val axis = ui.dp(18).toFloat(); val split = top + (height - top - axis * 2) * .55f
        fun x(mhz: Float) = left + (mhz - 2400) * w
        p.textSize = ui.dp(11).toFloat(); p.typeface = Typeface.DEFAULT
        for (ch in intArrayOf(1, 6, 11)) { val m = Band24.wifiCenter(ch).toFloat(); p.color = pal.surface2; c.drawRoundRect(x(m - 10), 0f, x(m + 10), wifiH - ui.dp(3), 8f, 8f, p); p.color = pal.muted; p.textAlign = Paint.Align.CENTER; c.drawSaid("Wi-Fi $ch", x(m), wifiH - ui.dp(8), p) }
        p.textAlign = Paint.Align.RIGHT; for (v in intArrayOf(0, 50, 100)) { val y = split - (split - top) * v / 100f; p.color = pal.stroke; p.strokeWidth = 1f; c.drawLine(left, y, right, y, p); p.color = pal.muted; c.drawSaid("$v%", left - ui.dp(4), (y + ui.dp(4)).coerceAtLeast(top + ui.dp(8)), p) }
        for (m in Band24.bleAdvertising.values) { p.color = pal.muted; p.strokeWidth = ui.dp(1).toFloat(); p.pathEffect = DashPathEffect(floatArrayOf(6f, 6f), 0f); c.drawLine(x(m + .5f), top, x(m + .5f), split, p); p.pathEffect = null }
        for (i in duty.indices) { val v = duty[i].coerceIn(0f, 1f); if (v <= 0f) continue; p.color = if (v < .12f) pal.good else if (v < .35f) pal.warn else pal.danger; c.drawRect(left + i * w, split - (split - top) * v, left + (i + 1) * w - (if (w > 4) 1f else 0f), split, p) }
        p.color = pal.muted; p.textAlign = Paint.Align.CENTER; for (m in 2400..2480 step 20) c.drawSaid("$m", x(m.toFloat()).coerceIn(left + ui.dp(8), right - ui.dp(12)), split + axis - ui.dp(4), p)
        target.set(left, split + axis, right, height - axis); p.isFilterBitmap = false; c.drawBitmap(image, null, target, p); p.color = pal.muted; p.textAlign = Paint.Align.LEFT; c.drawSaid("Ultimele treceri, cele noi sus", left, height - ui.dp(5).toFloat(), p)
    }
}

/** 2.4 GHz occupancy with a HackRF. Receive only; it does not decode or identify the transmitters. */
class Band24Panel(private val a: Activity, private val ui: PanelUi, private val device: ((UsbDevice) -> Unit) -> Unit) : RfPage {
    private val look = ScanViews(a, ui); private val main = Handler(Looper.getMainLooper()); private var status: TextView? = null; private var verdict: TextView? = null; private var facts: LinearLayout? = null; private var view: Band24View? = null
    @Volatile private var run = 0; @Volatile private var gain = 1; private val gains = ArrayList<Button>(); private var working = false
    override fun render(c: LinearLayout) {
        ui.put(c, ui.text("Spectrul 2,4 GHz cu HackRF", 18f, true)); status = ui.text("Conectează HackRF prin USB, cu o antenă pentru 2,4 GHz.", 14f).apply { tag = "band24:status" }; ui.put(c, status!!)
        ui.rows(c, listOf(ui.button("Măsoară banda", ButtonKind.PRIMARY) { begin() }.apply { tag = "band24:start" }, ui.button("Oprește") { pause() }), 2, 6)
        ui.put(c, ui.text("Sensibilitate", 12f), 0); gains.clear(); ui.rows(c, listOf("Mică", "Normală", "Mare").mapIndexed { i, n -> ui.chip(n, i == gain) { gain = i; gains.forEachIndexed { k, b -> ui.mark(b, k == i) }; if (working) begin() }.also { gains += it } }, 3, 6)
        verdict = ui.text("", 16f, true).apply { tag = "band24:verdict"; visibility = View.GONE }; ui.put(c, verdict!!)
        view = Band24View(a, ui); c.addView(view, LinearLayout.LayoutParams(-1, ui.dp(330)).apply { bottomMargin = ui.dp(10) }); facts = ui.col(); ui.put(c, facts!!)
        ui.put(c, ui.text("Înălțimea arată cât timp este ocupat fiecare MHz, nu puterea calibrată. Bluetooth, Wi-Fi, Zigbee, telecomenzile și cuptoarele cu microunde folosesc aceeași bandă; aici se vede că cineva emite, nu cine. Un dispozitiv conectat la alt telefon se vede numai ca activitate. Liniile întrerupte sunt canalele pe care se anunță dispozitivele Bluetooth LE. HackRF doar recepționează.", 13f))
    }
    override fun notice(s: String) { status?.text = s }
    private fun begin() { stop(); device { d -> if (status != null) measure(d) } }
    private fun measure(d: UsbDevice) {
        val id = ++run; working = true; status?.text = "Pornesc HackRF…"; val lna = intArrayOf(8, 24, 32)[gain]; val vga = intArrayOf(10, 20, 30)[gain]; val manager = a.getSystemService(Context.USB_SERVICE) as UsbManager
        Thread({ var rx: HackRfRx? = null; var failed = 0; var sweeps = 0; val band = Band24(); val began = android.os.SystemClock.elapsedRealtime(); var drawn = 0L
            while (id == run) { try {
            // The SDR page may still be releasing the receiver.
            for (n in 1..6) { try { rx = HackRfRx.open(manager, d, Band24.centers[0], Band24.RATE, lna, vga, user = "analizorul de 2,4 GHz"); break } catch (e: Exception) { if (n == 6 || id != run) throw e; Thread.sleep(350) } }
            val input = DataInputStream(rx!!); val bytes = ByteArray(131072); val fft = SdrFft(Band24.SIZE); AppLog.note("2,4 GHZ", if (failed == 0) "Măsurare pornită • LNA $lna • VGA $vga" else "Măsurare reluată")
            while (id == run) {
                for ((i, hz) in Band24.centers.withIndex()) { if (id != run) break; rx.retune(hz); input.readFully(bytes); input.readFully(bytes)
                    var clipped = 0; for (b in bytes) if (b == 0.toByte() || b == (-1).toByte()) clipped++
                    band.add(i, List(bytes.size / (2 * Band24.SIZE)) { k -> fft.spectrum(bytes, k * 2 * Band24.SIZE) }, clipped / bytes.size.toDouble()) }
                sweeps++; val now = android.os.SystemClock.elapsedRealtime()
                failed = 0; if (sweeps == 1 || sweeps == 20) AppLog.note("2,4 GHZ", "$sweeps treceri în ${now - began} ms")
                if (now - drawn >= 250 && id == run) { drawn = now; val latch = java.util.concurrent.CountDownLatch(1); main.post { if (id == run) show(band, (now - began) / 1000); latch.countDown() }; latch.await(1, java.util.concurrent.TimeUnit.SECONDS) }
            }
        } catch (e: Exception) { if (id == run && ++failed <= 3) { AppLog.note("2,4 GHZ", "Reiau receptorul ($failed): ${e.message}"); runCatching { rx?.close() }; rx = null; main.post { if (id == run) status?.text = "Reiau legătura cu HackRF…" }; Thread.sleep(500L * failed); continue }
            if (id == run) { AppLog.problem("2,4 GHZ", e.message ?: e.javaClass.simpleName); main.post { if (id == run) { working = false; status?.text = "Măsurarea s-a oprit: ${e.message ?: e.javaClass.simpleName}" } } } }
            break
            }; runCatching { rx?.close() } }, "band24").apply { isDaemon = true }.start()
    }
    /** Called on the main thread while the measuring thread waits. */
    fun show(b: Band24, seconds: Long) {
        view?.show(b); if (!b.ready) { status?.text = "Măsor…"; return }
        status?.text = "Măsor de $seconds s" + if (b.overload) " • ⚠ semnal prea puternic, alege sensibilitate mai mică" else ""; verdict?.apply { text = b.verdict(); visibility = View.VISIBLE }
        val f = facts ?: return; f.removeAllViews(); val c = ui.card(f, "Ce se vede")
        for (n in intArrayOf(1, 6, 11)) look.fact(c, "Canal Wi-Fi $n", b.percent(b.wifi(n)) + " • " + Band24.word(b.wifi(n)))
        look.fact(c, "Anunțuri BLE, canal 37 / 38 / 39", listOf(37, 38, 39).joinToString(" / ") { b.percent(b.advertising(it)) })
        look.fact(c, "Semnale înguste, ca Bluetooth", b.percent(b.narrowShare()) + " din timp"); look.fact(c, "Semnale late, ca Wi-Fi", b.percent(b.wideShare()) + " din timp")
    }
    private fun stop() { run++; working = false }
    override fun pause() { if (working) status?.text = "Măsurare oprită"; stop() }
    override fun close() { stop(); main.removeCallbacksAndMessages(null); status = null; verdict = null; facts = null; view = null }
}
