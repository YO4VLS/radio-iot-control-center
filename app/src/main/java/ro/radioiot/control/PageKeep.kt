package ro.radioiot.control

import android.view.View
import android.view.ViewGroup
import android.widget.EditText

/** What is done with the open page when the window turns, folds, is resized or moves to a monitor. */
object PageKeep {
    /** NOTHING: views arrange themselves. FRAME: new header and menu around the same page. ALL: the page is made again. */
    enum class Step { NOTHING, FRAME, ALL }
    /** Pages arranged by hand for one window shape. Their receiver and tracker belong to services and go on. */
    private val shaped = setOf("Acasă", "SDR", "APRS")
    /** [style] is density, theme or scale; [shape] is menu at the side or at the bottom; [work] must not be interrupted, such as writing a firmware. */
    fun step(page: String, overview: Boolean, style: Boolean, shape: Boolean, size: Boolean, work: Boolean): Step = when {
        !style && !shape && !size -> Step.NOTHING
        work -> if (shape || style) Step.FRAME else Step.NOTHING
        style || overview || page in shaped -> Step.ALL
        shape -> Step.FRAME
        else -> Step.NOTHING }

    /** Set while a page changes its frame: its views leave the window for a moment and must not release what they hold. */
    var moving = false; internal set

    /** Texts typed in a page that had to be made again; null where the new page does not have the same fields. */
    fun fill(old: List<Pair<String, String>>, new: List<Pair<String, String>>): List<String?>? =
        if (old.map { it.first } != new.map { it.first }) null else old.indices.map { i -> old[i].second.takeIf { it != new[i].second } }
    private fun fields(v: View): List<EditText> = if (v is EditText) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { fields(v.getChildAt(it)) } else emptyList()
    private fun pair(e: EditText) = "${e.tag}|${e.hint}|${e.inputType}" to e.text.toString()
    /** Kept in memory only, until the page is drawn. Switches and lists are left out: setting them may start something. */
    fun texts(root: View) = fields(root).map(::pair)
    fun restore(root: View, old: List<Pair<String, String>>) { val now = fields(root); fill(old, now.map(::pair))?.forEachIndexed { i, s -> if (s != null) now[i].setText(s) } }
}
