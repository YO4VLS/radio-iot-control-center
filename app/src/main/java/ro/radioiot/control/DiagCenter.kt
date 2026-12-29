package ro.radioiot.control

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout

/** One measure over time: a single line, its last value in words, and the value under the finger. */
internal class DiagLine(c: Context, private val title: String, private val unit: String, private val digits: Int, private val floor: Double?, private val span: Double) : View(c) {
    private var s = DiagSeries(LongArray(0), DoubleArray(0)); private var touch = -1f; private var missing = ""; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val path = Path()
    /** Told when the page appears or leaves, so that measuring follows it. */
    var seen: ((Boolean) -> Unit)? = null
    fun show(x: DiagSeries, none: String) { s = x; missing = none; contentDescription = "${Tr.of(title)}: " + if (x.size == 0) Tr.of(none) else value(x.value.last()); invalidate() }
    private fun value(v: Double) = "${DiagText.n(v, digits)} $unit"
    override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); seen?.invoke(v == VISIBLE) }
    override fun onDetachedFromWindow() { seen?.invoke(false); super.onDetachedFromWindow() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (132 * resources.displayMetrics.density * maxOf(1f, AppTheme.scale / 100f)).toInt())
    @android.annotation.SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { if (s.size < 2) return false; when (e.actionMasked) { MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> touch = e.x; else -> touch = -1f }; invalidate(); return true }
    override fun onDraw(c: Canvas) { val d = resources.displayMetrics.density; val k = d * AppTheme.scale / 100f; val pal = AppTheme.palette
        fun txt(t: String, x: Float, y: Float, color: Int, size: Float, right: Boolean = false) { p.style = Paint.Style.FILL; p.color = color; p.textSize = size * k; c.drawText(t, if (right) x - p.measureText(t) else x, y, p) }
        txt(Tr.of(title), 0f, 14 * k, pal.muted, 12f)
        if (s.size == 0) { txt(Tr.of(missing), 0f, 38 * k, pal.muted, 13f); return }
        val low = s.value.min(); val high = s.value.max(); var lo = floor ?: low; var hi = maxOf(high, lo); if (hi - lo < span) { if (floor == null) { val mid = (hi + lo) / 2; lo = mid - span / 2; hi = mid + span / 2 } else hi = lo + span }
        val top = 24 * k; val bottom = height - 20 * k; val left = 0f; val right = width - 48 * k; val t0 = s.at.first(); val dt = maxOf(1L, s.at.last() - t0)
        fun x(i: Int) = left + (right - left) * ((s.at[i] - t0).toFloat() / dt)
        fun y(v: Double) = (bottom - (bottom - top) * ((v - lo) / (hi - lo))).toFloat()
        p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d; p.color = pal.stroke; c.drawLine(left, bottom, right, bottom, p); c.drawLine(left, top, right, top, p)
        txt(DiagText.n(hi, digits), width.toFloat(), top + 4 * k, pal.muted, 11f, true); txt(DiagText.n(lo, digits), width.toFloat(), bottom + 4 * k, pal.muted, 11f, true)
        // The phone slept or nothing was measured: a gap, not a straight line.
        path.reset(); for (i in 0 until s.size) if (i == 0 || s.at[i] - s.at[i - 1] > maxOf(90_000L, dt / 50)) path.moveTo(x(i), y(s.value[i])) else path.lineTo(x(i), y(s.value[i]))
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND; p.color = pal.accent; c.drawPath(path, p)
        val at = if (touch < 0) s.size - 1 else (0 until s.size).minByOrNull { kotlin.math.abs(x(it) - touch) }!!
        if (touch >= 0) { p.strokeWidth = 1 * d; p.color = pal.muted; c.drawLine(x(at), top, x(at), bottom, p) }
        p.style = Paint.Style.FILL; p.color = pal.surface; c.drawCircle(x(at), y(s.value[at]), 6 * d, p); p.color = pal.accent; c.drawCircle(x(at), y(s.value[at]), 4 * d, p)
        val ago = (s.at.last() - s.at[at]) / 1000; txt(value(s.value[at]) + if (touch >= 0 && ago > 0) Tr.of(" • acum ${DiagText.duration(ago)}") else "", width.toFloat(), 14 * k, pal.fg, 13f, true)
        txt(Tr.of("acum ${DiagText.duration(dt / 1000)}"), left, height - 3 * k, pal.muted, 11f); txt(Tr.of("ultima"), right, height - 3 * k, pal.muted, 11f, true)
    }
}

