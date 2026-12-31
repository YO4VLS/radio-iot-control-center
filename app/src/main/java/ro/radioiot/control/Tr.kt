package ro.radioiot.control

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.*

/**
 * Language of the interface. The sources are written in Romanian; for English the text is looked up when it is shown, so nothing that is stored,
 * compared or sent over the radio changes. What has no translation yet stays Romanian. Pure, so it can be tested without a phone.
 */
object Tr {
    const val PREF = "language"; const val ASSET = "lang_en.tsv"
    @Volatile var english = false; private set
    /** For dates and decimals on the screen. */
    val locale: java.util.Locale get() = if (english) java.util.Locale.UK else java.util.Locale.forLanguageTag("ro-RO")
    /** West on the compass: V in Romanian. */
    val west get() = if (english) "W" else "V"
    private class Pattern(val key: String, val regex: Regex, val text: List<String>, val weak: Boolean)
    private class Book(val exact: Map<String, String>, val patterns: List<Pattern>, val pieces: Map<String, List<Pair<String, String>>>)
    @Volatile private var book: Book? = null
    private val seen = object : LinkedHashMap<String, String>(256, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>) = size > 3000 }

    fun set(on: Boolean, lines: () -> Sequence<String>) { if (on && book == null) book = read(lines()); synchronized(seen) { if (on != english) seen.clear() }; english = on }
    fun apply(c: Context) { val on = runCatching { c.getSharedPreferences(AppTheme.PREFS, Context.MODE_PRIVATE).getString(PREF, "ro") }.getOrNull() == "en"
        runCatching { set(on) { c.assets.open(ASSET).bufferedReader().readLines().asSequence() } }.onFailure { english = false } }

    /** One line: Romanian, a tab, English. {} stands for a value, in the same order in both. */
    private fun read(lines: Sequence<String>): Book { val exact = HashMap<String, String>(); val patterns = ArrayList<Pattern>(); val pieces = HashMap<String, MutableMap<String, String>>()
        fun piece(ro: String, en: String) { val a = ro.trim { !it.isLetterOrDigit() }; if (a.length < 4) return; val b = en.trim { !it.isLetterOrDigit() }; if (b.isNotEmpty()) pieces.getOrPut(word(a, 0)) { LinkedHashMap() }.putIfAbsent(a, b) }
        for (l in lines) { val p = l.split('\t'); if (p.size != 2 || p[0].isEmpty()) continue; val ro = p[0].replace("\\n", "\n"); val en = p[1].replace("\\n", "\n")
            if ("{}" !in ro) { exact[ro] = en; piece(ro, en) } else { val a = ro.split("{}"); val b = en.split("{}"); if (a.size != b.size) continue
                patterns += Pattern(a.maxByOrNull { it.length }!!, Regex(a.joinToString("(.*?)", "^", "$") { Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL), b, a.sumOf { it.count(Char::isLetter) } < 8)
                a.zip(b).forEach { (x, y) -> if (x.trim().count { it == ' ' } >= 1 || x.trim().length >= 6) piece(x, y) } } }
        return Book(exact, patterns.filter { it.key.any(Char::isLetter) }.sortedByDescending { it.regex.pattern.length }, pieces.mapValues { (_, m) -> m.entries.map { it.key to it.value }.sortedByDescending { it.first.length } }) }
    private fun word(s: String, from: Int): String { var i = from; while (i < s.length && s[i].isLetterOrDigit()) i++; return s.substring(from, i) }

    fun of(s: CharSequence?): CharSequence? = if (!english || s !is String) s else of(s)
    fun of(s: String): String { val b = book; if (!english || b == null || s.none(Char::isLetter)) return s; synchronized(seen) { seen[s] }?.let { return it }
        val r = runCatching { find(b, s, 0) }.getOrDefault(s); synchronized(seen) { seen[s] = r }; return r }
    private fun find(b: Book, s: String, deep: Int): String { if (s.none(Char::isLetter)) return s; b.exact[s]?.let { return it }
        // Spaces and signs around a known text stay as they are.
        val t = s.trim { it.isWhitespace() || it in ".,;:()„”·•…–-" }; if (t.isNotEmpty() && t.length < s.length) b.exact[t]?.let { val i = s.indexOf(t); return s.substring(0, i) + it + s.substring(i + t.length) }
        if ('\n' in s) return s.split('\n').joinToString("\n") { find(b, it, deep) }
        if (deep < 3) for (p in b.patterns) if (p.key in s) { val m = p.regex.find(s) ?: continue; if (p.weak && m.groupValues.drop(1).any { !settled(it, find(b, it, deep + 1)) }) continue
            return p.text.withIndex().joinToString("") { (i, x) -> x + if (i < p.text.size - 1) find(b, m.groupValues[i + 1], deep + 1) else "" } }
        for (cut in listOf(" · ", " • ", ". ")) if (cut in s) return s.split(cut).joinToString(cut) { find(b, it, deep) }
        if (", " in s) { val l = s.split(", "); val t = l.map { find(b, it, deep) }; if (l.indices.all { settled(l[it], t[it]) }) return t.joinToString(", ") }
        return pieces(b, s) }
    /** A part that was translated, or that holds only names, numbers and units. Keeps half-translated sentences off the screen. */
    private fun settled(from: String, to: String) = from != to || !plain.containsMatchIn(from)
    private val plain = Regex("(?<![\\p{L}\\d/.:@_-])\\p{Ll}\\p{L}{3,}")
    /** Longest known pieces from left to right; whole words only. */
    private fun pieces(b: Book, s: String): String { val o = StringBuilder(); var i = 0
        while (i < s.length) { if (!s[i].isLetterOrDigit()) { o.append(s[i++]); continue }; val w = word(s, i); val hit = b.pieces[w]?.firstOrNull { (k, _) -> s.startsWith(k, i) && s.getOrNull(i + k.length)?.isLetterOrDigit() != true }
            if (hit == null) { if (w.length >= 3 && w[0].isLowerCase() && w.all(Char::isLetter)) return s; o.append(w); i += w.length } else { o.append(hit.second); i += hit.first.length } }
        return o.toString() }

    /** Hints and descriptions of controls that were filled in before they were put on the page. */
    fun dress(v: View) { if (!english) return; v.contentDescription?.let { v.contentDescription = of(it) }; if (v is TextView) v.hint?.let { v.hint = of(it) }; if (android.os.Build.VERSION.SDK_INT >= 26) v.tooltipText?.let { v.tooltipText = of(it) }
        if (v is ViewGroup && v !is AdapterView<*>) for (i in 0 until v.childCount) dress(v.getChildAt(i)) }
}

