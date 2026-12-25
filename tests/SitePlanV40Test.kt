package ro.radioiot.control

import kotlin.math.*

/** House and yard plans: geometry, scale, undo and file format. All shapes are invented. */
object SitePlanV40Test {
    private fun near(a: Double, b: Double, e: Double = 1e-6) = abs(a - b) < e
    private fun p(x: Double, y: Double) = PlanPoint(x, y)
    private fun fails(f: () -> Unit) = runCatching(f).isFailure
    private fun editor() = PlanEditor("t", PlanEditor.blank("Casa"))
    private fun shape(closed: Boolean, vararg q: PlanPoint) = PlanShape(1, PlanKind.ROOM, "", PlanSource.MANUAL, closed, q.toList())

    private fun geometry() {
        val l = listOf(p(0.0, 0.0), p(6.0, 0.0), p(6.0, 3.0), p(2.0, 3.0), p(2.0, 5.0), p(0.0, 5.0))
        check(near(PlanMath.area(l), 22.0) && near(PlanMath.area(l.reversed()), 22.0)); check(near(PlanMath.length(shape(true, *l.toTypedArray())), 22.0) && near(PlanMath.length(shape(false, *l.toTypedArray())), 17.0))
        check(near(PlanMath.area(l.map { it + p(5e5, 3e5) }), 22.0, 1e-3)) { "Large coordinates keep the area" }
        check(PlanMath.inside(l, p(1.0, 4.0)) && !PlanMath.inside(l, p(4.0, 4.0)))
        check(PlanMath.crosses(shape(true, p(0.0, 0.0), p(4.0, 4.0), p(4.0, 0.0), p(0.0, 4.0)))) { "Bow tie" }
        check(!PlanMath.crosses(shape(true, *l.toTypedArray())) && !PlanMath.crosses(shape(true, p(0.0, 0.0), p(1.0, 0.0), p(0.0, 1.0))))
        check(PlanMath.nearestEdge(shape(true, *l.toTypedArray()), p(5.9, 1.5))!!.let { it.first == 1 && near(it.second, .1) })
        check(near(PlanMath.toSegment(p(5.0, 0.0), p(0.0, 0.0), p(2.0, 0.0)), 3.0) && near(PlanMath.toSegment(p(3.0, 4.0), p(0.0, 0.0), p(0.0, 0.0)), 5.0))
        val q = PlanMath.square(p(0.0, 0.0), p(4.0, 0.0), p(4.3, 3.0)); check(near(q.x, 4.0) && near(q.y, hypot(.3, 3.0))) { "$q" }
        check(PlanMath.square(p(0.0, 0.0), p(4.0, 0.0), p(6.0, 2.0)) == p(6.0, 2.0)) { "45 degrees stays as drawn" }
        check(PlanMath.parse("4,20 m") == 4.2 && PlanMath.parse("4.2") == 4.2 && listOf("", "abc", "0", "-3", "NaN", "1e9").all { PlanMath.parse(it) == null }); check(PlanMath.metres(4.2) == "4,20 m")
        println("Plan geometry: OK")
    }
    private fun drawing() {
        val e = editor(); check(e.project.levels.map { it.name } == listOf("Curte", "Parter") && !e.canUndo)
        e.add(p(0.0, 0.0), true); check(fails { e.finish(false) }); e.add(p(4.0, .2), true); e.add(p(4.1, 3.0), true); check(e.draft.size == 3 && near(e.draft[1].y, 0.0)); e.undo(); check(e.draft.size == 2); check(fails { e.finish(true) })
        e.add(p(4.0, 3.0), true); e.add(p(0.0, 3.0), true); e.finish(true); val s = e.shape!!; check(s.closed && s.points.size == 4 && !s.traced && s.source == PlanSource.MANUAL && e.draft.isEmpty())
        val side = s.edge(0); e.edgeLength(0, 5.0); check(near(e.shape!!.edge(0), 5.0) && e.shape!!.points[0] == s.points[0]); e.undo(); check(near(e.shape!!.edge(0), side)); e.redo(); check(near(e.shape!!.edge(0), 5.0))
        e.edgeLength(3, 2.5); check(near(e.shape!!.edge(3), 2.5)) { "Closing side moves the first corner" }
        e.split(3); check(e.shape!!.points.size == 5 && e.corner == 4); e.removeCorner(); check(e.shape!!.points.size == 4 && e.corner == null); e.corner = 0; e.removeCorner(); e.corner = 0; check(fails { e.removeCorner() })
        e.rectangle(PlanKind.ROOM, " Baie ", 2.0, 3.0, p(10.0, 10.0)); check(e.shape!!.let { it.name == "Baie" && it.source == PlanSource.TAPE && near(PlanMath.area(it.points), 6.0) && it.id == 2 })
        e.move(p(1.0, 0.0)); check(near(e.shape!!.points[0].x, 10.0)); e.remove(); check(e.shape == null && e.current.shapes.size == 1); e.undo(); check(e.current.shapes.size == 2)
        e.addLevel("Etaj"); check(e.level == 2 && fails { e.addLevel("etaj") } && fails { e.renameLevel("Curte") }); e.undo(); check(e.level == 1 && e.project.levels.size == 2) { "Undo must not leave a missing level open" }
        e.removeLevel(); check(fails { e.removeLevel() })
        val many = editor(); repeat(200) { many.rename("N$it") }; var n = 0; while (many.canUndo) { many.undo(); n++ }; check(n == PlanEditor.HISTORY)
        println("Plan drawing, corners, sides and undo: OK")
    }
    private fun image() {
        val e = editor(); check(fails { e.scaleImage(p(0.0, 0.0), p(1.0, 0.0), 2.0) })
        e.rectangle(PlanKind.HOUSE, "", 8.0, 6.0, p(0.0, 0.0)); val house = e.shape!!
        e.image("a.jpg", 2000, 1000); val i0 = e.current.image!!; check(!i0.scaled && near(i0.width * i0.mpp, 20.0) && near(i0.world(1000.0, 500.0).x, 0.0))
        // Trace the segment between two known pixels, then declare that it is 12.5 m long.
        val a = i0.world(200.0, 300.0); val b = i0.world(1200.0, 300.0); e.add(a, false); e.add(b, false); e.finish(false); val line = e.selected!!
        check(!e.current.metric(e.shape!!) && fails { e.edgeLength(0, 3.0) }) { "No metres before the scale" }
        e.scaleImage(a, b, 12.5); val i1 = e.current.image!!; check(i1.scaled && near(i1.mpp, .0125) && near(e.shape!!.edge(0), 12.5) && e.current.metric(e.shape!!))
        fun same(x: PlanPoint, y: PlanPoint) = x.distance(y) < 1e-6
        check(same(i1.world(200.0, 300.0), a) && same(i1.world(1200.0, 300.0), e.shape!!.points[1])) { "The traced line stays on its pixels" }
        check(e.current.shapes.first { it.id == house.id } == house) { "Tape measurements ignore the scale of the image" }
        e.quarter(); val i2 = e.current.image!!; check(same(i2.world(200.0, 300.0), e.shape!!.points[0]) && near(e.shape!!.edge(0), 12.5) && near(e.shape!!.points[0].x, e.shape!!.points[1].x))
        repeat(3) { e.quarter() }; check(near(e.current.image!!.angle, 0.0, 1e-9) && same(PlanPoint(e.current.image!!.x, e.current.image!!.y), PlanPoint(i1.x, i1.y)))
        val c = i1.world(200.0, 300.0); val d = i1.world(1200.0, 400.0); e.straighten(c, d); val i3 = e.current.image!!; check(near(i3.world(200.0, 300.0).y, i3.world(1200.0, 400.0).y)) { "Straightened wall is horizontal" }
        e.removeImage(); check(e.current.shapes.none { it.traced } && e.current.image == null && "a.jpg" in e.files()); e.undo(); check(e.current.image != null && e.selected == line)
        e.image("b.png", 100, 100); check(!e.current.image!!.scaled && e.current.shapes.all { e.current.metric(it) }) { "A new image must not take the size away from finished lines" }
        println("Plan image scale and rotation: OK")
    }
    private fun file() {
        val e = editor(); e.image("a-1.jpg", 640, 480); e.kind = PlanKind.PROPERTY; e.add(p(0.0, 0.0), false); e.add(p(3.0, 0.1), false); e.add(p(1.0, 7.0), false); e.finish(true); e.scaleImage(p(0.0, 0.0), p(1.0, 0.0), 3.0); e.describe(PlanKind.PROPERTY, "Teren „vechi” \"A\"", PlanSource.CADASTRE); e.open(1); e.rectangle(PlanKind.ROOM, "Bucătărie", 3.2, 4.1, p(0.0, 0.0))
        val t = PlanJson.write(e.project); check(PlanJson.read(t) == e.project)
        listOf("", "{}", t.dropLast(20), t.replace("a-1.jpg", "../../x.jpg"), t.replace("\"version\":1", "\"version\":9"), t.replace("CADASTRE", "GUESS"), t.replace("\"levels\":[", "\"levels\":[],\"old\":[")).forEach { bad -> check(bad != t && fails { PlanJson.read(bad) }) { bad.take(80) } }
        println("Plan file format: OK")
    }
    @JvmStatic fun main(args: Array<String>) { geometry(); drawing(); image(); file() }
}
