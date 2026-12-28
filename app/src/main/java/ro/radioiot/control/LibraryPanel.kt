package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Something the application keeps on the phone and the owner may delete. */
class Stored(val key: String, val name: String, val about: String, val files: (Context) -> List<File>, val wipe: ((Context) -> Unit)?, val again: Boolean = false) {
    fun size(c: Context) = files(c).sumOf { f -> if (f.isDirectory) f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else f.length() }
    companion object {
        private fun f(c: Context, vararg n: String) = n.map { File(c.filesDir, it) }
        private fun drop(l: List<File>) = l.forEach { if (it.isDirectory) it.listFiles().orEmpty().forEach { x -> x.deleteRecursively() } else it.delete() }
        private fun plain(key: String, name: String, about: String, again: Boolean, files: (Context) -> List<File>) = Stored(key, name, about, files, { drop(files(it)) }, again)
        val all = listOf(
            plain("tiles", "Hărți descărcate", "Străzile văzute pe hartă. Se descarcă din nou la nevoie.", true) { listOf(File(it.cacheDir, "aprs-osm-tiles")) },
            plain("terrain", "Relief", "Înălțimile folosite de laborator. Se descarcă din nou la nevoie.", true) { f(it, "terrain") },
            plain("cache", "Prognoze și rapoarte recente", "Meteo și propagare. Se descarcă din nou.", true) { c -> c.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("met-") || it.name.startsWith("prop-") } },
            plain("lists", "Liste descărcate", "Receptoare online și locuri din lume. Se descarcă din nou, la cererea ta.", true) { f(it, "sdr-directory.json", "places-world.tsv") },
            Stored("aprs", "Istoric APRS", "Stații, trasee și mesaje primite, inclusiv traseul tău.", { f(it, "aprs") }, { AprsStore.clear() }),
            plain("signal", "Măsurători de semnal", "Hărțile de semnal Wi-Fi și mobil făcute de tine.", false) { f(it, "signal") },
            Stored("logs", "Jurnalul aplicației", "Ajută la găsirea problemelor. Dacă ai o problemă nerezolvată, trimite-l înainte.", { f(it, "logs") }, { AppLog.clear(it) }),
            Stored("mesh", "Mesaje MeshCore și Meshtastic", "Câte un fișier pentru fiecare nod. Se șterg din paginile lor.", { c -> c.filesDir.listFiles().orEmpty().filter { it.name.startsWith("meshcore-") || it.name.startsWith("meshtastic-") } }, null),
            Stored("work", "Jurnal QSO, EmComm, sateliți", "Munca ta. Se șterge numai din paginile respective.", { f(it, "qso", "emcomm", "satellites") }, null))
        fun words(n: Long) = when { n < 1024 -> "$n B"; n < 1 shl 20 -> "${n / 1024} KB"; n < 1 shl 30 -> String.format(Locale.ROOT, "%.1f MB", n / 1048576.0).replace('.', ','); else -> String.format(Locale.ROOT, "%.2f GB", n / 1073741824.0).replace('.', ',') }
    }
}

/** Recordings, pictures and the space taken by the application. */
class LibraryPanel(private val a: Activity, private val root: LinearLayout) {
    companion object { const val SAVE = 7981; private var pending: File? = null
        fun fileResult(a: Activity, to: Uri) { val f = pending ?: return; pending = null; val app = a.applicationContext; Thread { val r = runCatching { app.contentResolver.openOutputStream(to)?.use { o -> f.inputStream().use { it.copyTo(o) } } ?: error("Fișier indisponibil") }; a.runOnUiThread { Notice.makeText(a, r.fold({ "Salvat" }, { "Nesalvat: ${it.message}" }), Notice.LENGTH_LONG).show() } }.start() } }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val page = AprsPage(a, ui); private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor(); @Volatile private var closed = false
    private var player: MediaPlayer? = null; private var playing: File? = null; private var shown = 30; private var picked: Library.Kind? = null; private var open: File? = null
    private lateinit var total: TextView; private lateinit var list: LinearLayout; private lateinit var space: LinearLayout; private lateinit var chips: LinearLayout
    fun close() { closed = true; hush(); io.shutdownNow(); main.removeCallbacksAndMessages(null) }
    private fun hush() { runCatching { player?.release() }; player = null; playing = null }

