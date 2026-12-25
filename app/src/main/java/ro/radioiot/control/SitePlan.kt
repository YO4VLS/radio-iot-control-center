package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.*

/** Position on a plan in metres; x grows to the right and y grows downwards, as on the screen. */
data class PlanPoint(val x: Double, val y: Double) {
    operator fun plus(o: PlanPoint) = PlanPoint(x + o.x, y + o.y)
    operator fun minus(o: PlanPoint) = PlanPoint(x - o.x, y - o.y)
    fun distance(o: PlanPoint) = hypot(x - o.x, y - o.y)
}

enum class PlanKind(val label: String, val color: Int, val square: Boolean, val area: Boolean) {
    PROPERTY("Proprietate", 0xffd9480f.toInt(), false, true), HOUSE("Casă / clădire", 0xff1c64d1.toInt(), true, true),
    ROOM("Cameră", 0xff0b7a75.toInt(), true, true), WALL("Perete", 0xff5f3dc4.toInt(), true, false),
    FENCE("Gard", 0xff8a5a00.toInt(), false, false), OTHER("Altceva", 0xff6b7280.toInt(), false, true)
}

/** Where the position of a line comes from; it is always shown, so a sketch is not mistaken for a survey. */
enum class PlanSource(val label: String) { MANUAL("Desenat manual"), TAPE("Măsurat cu ruleta sau laserul"), CADASTRE("Din documentația cadastrală") }

/** [traced] means drawn over the image, so the line has no real size until the image has a scale. */
data class PlanShape(val id: Int, val kind: PlanKind, val name: String, val source: PlanSource, val closed: Boolean, val points: List<PlanPoint>, val traced: Boolean = false) {
    val edges get() = if (points.size < 2) 0 else if (closed) points.size else points.size - 1
    fun end(edge: Int) = (edge + 1) % points.size
    fun edge(i: Int) = points[i].distance(points[end(i)])
    val title get() = name.ifBlank { kind.label }
}

/** Image under the lines: pixel (px,py) is at (x,y) + rotation by [angle] of (px,py) * [mpp]. */
data class PlanImage(val file: String, val width: Int, val height: Int, val mpp: Double, val x: Double, val y: Double, val angle: Double = 0.0, val scaled: Boolean = false) {
    fun world(px: Double, py: Double) = PlanPoint(x + (px * cos(angle) - py * sin(angle)) * mpp, y + (px * sin(angle) + py * cos(angle)) * mpp)
}

data class PlanLevel(val name: String, val image: PlanImage? = null, val shapes: List<PlanShape> = emptyList()) {
    fun metric(s: PlanShape) = !s.traced || image?.scaled == true
}
data class SiteProject(val name: String, val levels: List<PlanLevel>)

object PlanMath {
    private val ro = Locale.forLanguageTag("ro-RO")
    fun metres(v: Double): String = String.format(ro, "%.2f m", v)
    fun square(v: Double): String = String.format(ro, "%.1f m²", v)
    /** Accepts "4,20", "4.20" and "4,20 m"; null for anything that is not a sensible length. */
    fun parse(s: String): Double? = s.trim().removeSuffix("m").trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.01..10_000.0 }

    fun area(p: List<PlanPoint>): Double { if (p.size < 3) return 0.0; val o = p[0]; return abs(p.indices.sumOf { i -> val a = p[i] - o; val b = p[(i + 1) % p.size] - o; a.x * b.y - b.x * a.y }) / 2 }
    fun length(s: PlanShape) = (0 until s.edges).sumOf(s::edge)
    private fun side(a: PlanPoint, b: PlanPoint, c: PlanPoint) = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
    /** True when two sides cut each other: the area would then be meaningless. */
    fun crosses(s: PlanShape): Boolean {
        val n = s.edges; val p = s.points
        for (i in 0 until n) for (j in i + 1 until n) {
            val a = p[i]; val b = p[s.end(i)]; val c = p[j]; val d = p[s.end(j)]
            if (s.end(i) == j || s.end(j) == i) continue
            if (side(a, b, c) * side(a, b, d) < 0 && side(c, d, a) * side(c, d, b) < 0) return true
        }
        return false
    }
    fun inside(p: List<PlanPoint>, q: PlanPoint): Boolean { var r = false; var j = p.size - 1
        for (i in p.indices) { val a = p[i]; val b = p[j]; if ((a.y > q.y) != (b.y > q.y) && q.x < (b.x - a.x) * (q.y - a.y) / (b.y - a.y) + a.x) r = !r; j = i }
        return r }
    fun toSegment(q: PlanPoint, a: PlanPoint, b: PlanPoint): Double { val d = b - a; val l = d.x * d.x + d.y * d.y
        val t = if (l == 0.0) 0.0 else (((q.x - a.x) * d.x + (q.y - a.y) * d.y) / l).coerceIn(0.0, 1.0); return q.distance(PlanPoint(a.x + t * d.x, a.y + t * d.y)) }
    fun nearestEdge(s: PlanShape, q: PlanPoint): Pair<Int, Double>? = (0 until s.edges).map { it to toSegment(q, s.points[it], s.points[s.end(it)]) }.minByOrNull { it.second }
    fun center(p: List<PlanPoint>) = PlanPoint((p.minOf { it.x } + p.maxOf { it.x }) / 2, (p.minOf { it.y } + p.maxOf { it.y }) / 2)
    /** Turns the new side to a right angle with the previous one, or with the page, when it is almost there already. */
    fun square(before: PlanPoint?, from: PlanPoint, to: PlanPoint, tolerance: Double = Math.toRadians(12.0)): PlanPoint {
        val length = from.distance(to); if (length == 0.0) return to
        val base = if (before == null || before == from) 0.0 else atan2(from.y - before.y, from.x - before.x); val angle = atan2(to.y - from.y, to.x - from.x)
        val best = base + round((angle - base) / (PI / 2)) * (PI / 2); if (abs(angle - best) > tolerance) return to
        return PlanPoint(from.x + length * cos(best), from.y + length * sin(best))
    }
    fun rotate(p: PlanPoint, o: PlanPoint, angle: Double) = PlanPoint(o.x + (p.x - o.x) * cos(angle) - (p.y - o.y) * sin(angle), o.y + (p.x - o.x) * sin(angle) + (p.y - o.y) * cos(angle))
    fun scale(p: PlanPoint, o: PlanPoint, k: Double) = PlanPoint(o.x + (p.x - o.x) * k, o.y + (p.y - o.y) * k)
}

