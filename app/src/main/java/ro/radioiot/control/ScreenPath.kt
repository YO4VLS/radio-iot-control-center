package ro.radioiot.control

/** The screens visited, with their scroll position, so that Back returns the way the user came. */
class ScreenPath(private val limit: Int = 30) {
    private val steps = ArrayDeque<Pair<String, Int>>()
    /** Going home starts a new path. */
    fun leave(from: String, scroll: Int, to: String) { if (to == HOME) { steps.clear(); return }; steps.addLast(from to scroll); while (steps.size > limit) steps.removeFirst() }
    fun back(): Pair<String, Int>? = steps.removeLastOrNull()
    companion object { const val HOME = "Acasă" }
}