/** Recommendations, curves, connections and past sessions, above the resources of the process. */
internal class DiagCenter(private val a: Activity, private val ui: PanelUi, private val ha: () -> List<Triple<String, HaReport?, String?>>, private val save: (String, String) -> Unit) {
    private fun tint(l: Level) = when (l) { Level.GOOD -> AppTheme.palette.good; Level.INFO -> ui.fg; Level.CHECK -> AppTheme.palette.warn; Level.BAD -> AppTheme.palette.danger }
    fun render(parent: LinearLayout) {
        val advice = ui.card(parent, "Recomandări").apply { tag = "diag:advice" }; val advices = ui.col(); ui.put(advice, advices, 0)
        val charts = ui.card(parent, "Monitorizare").apply { tag = "diag:charts" }
        val cpu = DiagLine(a, "Procesor, 100% = un nucleu", "%", 0, 0.0, 20.0); val power = DiagLine(a, "Consum estimat al întregului telefon", "W", 1, 0.0, 2.0); val temp = DiagLine(a, "Temperatura bateriei", "°C", 1, null, 4.0); val flow = DiagLine(a, "Flux primit de la receptor", "%", 1, null, 4.0)
        listOf(cpu, power, temp, flow).forEach { ui.put(charts, it, 10) }
        ui.put(charts, ui.text("Atinge un grafic ca să vezi valoarea de atunci. Se măsoară la 10 secunde cât timp pagina este deschisă sau lucrează recepția SDR, și la 30 de secunde pentru tracker, mesh sau disc. Consumul vine din curentul și tensiunea raportate de telefon, deci este orientativ și nu arată numai aplicația.", 12f), 0)
        val links = ui.card(parent, "Conexiuni").apply { tag = "diag:links" }; val rows = ui.col(); ui.put(links, rows, 0)
        val past = ui.card(parent, "Istoric pe sesiuni").apply { tag = "diag:history" }; val sessions = ui.col(); ui.put(past, sessions, 4)
        ui.put(past, ui.text("O sesiune durează cel puțin un minut și ține cât timp lucrează același echipament. Se păstrează ultimele ${DiagSession.KEEP}, numai pe telefon, fără frecvențe, poziții sau indicative.", 12f), 4)
        ui.rows(past, listOf(ui.button("Salvează istoricul") { save(DiagSession.encode(DiagMonitor.history + listOfNotNull(DiagMonitor.current()?.second)), "json") }, ui.button("Șterge istoricul") {
            TrDialog(a).setTitle("Ștergi istoricul sesiunilor?").setMessage("Se șterg numai rezumatele măsurătorilor, nu și jurnalul.").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> DiagMonitor.clear() }.show() }), 2)
        var drawn = ""
        fun draw() { val l = DiagMonitor.live.points; val h = ha(); val now = DiagMonitor.links(a, h.map { it.first to it.second }, h.mapNotNull { x -> x.third?.let { "${x.first}: $it" } })
            cpu.show(DiagSeries.cpu(l), "Se măsoară…"); power.show(DiagSeries.of(l) { p -> p.powerMw?.let { it / 1000.0 } }, if (l.lastOrNull()?.charging == true) "Indisponibil cât timp telefonul se încarcă" else "Telefonul nu raportează curentul bateriei"); temp.show(DiagSeries.of(l) { p -> p.tempTenths?.let { it / 10.0 } }, "Indisponibilă"); flow.show(DiagSeries.of(l) { it.flowPct }, "Pornește recepția SDR")
            val found = DiagAdvice.of(l, now.state); val facts = now.rows + h.map { x -> x.first to (x.second?.text() ?: x.third ?: "necitit în această sesiune") }; val list = listOfNotNull(DiagMonitor.current()?.second?.let { null to it }) + DiagMonitor.history.asReversed().take(20).map { it.start to it }
            // Texts are built again only when they differ, so that a reader's place and selection stay.
            val key = listOf(found, facts, list).toString(); if (key == drawn) return; drawn = key
            advices.removeAllViews(); found.forEach { f -> ui.put(advices, ui.text(f.title, 15f, true).apply { setTextColor(tint(f.level)) }, 2); if (f.detail.isNotEmpty()) ui.put(advices, ui.text(f.detail, 13f), 8) }
            rows.removeAllViews(); facts.forEach { (n, v) -> ui.put(rows, ui.text(n, 13f, true), 0); ui.put(rows, ui.text(v, 14f), 6) }
            sessions.removeAllViews(); if (list.isEmpty()) ui.put(sessions, ui.text("Nicio sesiune încă. Pornește recepția SDR, trackerul sau un nod mesh.", 14f), 4)
            list.forEach { (at, s) -> ui.put(sessions, ui.text((if (at == null) "Acum" else SdrDiag.Style.date(at)) + " • " + s.what, 14f, true), 0); ui.put(sessions, ui.text(s.text(), 13f), 8) } }
        val mine: () -> Unit = { if (!a.isDestroyed) draw() }
        cpu.seen = { on -> if (on) { DiagMonitor.page = mine; DiagMonitor.wake(a) } else if (DiagMonitor.page === mine) DiagMonitor.page = null }
        draw()
    }
}