/** One open project with undo. It holds no views, so a rotated screen continues with the same state. */
class PlanEditor(val id: String, start: SiteProject) {
    var project = start; private set
    var level = 0; private set
    var selected: Int? = null
    var corner: Int? = null
    /** Corners of the line being drawn, not yet part of the project. */
    var draft: List<PlanPoint> = emptyList(); private set
    var kind = PlanKind.HOUSE
    private val before = ArrayDeque<SiteProject>(); private val after = ArrayDeque<SiteProject>()
    val current get() = project.levels[level]
    val shape get() = current.shapes.firstOrNull { it.id == selected }
    val canUndo get() = draft.isNotEmpty() || before.isNotEmpty()
    val canRedo get() = draft.isEmpty() && after.isNotEmpty()

    private fun set(p: SiteProject) { if (p == project) return; before.addLast(project); if (before.size > HISTORY) before.removeFirst(); after.clear(); project = p }
    private fun restore(p: SiteProject) { project = p; level = level.coerceIn(0, p.levels.size - 1); if (shape == null) selected = null; corner = corner?.takeIf { c -> shape?.let { c < it.points.size } == true } }
    fun undo() { if (draft.isNotEmpty()) { draft = draft.dropLast(1); return }; val p = before.removeLastOrNull() ?: return; after.addLast(project); restore(p) }
    fun redo() { if (!canRedo) return; val p = after.removeLast(); before.addLast(project); restore(p) }
    fun rename(name: String) { val n = clean(name); require(n.isNotEmpty()) { "Scrie un nume" }; set(project.copy(name = n)) }

    private fun level(l: PlanLevel) = set(project.copy(levels = project.levels.mapIndexed { i, x -> if (i == level) l else x }))
    fun open(i: Int) { if (i !in project.levels.indices) return; level = i; selected = null; corner = null; draft = emptyList() }
    fun addLevel(name: String) { val n = clean(name); require(n.isNotEmpty()) { "Scrie un nume" }; require(project.levels.size < LEVELS) { "Cel mult $LEVELS planuri într-un proiect" }
        require(project.levels.none { it.name.equals(n, true) }) { "Există deja un plan cu acest nume" }; set(project.copy(levels = project.levels + PlanLevel(n))); open(project.levels.size - 1) }
    fun renameLevel(name: String) { val n = clean(name); require(n.isNotEmpty()) { "Scrie un nume" }; require(project.levels.withIndex().none { it.index != level && it.value.name.equals(n, true) }) { "Există deja un plan cu acest nume" }; level(current.copy(name = n)) }
    fun removeLevel() { require(project.levels.size > 1) { "Proiectul are nevoie de cel puțin un plan" }; val i = level; set(project.copy(levels = project.levels.filterIndexed { n, _ -> n != i })); open(min(i, project.levels.size - 1)) }