/** The usual controls, showing their text in the chosen language. */
open class TrButton(c: Context) : Button(c) { override fun setText(s: CharSequence?, t: BufferType?) = super.setText(Tr.of(s), t) }
class TrCheck(c: Context) : CheckBox(c) { override fun setText(s: CharSequence?, t: BufferType?) = super.setText(Tr.of(s), t) }
class TrSwitch(c: Context) : Switch(c) { override fun setText(s: CharSequence?, t: BufferType?) = super.setText(Tr.of(s), t) }
class TrAdapter<T>(c: Context, layout: Int, l: List<T>) : ArrayAdapter<T>(c, layout, l) {
    private fun show(v: View) = v.also { (it as? TextView)?.let { x -> if (Tr.english) x.text = Tr.of(x.text.toString()) } }
    override fun getView(i: Int, v: View?, p: ViewGroup) = show(super.getView(i, v, p)); override fun getDropDownView(i: Int, v: View?, p: ViewGroup) = show(super.getDropDownView(i, v, p))
}
class TrDialog(c: Context) : android.app.AlertDialog.Builder(c) {
    private fun all(l: Array<out CharSequence>?): Array<CharSequence>? = l?.map { Tr.of(it) ?: it }?.toTypedArray()
    override fun setTitle(s: CharSequence?) = super.setTitle(Tr.of(s))!!
    override fun setMessage(s: CharSequence?) = super.setMessage(Tr.of(s))!!
    override fun setPositiveButton(s: CharSequence?, f: android.content.DialogInterface.OnClickListener?) = super.setPositiveButton(Tr.of(s), f)!!
    override fun setNegativeButton(s: CharSequence?, f: android.content.DialogInterface.OnClickListener?) = super.setNegativeButton(Tr.of(s), f)!!
    override fun setNeutralButton(s: CharSequence?, f: android.content.DialogInterface.OnClickListener?) = super.setNeutralButton(Tr.of(s), f)!!
    override fun setItems(l: Array<out CharSequence>?, f: android.content.DialogInterface.OnClickListener?) = super.setItems(all(l), f)!!
    override fun setSingleChoiceItems(l: Array<out CharSequence>?, n: Int, f: android.content.DialogInterface.OnClickListener?) = super.setSingleChoiceItems(all(l), n, f)!!
    override fun setMultiChoiceItems(l: Array<out CharSequence>?, on: BooleanArray?, f: android.content.DialogInterface.OnMultiChoiceClickListener?) = super.setMultiChoiceItems(all(l), on, f)!!
    override fun create(): android.app.AlertDialog = super.create().also { d -> d.window?.decorView?.let(TypeRule::watch) }
    override fun setView(v: View?): android.app.AlertDialog.Builder { v?.let(Tr::dress); return super.setView(v)!! }
}
/** Text drawn on graphs. */
fun android.graphics.Canvas.drawSaid(s: String, x: Float, y: Float, p: android.graphics.Paint) = drawText(Tr.of(s), x, y, p)