    fun render() {
        ui.put(root, ui.text("Înregistrări și spațiu", 24f, true), 6)
        val c = ui.card(root, "Spațiu folosit"); total = ui.text("Se calculează…", 15f).apply { tag = "lib:total" }; ui.put(c, total, 6)
        ui.labeled(c, "Înregistrările pot ocupa cel mult", form.spinner(Library.limits.map { if (it < 1024) "$it MB" else "${it / 1024} GB" }, Library.limits.indexOf(Library.limit(a)).coerceAtLeast(0)) { Library.setLimit(a, Library.limits[it]); show() }, "La limită, înregistrarea se oprește și te anunț. Nu se șterge nimic singur. O oră de sunet ocupă aproape 350 MB.")
        ui.put(c, check("Salvează singur imaginile și textele decodate", Library.auto(a), "lib:auto") { Library.setAuto(a, it) }, 0); ui.put(c, check("Păstrează și sunetul fiecărei imagini SSTV", Library.sound(a), "lib:sound") { Library.setSound(a, it) }, 0)
        val r = ui.card(root, "Înregistrări"); chips = page.column(); ui.put(r, chips, 4); list = page.column(); ui.put(r, list, 0)
        val s = ui.card(root, "Ce mai ține aplicația minte"); space = page.column(); ui.put(s, space, 0)
        show()
    }
    private fun check(t: String, on: Boolean, key: String, set: (Boolean) -> Unit) = CheckBox(a).apply { text = t; tag = key; isChecked = on; minHeight = ui.dp(48); setTextColor(ui.fg); setOnCheckedChangeListener { _, v -> set(v) } }
    private fun show() { io.execute {
        val busy = RxRecorder.file; Library.items(a).filter { it.kind == Library.Kind.SOUND && it.file != busy }.forEach { runCatching { WavFile.repair(it.file) } }
        val items = Library.items(a); val sizes = Stored.all.map { it to it.size(a) }; val free = a.filesDir.usableSpace
        main.post { if (!closed) { fill(items); kept(sizes); val mine = items.sumOf { it.size }; total.text = "Înregistrări: ${Stored.words(mine)} din ${Stored.words(Library.limit(a).toLong() shl 20)}\nRestul datelor: ${Stored.words(sizes.sumOf { it.second })}\nLiber pe telefon: ${Stored.words(free)}" } } } }
    private fun ask(title: String, text: String, go: () -> Unit) = AlertDialog.Builder(a).setTitle(title).setMessage(text).setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> if (!closed) go() }.show()
    private fun wipe(l: List<File>) { val busy = RxRecorder.file; if (playing in l) hush(); io.execute { val left = l.count { it != busy && !it.delete() }; main.post { if (!closed) { if (left > 0) form.toast("$left fișiere nu au putut fi șterse"); show() } } } }

    private fun fill(items: List<Library.Item>) {
        chips.removeAllViews(); list.removeAllViews(); if (items.isEmpty()) { ui.put(list, ui.text("Încă nimic. Aici apar trecerile înregistrate, imaginile SSTV și textele decodate.", 14f).apply { tag = "lib:empty" }); return }
        ui.rows(chips, (listOf<Library.Kind?>(null) + Library.Kind.entries).map { k -> ui.chip((k?.title ?: "Toate") + " (${items.count { k == null || it.kind == k }})", k == picked) { picked = k; fill(items) }.apply { tag = "lib:kind:${k?.ext ?: "all"}" } }, 2, 4)
        val l = items.filter { picked == null || it.kind == picked }; val day = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT)
        l.take(shown).forEachIndexed { n, i -> val busy = i.file == RxRecorder.file
            page.option(when (i.kind!!) { Library.Kind.SOUND -> "sound"; Library.Kind.PICTURE -> "camera"; else -> "note" }, i.title, day.format(Date(i.at)) + (if (i.kind == Library.Kind.SOUND) " · ${SatGuide.span((WavFile.seconds(i.file) * 1000).toLong())}" else "") + " · ${Stored.words(i.size)}" + if (busy) " · se înregistrează" else "", "lib:item:$n") { open = if (open == i.file) null else i.file; fill(items) }.also { ui.put(list, it, 4) }
            if (open == i.file && !busy) details(i, items) }
        if (l.size > shown) ui.put(list, ui.button("Arată mai multe", ButtonKind.NORMAL) { shown += 30; fill(items) }, 6)
        ui.put(list, ui.button("Șterge " + (picked?.title?.lowercase() ?: "toate înregistrările"), ButtonKind.DANGER) { ask("Ștergi ${l.size} fișiere?", "Se eliberează ${Stored.words(l.sumOf { it.size })}. Nu se pot recupera. Copiile salvate în telefon rămân.") { wipe(l.map { it.file }) } }.apply { tag = "lib:wipe" }, 8)
    }
    private fun details(i: Library.Item, items: List<Library.Item>) { val box = page.column().apply { setPadding(ui.dp(8), 0, ui.dp(8), ui.dp(8)) }; ui.put(list, box, 8)
        val act = ArrayList<android.view.View>()
        when (i.kind!!) {
            Library.Kind.PICTURE -> { val o = BitmapFactory.Options().apply { inSampleSize = 1 }; ui.put(box, ImageView(a).apply { adjustViewBounds = true; setImageBitmap(BitmapFactory.decodeFile(i.file.path, o)); contentDescription = i.title; tag = "lib:picture" }, 6) }
            Library.Kind.TEXT -> ui.put(box, ui.text(runCatching { i.file.readText().take(20000) }.getOrDefault("Fișierul nu poate fi citit"), 13f).apply { setTextIsSelectable(true) }, 6)
            Library.Kind.SOUND -> { act += ui.button(if (playing == i.file) "■ Oprește" else "▶ Ascultă", ButtonKind.NORMAL) { val same = playing == i.file; hush(); if (!same) try { player = MediaPlayer().apply { setDataSource(i.file.path); setOnCompletionListener { hush(); if (!closed) fill(items) }; prepare(); start() }; playing = i.file } catch (e: Exception) { hush(); form.toast("Nu se poate reda: ${e.message}") }; fill(items) }.apply { tag = "lib:play" }
                act += ui.button("Caută imagini SSTV", ButtonKind.NORMAL) { hunt(i) }.apply { tag = "lib:sstv" } }
        }
        act += ui.button("Salvează în telefon", ButtonKind.NORMAL) { keep(i) }.apply { tag = "lib:export" }; act += ui.button("Șterge", ButtonKind.DANGER) { ask("Ștergi „${i.title}”?", "Fișierul nu se poate recupera.") { wipe(listOf(i.file)) } }.apply { tag = "lib:delete" }; ui.rows(box, act, 2, 4)
    }
    private fun keep(i: Library.Item) { if (Build.VERSION.SDK_INT >= 29) io.execute { val r = runCatching { Library.export(a, i) }; main.post { if (!closed) form.toast(r.fold({ "Salvat în $it" }, { "Nesalvat: ${it.message}" })) } }
        else { pending = i.file; a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(when (i.kind) { Library.Kind.PICTURE -> "image/png"; Library.Kind.SOUND -> "audio/x-wav"; else -> "text/plain" }).putExtra(Intent.EXTRA_TITLE, i.file.name), SAVE) } }
    private fun hunt(i: Library.Item) { form.toast("Caut imagini în înregistrare…"); io.execute { var n = 0; val r = runCatching { val w = SstvWatch { m, s, whole -> n++; SstvAuto.save(a.applicationContext, m, s, whole).get() }; WavFile.stream(i.file) { p -> w.feed(p); !closed }; w.finish() }; main.post { if (!closed) { form.toast(r.exceptionOrNull()?.let { "Căutarea s-a oprit: ${it.message}" } ?: if (n == 0) "Nicio imagine SSTV în înregistrare" else "Imagini găsite: $n"); show() } } } }

    private fun kept(l: List<Pair<Stored, Long>>) { space.removeAllViews(); val again = l.filter { it.first.again }; val sum = again.sumOf { it.second }
        ui.put(space, ui.button("Eliberează ${Stored.words(sum)} care se descarcă din nou", ButtonKind.NORMAL) { ask("Ștergi datele descărcate?", "Hărțile, relieful, prognozele și listele se descarcă din nou când ai nevoie de ele și ai internet.") { again.forEach { it.first.wipe?.invoke(a) }; show() } }.apply { tag = "lib:free"; isEnabled = sum > 0 }, 8)
        l.forEach { (s, n) -> ui.put(space, ui.text("${s.name} · ${Stored.words(n)}", 15.5f, true).apply { tag = "lib:size:${s.key}" }, 0); ui.put(space, ui.text(s.about, 13f), 2)
            s.wipe?.let { w -> if (n > 0) ui.put(space, ui.button("Șterge: ${s.name.lowercase()}", ButtonKind.NORMAL) { ask("Ștergi: ${s.name.lowercase()}?", s.about + " Se eliberează ${Stored.words(n)}.") { w(a); main.postDelayed({ if (!closed) show() }, 400) } }.apply { tag = "lib:clear:${s.key}" }, 10) } ?: ui.put(space, ui.text("", 6f), 4) } }
}