    fun add(p: PlanPoint, square: Boolean) { require(draft.size < CORNERS) { "Cel mult $CORNERS de colțuri" }; val q = if (square && draft.isNotEmpty()) PlanMath.square(draft.getOrNull(draft.size - 2), draft.last(), p) else p
        if (draft.lastOrNull()?.let { it.distance(q) < 1e-6 } != true) draft = draft + q }
    fun cancel() { draft = emptyList() }
    fun finish(closed: Boolean) { require(draft.size >= if (closed) 3 else 2) { if (closed) "Un contur are nevoie de cel puțin trei colțuri" else "O linie are nevoie de cel puțin două puncte" }
        val p = draft; draft = emptyList(); insert(PlanShape(0, kind, "", PlanSource.MANUAL, closed, p, current.image != null)) }
    /** A room or a building typed from a tape measure; its size never follows the scale of the image. */
    fun rectangle(kind: PlanKind, name: String, width: Double, height: Double, center: PlanPoint) = insert(PlanShape(0, kind, clean(name), PlanSource.TAPE, true,
        listOf(PlanPoint(center.x - width / 2, center.y - height / 2), PlanPoint(center.x + width / 2, center.y - height / 2), PlanPoint(center.x + width / 2, center.y + height / 2), PlanPoint(center.x - width / 2, center.y + height / 2))))
    private fun insert(s: PlanShape) { require(current.shapes.size < SHAPES) { "Cel mult $SHAPES de linii pe un plan" }; val id = (current.shapes.maxOfOrNull { it.id } ?: 0) + 1; level(current.copy(shapes = current.shapes + s.copy(id = id))); selected = id; corner = null }

    private fun edit(f: (PlanShape) -> PlanShape) { val s = shape ?: return; level(current.copy(shapes = current.shapes.map { if (it.id == s.id) f(it) else it })) }
    fun describe(kind: PlanKind, name: String, source: PlanSource) = edit { it.copy(kind = kind, name = clean(name), source = source) }
    fun remove() { val s = shape ?: return; level(current.copy(shapes = current.shapes.filter { it.id != s.id })); selected = null; corner = null }
    fun moveCorner(i: Int, p: PlanPoint) = edit { s -> if (i in s.points.indices) s.copy(points = s.points.mapIndexed { n, q -> if (n == i) p else q }) else s }
    fun move(by: PlanPoint) = edit { s -> s.copy(points = s.points.map { it + by }) }
    fun removeCorner() { val s = shape ?: return; val c = corner ?: return; require(s.points.size > if (s.closed) 3 else 2) { "Linia nu poate rămâne cu mai puține colțuri" }; edit { it.copy(points = it.points.filterIndexed { n, _ -> n != c }) }; corner = null }
    fun split(edge: Int) { val s = shape ?: return; if (edge !in 0 until s.edges) return; require(s.points.size < CORNERS) { "Cel mult $CORNERS de colțuri" }; val a = s.points[edge]; val b = s.points[s.end(edge)]
        edit { it.copy(points = it.points.take(edge + 1) + PlanPoint((a.x + b.x) / 2, (a.y + b.y) / 2) + it.points.drop(edge + 1)) }; corner = edge + 1 }
    /** Keeps the first end and the direction, moves the second end; the next side changes too. */
    fun edgeLength(edge: Int, metres: Double) { val s = shape ?: return; require(current.metric(s)) { "Stabilește întâi scara imaginii" }; require(edge in 0 until s.edges) { "Latură inexistentă" }; val a = s.points[edge]; val old = s.edge(edge); require(old > 1e-9) { "Latura nu are direcție" }
        moveCorner(s.end(edge), PlanMath.scale(s.points[s.end(edge)], a, metres / old)) }

