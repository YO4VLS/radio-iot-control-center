package ro.radioiot.control

/** The screens visited, with their scroll position, so that Back returns the way the user came and Forward goes on again. */
class ScreenPath(private val limit: Int = 30) {
    private val steps = ArrayDeque<Pair<String, Int>>(); private val ahead = ArrayDeque<Pair<String, Int>>()
    val canBack get() = steps.isNotEmpty()
    val canForward get() = ahead.isNotEmpty()
    /** On a phone going home starts a new path, so that Back can leave the application; [keep] is for the desktop, where Back only goes back. */
    fun leave(from: String, scroll: Int, to: String, keep: Boolean = false) { ahead.clear(); if (to == HOME && !keep) { steps.clear(); return }; steps.addLast(from to scroll); while (steps.size > limit) steps.removeFirst() }
    fun back(): Pair<String, Int>? = steps.removeLastOrNull()
    fun back(now: String, scroll: Int): Pair<String, Int>? = back()?.also { ahead.addLast(now to scroll) }
    fun forward(now: String, scroll: Int): Pair<String, Int>? = ahead.removeLastOrNull()?.also { steps.addLast(now to scroll) }
    companion object { const val HOME = "Acasă" }
}
