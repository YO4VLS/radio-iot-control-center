package ro.radioiot.control

import android.app.Activity
import android.view.Gravity
import android.view.KeyEvent
import android.widget.LinearLayout
import android.widget.ScrollView

/** Ctrl shortcuts chosen by the owner. A press is Ctrl, with or without Shift, and a letter, a digit or the comma. No command transmits, writes or connects. */
object Shortcuts {
    data class Press(val code: Int, val shift: Boolean = false) {
        val ok get() = (code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z || code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 || code == KeyEvent.KEYCODE_COMMA) && !(code in text && !shift)
        val label get() = "Ctrl + " + (if (shift) "Shift + " else "") + when (code) { in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 'A' + (code - KeyEvent.KEYCODE_A); in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0' + (code - KeyEvent.KEYCODE_0); else -> ',' }
        fun store() = "$code" + if (shift) "s" else ""
    }
    /** Select all, copy, paste, cut, undo and redo belong to the text fields. */
    private val text = setOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_Y)
    const val PREF = "shortcuts"; const val MODULE = "module:"; const val SPACE = "space:"
    val usual = linkedMapOf("search" to Press(KeyEvent.KEYCODE_F), "home" to Press(KeyEvent.KEYCODE_H), "group:0" to Press(KeyEvent.KEYCODE_1), "group:1" to Press(KeyEvent.KEYCODE_2), "group:2" to Press(KeyEvent.KEYCODE_3), "group:3" to Press(KeyEvent.KEYCODE_4),
        "menu" to Press(KeyEvent.KEYCODE_B), "side" to Press(KeyEvent.KEYCODE_D), "settings" to Press(KeyEvent.KEYCODE_COMMA))
    fun parse(s: String): Press? = s.removeSuffix("s").toIntOrNull()?.let { Press(it, s.endsWith("s")) }?.takeIf { it.ok }
    /** The usual ones with the changes of the owner; an empty press means none. A stored press takes the key from the usual command that had it. */
    fun read(stored: String?, known: (String) -> Boolean): Map<String, Press> {
        val own = LinkedHashMap<String, Press?>(); stored.orEmpty().lines().forEach { l -> val i = l.lastIndexOf('='); if (i > 0) { val id = l.substring(0, i); if (id in usual || known(id)) { val v = l.substring(i + 1); val p = parse(v); if (p != null || v.isEmpty()) own[id] = p } } }
        val out = LinkedHashMap<String, Press>(); val taken = HashSet<Press>(); own.forEach { (id, p) -> if (p != null && taken.add(p)) out[id] = p }
        usual.forEach { (id, p) -> if (id !in own && taken.add(p)) out[id] = p }; return out }
    /** Only what differs from the usual ones. */
    fun store(m: Map<String, Press>) = ((usual.keys.filter { m[it] != usual[it] }) + m.keys.filter { it !in usual }).joinToString("\n") { "$it=${m[it]?.store().orEmpty()}" }
    fun set(m: Map<String, Press>, id: String, p: Press?): Map<String, Press> = LinkedHashMap(m).apply { if (p != null) entries.removeAll { it.value == p }; remove(id); if (p != null) put(id, p) }
    fun find(m: Map<String, Press>, code: Int, shift: Boolean) = m.entries.firstOrNull { it.value == Press(code, shift) }?.key
}

/** The list of keys, where each Ctrl shortcut can be changed, removed or added for a module or a workspace. */
class ShortcutList(private val a: Activity, private val fixed: List<Pair<String, String>>, private val groups: List<String>, private val modules: List<String>, private val now: () -> Map<String, Shortcuts.Press>, private val save: (Map<String, Shortcuts.Press>?) -> Unit) {
    private val ui = PanelUi(a); private val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8)); tag = "keys:list" }
    private fun name(id: String) = when { id.startsWith(Shortcuts.MODULE) -> id.removePrefix(Shortcuts.MODULE); id.startsWith(Shortcuts.SPACE) -> SideLayout.workspaces.firstOrNull { it.id == id.removePrefix(Shortcuts.SPACE) }?.let { "Spațiu: ${Tr.of(it.name)}" } ?: id
        id.startsWith("group:") -> groups.getOrNull(id.removePrefix("group:").toIntOrNull() ?: -1)?.let { "Grupul ${Tr.of(it)}" } ?: id
        else -> mapOf("search" to "Caută un modul sau un indicativ", "home" to "Acasă", "menu" to "Restrânge sau extinde meniul", "side" to "Deschide sau închide panoul alăturat", "settings" to "Setări")[id] ?: id }
    fun show() { draw(); TrDialog(a).setTitle("Taste și mouse").setView(ScrollView(a).apply { addView(box) }).setPositiveButton("Închide", null).show() }
    private fun draw() { box.removeAllViews(); val m = now(); ui.put(box, ui.text("Atinge o comandă ca să îi schimbi tasta.", 13f), 6)
        for (id in Shortcuts.usual.keys + m.keys.filter { it !in Shortcuts.usual }) { val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(46); isClickable = true; isFocusable = true; background = ui.ripple(android.graphics.Color.TRANSPARENT, 12); tag = "keys:$id"; setOnClickListener { ui.action("Taste") { change(id) } } }
            r.addView(ui.text(name(id), 14.5f), LinearLayout.LayoutParams(0, -2, 1f)); r.addView(ui.text(m[id]?.label ?: "fără tastă", 14f, m[id] != null).apply { setPadding(ui.dp(10), 0, 0, 0) }); ui.put(box, r, 2) }
        ui.rows(box, listOf(ui.button("Adaugă o scurtătură") { add() }.apply { tag = "keys:add" }, ui.button("Tastele inițiale") { save(null); draw() }.apply { tag = "keys:reset" }), 2)
        ui.put(box, ui.text(fixed.joinToString("\n") { (k, v) -> "${Tr.of(k)}: ${Tr.of(v)}" }, 13f, raw = true), 0); Tr.dress(box) }
    private fun add() { val used = now().keys; val l = (SideLayout.workspaces.map { Shortcuts.SPACE + it.id } + modules.map { Shortcuts.MODULE + it }).filter { it !in used }
        TrDialog(a).setTitle("Ce deschide scurtătura?").setItems(l.map { Tr.of(name(it)) }.toTypedArray()) { _, i -> change(l[i]) }.setNegativeButton("Renunță", null).show() }
    private fun change(id: String) { val note = ui.text("Apasă Ctrl și o literă sau o cifră. Poți adăuga Shift.", 15f).apply { setPadding(ui.dp(24), ui.dp(10), ui.dp(24), ui.dp(10)); tag = "keys:note" }
        val d = TrDialog(a).setTitle(name(id)).setView(note).setNegativeButton("Renunță", null).setNeutralButton("Fără tastă") { _, _ -> save(Shortcuts.set(now(), id, null)); draw() }.create()
        d.setOnKeyListener { _, code, e -> if (!e.isCtrlPressed || KeyEvent.isModifierKey(code)) false else { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) { val p = Shortcuts.Press(code, e.isShiftPressed)
            if (!p.ok) note.text = "Tasta aceasta este folosită la scris sau nu se poate alege. Încearcă alta." else { val m = now(); val had = Shortcuts.find(m, code, p.shift)?.takeIf { it != id }; save(Shortcuts.set(m, id, p)); draw(); d.dismiss(); if (had != null) Notice.makeText(a, "${p.label} nu mai deschide „${Tr.of(name(had))}”.", Notice.LENGTH_LONG).show() } }; true } }
        d.show() }
}