    /** Any new image starts without a scale; lines that already have a real size keep it. */
    fun image(file: String, width: Int, height: Int) { require(width > 0 && height > 0) { "Imagine goală" }; val mpp = 20.0 / max(width, height)
        level(released().copy(image = PlanImage(file, width, height, mpp, -width * mpp / 2, -height * mpp / 2))) }
    fun removeImage() { if (current.image != null) level(released().copy(image = null)) }
    private fun released() = if (current.image?.scaled == true) current.copy(shapes = current.shapes.map { it.copy(traced = false) }) else current
    /** Lines traced over the image follow it; measured lines stay where they are. */
    private fun transform(f: (PlanPoint) -> PlanPoint, image: (PlanImage) -> PlanImage) { val i = current.image ?: error("Adaugă întâi o imagine")
        val o = f(PlanPoint(i.x, i.y)); level(current.copy(image = image(i).copy(x = o.x, y = o.y), shapes = current.shapes.map { if (it.traced) it.copy(points = it.points.map(f)) else it })) }
    fun scaleImage(a: PlanPoint, b: PlanPoint, metres: Double) { val d = a.distance(b); require(d > 1e-6) { "Alege două puncte diferite" }; val k = metres / d
        transform({ PlanMath.scale(it, a, k) }) { it.copy(mpp = it.mpp * k, scaled = true) } }
    /** Turns the image so that the line from [a] to [b] becomes exactly horizontal or vertical, whichever is nearer. */
    fun straighten(a: PlanPoint, b: PlanPoint) { require(a.distance(b) > 1e-6) { "Alege două puncte diferite" }; val now = atan2(b.y - a.y, b.x - a.x); turn(a, round(now / (PI / 2)) * (PI / 2) - now) }
    fun quarter() { val i = current.image ?: error("Adaugă întâi o imagine"); turn(i.world(i.width / 2.0, i.height / 2.0), PI / 2) }
    private fun turn(o: PlanPoint, angle: Double) = transform({ PlanMath.rotate(it, o, angle) }) { it.copy(angle = (it.angle + angle).IEEErem(2 * PI)) }

    /** Files an undo step may still need. */
    fun files() = (before + after + project).flatMap { it.levels }.mapNotNull { it.image?.file }.toSet()
    companion object { const val HISTORY = 60; const val LEVELS = 12; const val SHAPES = 300; const val CORNERS = 200
        fun clean(s: String) = s.replace(Regex("\\p{Cntrl}"), " ").trim().take(60)
        fun blank(name: String): SiteProject { val n = clean(name); require(n.isNotEmpty()) { "Scrie un nume" }; return SiteProject(n, listOf(PlanLevel("Curte"), PlanLevel("Parter"))) } }
}

/** File format; a damaged file is refused as a whole, never partly loaded and then saved over the good one. */
object PlanJson {
    private const val VERSION = 1
    private val file = Regex("[A-Za-z0-9_-]{1,60}\\.(jpg|png)")
    fun write(p: SiteProject): String = JSONObject().put("version", VERSION).put("name", p.name).put("levels", JSONArray(p.levels.map { l ->
        JSONObject().put("name", l.name).also { o -> l.image?.let { i -> o.put("image", JSONObject().put("file", i.file).put("w", i.width).put("h", i.height).put("mpp", i.mpp).put("x", i.x).put("y", i.y).put("angle", i.angle).put("scaled", i.scaled)) } }
            .put("shapes", JSONArray(l.shapes.map { s -> JSONObject().put("id", s.id).put("kind", s.kind.name).put("name", s.name).put("source", s.source.name).put("closed", s.closed).put("traced", s.traced).put("points", JSONArray(s.points.flatMap { listOf(it.x, it.y) })) })) })).toString()
    fun read(text: String): SiteProject {
        val o = JSONObject(text); val v = o.getInt("version"); require(v <= VERSION) { "Proiectul este făcut cu o versiune mai nouă a aplicației" }
        fun JSONObject.number(k: String) = getDouble(k).also { require(it.isFinite() && abs(it) < 1e7) { "Valoare greșită: $k" } }
        val levels = o.getJSONArray("levels").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.map { l ->
            val image = l.optJSONObject("image")?.let { i -> PlanImage(i.getString("file").also { require(file.matches(it)) { "Nume de imagine greșit" } }, i.getInt("w"), i.getInt("h"), i.number("mpp"), i.number("x"), i.number("y"), i.number("angle"), i.getBoolean("scaled")).also { require(it.width > 0 && it.height > 0 && it.mpp > 0) { "Imagine greșită" } } }
            val shapes = l.getJSONArray("shapes").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.map { s -> val p = s.getJSONArray("points"); require(p.length() % 2 == 0 && p.length() / 2 in 2..PlanEditor.CORNERS) { "Puncte greșite" }
                val points = (0 until p.length() step 2).map { PlanPoint(p.getDouble(it), p.getDouble(it + 1)) }; require(points.all { it.x.isFinite() && it.y.isFinite() }) { "Puncte greșite" }
                PlanShape(s.getInt("id"), PlanKind.valueOf(s.getString("kind")), s.getString("name"), PlanSource.valueOf(s.getString("source")), s.getBoolean("closed"), points, s.getBoolean("traced")) }
            require(shapes.map { it.id }.distinct().size == shapes.size) { "Linii duplicate" }; PlanLevel(l.getString("name"), image, shapes) }
        require(levels.size in 1..PlanEditor.LEVELS) { "Număr de planuri greșit" }
        return SiteProject(o.getString("name"), levels)
    }
}
