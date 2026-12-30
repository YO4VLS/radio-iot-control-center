package ro.radioiot.control

/** One connection of the application, whichever module made it. */
class Link(val id: String, val name: String, /** Module where it is set. */ val page: String, val state: () -> String, val live: () -> Boolean, val stop: () -> Unit,
    /** Opens the same connection again; null where that could let the radio transmit, so the owner does it on its page. */ val again: (() -> Unit)?)

/**
 * The connections of all modules in one place; used on the main thread only. Those that outlive their page ("standing") are asked for each time;
 * the others are written here by their page, which takes them out when it closes. Nothing is stored: a password lives only in the page that has it.
 */
object LinkBook {
    class Row(val link: Link, val on: Boolean)
    private val own = LinkedHashMap<String, Pair<Any, Link>>()
    /** Standing connections stopped from the list, which can be opened again from it. */
    private val off = LinkedHashMap<String, Link>()
    fun put(owner: Any, l: Link) { own[l.id] = owner to l }
    fun drop(owner: Any) { own.values.removeAll { it.first === owner } }
    fun clear() { own.clear(); off.clear() }
    /** Live ones first, then those that can be opened again. */
    fun rows(standing: List<Link>): List<Row> {
        val live = standing.filter { it.live() }; live.forEach { off.remove(it.id) }
        val mine = own.values.map { Row(it.second, it.second.live()) }.filter { it.on || it.link.again != null }
        return (live.map { Row(it, true) } + mine + off.values.map { Row(it, false) }).sortedByDescending { it.on } }
    /** A connection that has already ended is left alone. */
    fun stop(standing: List<Link>, l: Link) { if (!l.live()) return; l.stop(); if (l.again != null && standing.any { it.id == l.id }) off[l.id] = l }
    /** The list may be older than the connection: one that is open is not opened twice. */
    fun again(standing: List<Link>, l: Link) { if (l.live() || standing.any { it.id == l.id && it.live() }) return; val f = l.again ?: return; f(); off.remove(l.id) }
}
