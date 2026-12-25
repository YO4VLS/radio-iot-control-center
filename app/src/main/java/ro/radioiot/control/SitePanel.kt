package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*

/** Plans of the house and the yard. Nothing is loaded before a project is opened, and nothing runs after the page is left. */
class SitePanel(private val a: Activity, private val root: LinearLayout) {
    companion object { const val IMAGE = 7994
        /** Kept while the screen is rotated or another page is visited; it holds only numbers, never the image. */
        private var session: PlanEditor? = null }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper())
    private var closed = false; private var view: SitePlanView? = null; private var shown: String? = null; private var generation = 0
    private lateinit var tools: LinearLayout; private lateinit var details: LinearLayout; private lateinit var state: TextView
    private var scaling = true; private var importLevel = 0

    fun render() { if (session == null) projects() else editor() }
    fun close() { closed = true; generation++; view?.bitmap = null; view = null }
    /** The first press leaves the plan, the second one the module. */
    fun back(): Boolean { val e = session ?: return false
        if (e.draft.isNotEmpty()) { AlertDialog.Builder(a).setTitle("Renunți la linia începută?").setNegativeButton("Continuă desenul", null).setPositiveButton("Renunță") { _, _ -> e.cancel(); leave() }.show(); return true }
        leave(); return true }
    private fun leave() { session = null; view?.bitmap = null; view = null; shown = null; generation++; projects() }
    private fun work(what: String, f: () -> (() -> Unit)?) { val c = a.applicationContext; SiteStore.queue.execute { val r = runCatching(f); main.post { if (r.isFailure) { val e = r.exceptionOrNull(); AppLog.event(c, "CASĂ ȘI CURTE", "$what: ${e?.javaClass?.simpleName}"); if (!a.isDestroyed) form.toast("$what: ${if (e is OutOfMemoryError) "memorie insuficientă" else e?.message ?: "eroare"}") } else if (!closed) r.getOrNull()?.invoke() } } }
    private fun attempt(f: () -> Unit): Boolean = try { f(); true } catch (e: IllegalArgumentException) { form.toast(e.message ?: "Operație imposibilă"); false }

    // Projects
    private fun projects() {
        root.removeAllViews(); ui.put(root, ui.text("Casă și curte", 26f, true), 4)
        ui.put(root, ui.text("Planul locuinței și al terenului, făcut de tine. Rămâne pe telefon; modulul nu folosește internetul, GPS-ul sau camera.", 14f), 12)
        ui.put(root, ui.button("Proiect nou", ButtonKind.PRIMARY) { ask("Proiect nou", "Numele proiectului", "Casa mea", "Creează") { n -> attempt { open(PlanEditor(SiteStore.newId(), PlanEditor.blank(n)), true) } } }.apply { tag = "site:new" })
        val box = ui.col(); ui.put(root, box, 0); ui.put(box, ui.text("Citesc proiectele…", 14f)); val g = ++generation
        work("Lista proiectelor") { val l = SiteStore.list(a); { if (g == generation) { box.removeAllViews(); if (l.isEmpty()) ui.put(box, ui.text("Niciun proiect încă.", 14f)); l.forEach { entry(box, it) } } } }
        val c = ui.card(root, "Cum obții un plan bun")
        ui.put(c, ui.text("1. Cea mai exactă sursă este planul din documentația cadastrală sau releveul casei: fotografie ori PDF.\n2. Stabilește scara cu o distanță cunoscută, cât mai lungă.\n3. Fără plan, măsoară camerele cu ruleta și adaugă-le după dimensiuni.\n\nFolosește imagini proprii sau pentru care ai dreptul. Termenii Google Maps nu permit exportul imaginilor din satelit și nici trasarea după ele.", 14f))
        ui.put(c, ui.text("Schița este orientativă și nu stabilește legal limita proprietății.", 13f, true), 4)
    }
    private fun entry(box: LinearLayout, x: SiteStore.Entry) { val c = ui.card(box, x.name)
        ui.put(c, ui.text(x.problem?.let { "Nu poate fi citit: $it" } ?: ("Modificat " + SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).format(Date(x.changed))), 13f), 6)
        val delete = ui.button("Șterge", ButtonKind.DANGER) { AlertDialog.Builder(a).setTitle("Ștergi „${x.name}”?").setMessage("Se șterg planurile și copiile imaginilor din aplicație. Nu se poate anula.").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> work("Ștergere") { SiteStore.delete(a, x.id); { projects() } } }.show() }
        ui.rows(c, if (x.problem == null) listOf(ui.button("Deschide", ButtonKind.PRIMARY) { val g = generation; work("Deschidere") { val p = SiteStore.load(a, x.id); { if (g == generation) open(PlanEditor(x.id, p), false) } } }.apply { tag = "site:open" }, delete) else listOf(delete), 2) }
    private fun open(e: PlanEditor, save: Boolean) { session = e; generation++; if (save) store(e); editor() }
    private fun store(e: PlanEditor) { val p = e.project; val c = a.applicationContext; work("Planul nu a fost salvat") { SiteStore.save(c, e.id, p); null } }

    // Editor
    private fun editor() { val e = session ?: return projects(); root.removeAllViews(); shown = null
        ui.put(root, ui.text(e.project.name, 24f, true).apply { tag = "site:title" }, 6)
        ui.rows(root, listOf(ui.button("Proiecte") { back() }.apply { tag = "site:back" }, ui.button("Redenumește") { ask("Redenumește proiectul", "Nume", e.project.name, "Salvează") { n -> if (attempt { e.rename(n) }) { store(e); editor() } } }), 2)
        val names = names(e); val levels = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false }; val line = LinearLayout(a); e.project.levels.forEachIndexed { i, l -> line.addView(ui.chip(l.name, i == e.level) { if (i != e.level) { e.open(i); editor() } }.apply { tag = "site:level:$i" }) }
        line.addView(ui.chip("+ Plan") { ask("Plan nou", "De exemplu Etaj 1, Pod, Garaj", "", "Adaugă") { n -> if (attempt { e.addLevel(n) }) { store(e); editor() } } }); levels.addView(line); ui.put(root, levels, 6)
        val v = SitePlanView(a, e, { saved -> if (saved) store(e); refresh() }, form::toast).apply { tag = "site:plan"; background = ui.shape(ui.surface, 12, ui.stroke); clipToOutline = true }; view = v
        root.addView(v, LinearLayout.LayoutParams(-1, (a.resources.displayMetrics.heightPixels * .52).toInt().coerceAtLeast(ui.dp(280))).apply { bottomMargin = ui.dp(6) })
        ui.rows(root, listOf(ui.button("Anulează") { e.undo(); store(e); if (names(e) != names) editor() else refresh() }.apply { tag = "site:undo" }, ui.button("Refă") { e.redo(); store(e); if (names(e) != names) editor() else refresh() }.apply { tag = "site:redo" }, ui.button("Tot planul") { v.fit() }, ui.button("＋") { v.zoomBy(1.5) }.apply { contentDescription = "Mărește" }, ui.button("－") { v.zoomBy(1 / 1.5) }.apply { contentDescription = "Micșorează" }), 5, 4)
        state = ui.text("", 15f, true).apply { tag = "site:state" }; ui.put(root, state, 6); tools = ui.col(); ui.put(root, tools, 0); details = ui.col(); ui.put(root, details, 0)
        if (e.draft.isNotEmpty()) v.tool = PlanTool.DRAW; v.square = e.kind.square; refresh()
    }
    /** Shown in the header and on the chips, so undoing a new name must draw them again. */
    private fun names(e: PlanEditor) = listOf(e.project.name) + e.project.levels.map { it.name }
    private fun choose(t: PlanTool) { val e = session ?: return; if (t != PlanTool.DRAW && e.draft.isNotEmpty()) { form.toast("Termină întâi linia începută"); return }; if (t == PlanTool.DRAW) { e.selected = null; e.corner = null }; view?.tool = t; refresh() }
    private fun refresh() { val e = session ?: return; val v = view ?: return; picture(e, v); v.invalidate()
        root.findViewWithTag<View>("site:undo")?.isEnabled = e.canUndo; root.findViewWithTag<View>("site:redo")?.isEnabled = e.canRedo
        if (v.tool == PlanTool.SHIFT && e.shape == null || v.tool == PlanTool.POINTS && e.current.image == null) v.tool = PlanTool.SELECT
        val l = e.current; val s = e.shape; val i = l.image
        state.text = when { v.tool == PlanTool.POINTS -> if (v.marks.size < 2) "Atinge punctul ${if (v.marks.isEmpty()) "A" else "B"}. Mărește planul pentru precizie." else "Trage A și B pentru corectare, apoi continuă."
            v.tool == PlanTool.DRAW -> if (e.draft.isEmpty()) "Atinge primul colț: ${e.kind.label.lowercase()}." else "${e.draft.size} colțuri. Atinge primul colț ca să închizi conturul."
            v.tool == PlanTool.SHIFT -> "Trage forma la locul ei."
            i != null && !i.scaled -> "Imaginea nu are scară. Stabilește o distanță cunoscută, altfel nu există metri."
            s != null -> "${s.title}: trage un colț pentru corectare."
            l.shapes.isEmpty() -> "Plan gol. Adaugă o imagine, desenează sau adaugă o cameră după dimensiuni."
            else -> "Atinge o linie sau o cameră pentru detalii." }
        tools.removeAllViews()
        if (v.tool == PlanTool.POINTS) ui.rows(tools, listOf(ui.button(if (scaling) "Scrie distanța A–B" else "Îndreaptă imaginea", ButtonKind.PRIMARY) { apply(e, v) }.apply { tag = "site:apply"; isEnabled = v.marks.size == 2 }, ui.button("Renunță") { choose(PlanTool.SELECT) }), 2)
        else ui.rows(tools, listOf(ui.chip("Selectează", v.tool == PlanTool.SELECT) { choose(PlanTool.SELECT) }.apply { tag = "site:select" }, ui.chip("Desenează", v.tool == PlanTool.DRAW) { choose(PlanTool.DRAW) }.apply { tag = "site:draw" }, ui.chip("Cameră după dimensiuni") { rectangle(e, v) }.apply { tag = "site:room" }), 3)
        if (v.tool == PlanTool.DRAW) { ui.rows(tools, PlanKind.entries.map { k -> ui.chip(k.label, k == e.kind) { e.kind = k; v.square = k.square; refresh() }.apply { tag = "site:kind:${k.name}" } }, 3)
            ui.put(tools, CheckBox(a).apply { text = "Unghiuri drepte când linia este aproape dreaptă"; setTextColor(ui.fg); isChecked = v.square; setOnCheckedChangeListener { _, on -> v.square = on } }, 4)
            ui.rows(tools, listOf(ui.button("Închide conturul", ButtonKind.PRIMARY) { finish(e, v, true) }.apply { tag = "site:close"; isEnabled = e.draft.size >= 3 }, ui.button("Lasă linie deschisă") { finish(e, v, false) }.apply { isEnabled = e.draft.size >= 2 }, ui.button("Renunță la linie") { e.cancel(); refresh() }.apply { isEnabled = e.draft.isNotEmpty() }), 3) }
        details.removeAllViews(); if (v.tool == PlanTool.DRAW || v.tool == PlanTool.POINTS) return
        if (s != null) selected(e, v, s) else summary(l); image(e, v); plan(e)
    }
    private fun finish(e: PlanEditor, v: SitePlanView, closed: Boolean) { if (attempt { e.finish(closed) }) { v.tool = PlanTool.SELECT; store(e); refresh() } }
    /** The image is read only for the plan on the screen; the previous one is released. */
    private fun picture(e: PlanEditor, v: SitePlanView) { val f = e.current.image?.file; if (f == shown) return; shown = f; v.bitmap = null; if (f == null) return; val c = a.applicationContext; work("Imaginea planului") { val b = SiteStore.image(c, e.id, f); { if (view === v && shown == f) v.bitmap = b } } }

    private fun selected(e: PlanEditor, v: SitePlanView, s: PlanShape) { val c = ui.card(details, s.title); val metric = e.current.metric(s); val cross = PlanMath.crosses(s)
        ui.put(c, ui.text(listOfNotNull(s.kind.label, s.source.label.lowercase(), if (!metric) "fără scară" else (if (s.closed) "perimetru " else "lungime ") + PlanMath.metres(PlanMath.length(s)), if (s.closed && metric && !cross) "suprafață " + PlanMath.square(PlanMath.area(s.points)) else null).joinToString(" • "), 14f).apply { tag = "site:measure" }, 6)
        if (cross) ui.put(c, ui.text("Laturile se intersectează; suprafața nu poate fi calculată.", 14f, true), 6)
        ui.rows(c, listOf(ui.button("Nume, tip, sursă") { describe(e, s) }, ui.button("Lungimea unei laturi") { side(e, v, s) }.apply { tag = "site:side"; isEnabled = metric }, ui.chip("Mută forma", v.tool == PlanTool.SHIFT) { choose(if (v.tool == PlanTool.SHIFT) PlanTool.SELECT else PlanTool.SHIFT) },
            ui.button("Adaugă colț") { pickSide(s, "Pe ce latură?") { attempt { e.split(it) }; store(e); refresh() } }, ui.button("Șterge colțul ales") { if (attempt { e.removeCorner() }) { store(e); refresh() } }.apply { isEnabled = e.corner != null }, ui.button("Șterge linia", ButtonKind.DANGER) { e.remove(); store(e); refresh(); form.toast("Șters. „Anulează” o aduce înapoi.") }), 2) }
    private fun summary(l: PlanLevel) { if (l.shapes.isEmpty()) return; val c = ui.card(details, "Pe acest plan"); l.shapes.forEach { s -> ui.put(c, ui.button(s.title + if (l.metric(s) && s.closed && !PlanMath.crosses(s)) " • " + PlanMath.square(PlanMath.area(s.points)) else if (l.metric(s)) " • " + PlanMath.metres(PlanMath.length(s)) else " • fără scară") { session?.selected = s.id; refresh() }, 2) } }
    private fun image(e: PlanEditor, v: SitePlanView) { val i = e.current.image; val c = ui.card(details, "Imaginea de fundal")
        ui.put(c, ui.text(if (i == null) "Plan fotografiat, PDF din documentația cadastrală sau o fotografie de sus. Originalul rămâne neschimbat; aplicația păstrează o copie redusă, fără datele ascunse din fotografie." else if (i.scaled) "Are scară. Liniile trasate peste ea urmează imaginea la rescalare și rotire." else "Fără scară. Caută o latură scrisă pe plan sau măsoară una cu ruleta.", 13f), 6)
        val pick = ui.button(if (i == null) "Adaugă imagine sau PDF" else "Altă imagine", if (i == null) ButtonKind.PRIMARY else ButtonKind.NORMAL) { importLevel = e.level; runCatching { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf")), IMAGE) }.onFailure { form.toast("Nu există o aplicație pentru alegerea fișierelor") } }.apply { tag = "site:image" }
        if (i == null) { ui.put(c, pick); return }
        ui.rows(c, listOf(ui.button(if (i.scaled) "Schimbă scara" else "Stabilește scara", if (i.scaled) ButtonKind.NORMAL else ButtonKind.PRIMARY) { scaling = true; choose(PlanTool.POINTS) }.apply { tag = "site:scale" }, ui.button("Îndreaptă după un perete") { scaling = false; choose(PlanTool.POINTS) }, ui.button("Rotește 90°") { e.quarter(); store(e); refresh(); v.fit() }, pick,
            ui.button("Scoate imaginea", ButtonKind.DANGER) { e.removeImage(); store(e); refresh(); form.toast("Scoasă. „Anulează” o aduce înapoi.") }), 2)
        ui.labeled(c, "Vizibilitatea imaginii", SeekBar(a).apply { max = 100; progress = v.opacity; setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(b: SeekBar?, n: Int, user: Boolean) { v.opacity = n }; override fun onStartTrackingTouch(b: SeekBar?) {}; override fun onStopTrackingTouch(b: SeekBar?) {} }) }) }
    private fun plan(e: PlanEditor) = ui.rows(details, listOf(ui.button("Redenumește planul") { ask("Redenumește planul", "Nume", e.current.name, "Salvează") { n -> if (attempt { e.renameLevel(n) }) { store(e); editor() } } }, ui.button("Șterge planul „${e.current.name}”", ButtonKind.DANGER) { if (attempt { e.removeLevel() }) { store(e); editor(); form.toast("Șters. „Anulează” îl aduce înapoi.") } }), 2)

    // Dialogs
    private fun dialog(title: String, content: View, yes: String, act: () -> Boolean) { val d = AlertDialog.Builder(a).setTitle(title).setView(ScrollView(a).apply { addView(content) }).setNegativeButton("Renunță", null).setPositiveButton(yes, null).create()
        // A wrong value keeps the dialog open with what was typed.
        d.setOnShowListener { d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if (act()) d.dismiss() } }; d.show() }
    private fun box() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }
    private fun ask(title: String, caption: String, value: String, yes: String, act: (String) -> Unit) { val b = box(); val f = form.field(value); ui.labeled(b, caption, f); dialog(title, b, yes) { if (f.text.isBlank()) { f.error = "Scrie un nume"; false } else { act(f.text.toString()); true } } }
    private fun metres(f: EditText): Double? = PlanMath.parse(f.text.toString()).also { if (it == null) f.error = "Lungime în metri, de exemplu 4,20" }
    private fun number(value: String = "") = form.field(value).apply { hint = "ex. 4,20" }
    private fun apply(e: PlanEditor, v: SitePlanView) { if (v.marks.size != 2) return; val (p, q) = v.marks.toList()
        fun done() { v.tool = PlanTool.SELECT; store(e); refresh(); v.fit() }
        if (!scaling) { if (attempt { e.straighten(p, q) }) done(); return }
        val b = box(); val f = number(); ui.labeled(b, "Distanța reală dintre A și B, în metri", f); ui.put(b, ui.text("O distanță lungă dă o scară mai bună: o greșeală de 10 cm la 2 m înseamnă 5%, la 20 m numai 0,5%.", 13f)); dialog("Scara imaginii", b, "Aplică") { val m = metres(f); if (m != null && attempt { e.scaleImage(p, q, m) }) { done(); true } else false } }
    private fun rectangle(e: PlanEditor, v: SitePlanView) { if (e.draft.isNotEmpty()) { form.toast("Termină întâi linia începută"); return }; if (e.current.image?.scaled == false) { form.toast("Stabilește întâi scara imaginii"); return }
        val b = box(); val name = form.field(""); val w = number(); val h = number(); val k = listOf(PlanKind.ROOM, PlanKind.HOUSE, PlanKind.OTHER); val kind = form.spinner(k.map { it.label })
        ui.labeled(b, "Nume (opțional)", name); ui.labeled(b, "Tip", kind); ui.labeled(b, "Lățime, în metri", w); ui.labeled(b, "Lungime, în metri", h); ui.put(b, ui.text("Apare în mijlocul ecranului; o muți cu „Mută forma”.", 13f))
        dialog("Cameră după dimensiuni", b, "Adaugă") { val x = metres(w); val y = metres(h); if (x != null && y != null && attempt { e.rectangle(k[kind.selectedItemPosition], name.text.toString(), x, y, v.middle()) }) { v.tool = PlanTool.SHIFT; store(e); refresh(); true } else false } }
    private fun describe(e: PlanEditor, s: PlanShape) { val b = box(); val name = form.field(s.name); val kind = form.spinner(PlanKind.entries.map { it.label }, s.kind.ordinal); val source = form.spinner(PlanSource.entries.map { it.label }, s.source.ordinal)
        ui.labeled(b, "Nume", name); ui.labeled(b, "Tip", kind); ui.labeled(b, "De unde știi poziția", source); dialog("Detalii", b, "Salvează") { e.describe(PlanKind.entries[kind.selectedItemPosition], name.text.toString(), PlanSource.entries[source.selectedItemPosition]); store(e); refresh(); true } }
    private fun pickSide(s: PlanShape, title: String, act: (Int) -> Unit) { val metric = session?.current?.metric(s) == true; AlertDialog.Builder(a).setTitle(title).setItems((0 until s.edges).map { "Latura ${it + 1}" + if (metric) " • " + PlanMath.metres(s.edge(it)) else "" }.toTypedArray()) { _, i -> act(i) }.setNegativeButton("Renunță", null).show() }
    private fun side(e: PlanEditor, v: SitePlanView, s: PlanShape) = pickSide(s, "Ce latură ai măsurat?") { i -> e.corner = s.end(i); v.invalidate(); val b = box(); val f = number(String.format(Locale.forLanguageTag("ro-RO"), "%.2f", s.edge(i))); ui.labeled(b, "Lungimea reală, în metri", f); ui.put(b, ui.text("Se mută colțul marcat de la capătul laturii. Latura următoare se modifică și ea.", 13f)); dialog("Latura ${i + 1}", b, "Aplică") { val m = metres(f); if (m != null && attempt { e.edgeLength(i, m) }) { store(e); refresh(); true } else false } }

    fun fileResult(result: Int, data: Intent?) { val uri = data?.data ?: return; if (result != Activity.RESULT_OK) return; val e = session; if (e == null) { form.toast("Proiectul s-a închis între timp. Deschide-l și alege din nou imaginea."); return }
        val c = a.applicationContext; val target = importLevel.coerceIn(0, e.project.levels.size - 1); state.text = "Pregătesc imaginea…"
        fun take(f: java.io.File, page: Int) = work("Imagine") { val r = try { SiteStore.import(c, e.id, f, page) } finally { f.delete() }; { if (session === e) { val other = e.level != target; if (other) e.open(target); e.image(r.first, r.second, r.third); store(e); if (other) editor() else { refresh(); view?.fit() } } } }
        work("Imagine") { val f = SiteStore.fetch(c, uri); val n = try { SiteStore.pages(f) } catch (x: Exception) { f.delete(); throw x }; { if (n <= 1) take(f, 0) else { var picked = false; AlertDialog.Builder(a).setTitle("Ce pagină conține planul?").setItems((1..n.coerceAtMost(100)).map { "Pagina $it" }.toTypedArray()) { _, i -> picked = true; take(f, i) }.setOnDismissListener { if (!picked) { f.delete(); refresh() } }.show() } } } }
}
