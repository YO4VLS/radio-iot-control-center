package ro.radioiot.control

import kotlin.math.abs

object MirrorV76Test {
    @JvmStatic fun main(args: Array<String>) {
        // A phone inside a wide window: full height, black at the sides, and every point goes back to its place.
        val f = MirrorFit(1920, 1080, 1080, 2340); check(abs(f.scale - 1080f / 2340) < 1e-5 && f.top == 0f && f.left > 700)
        for (x in listOf(0f, 540f, 1079f)) for (y in listOf(0f, 1000f, 2339f)) { val vx = f.left + x * f.scale; val vy = f.top + y * f.scale; check(abs(f.x(vx) - x) < .01f && abs(f.y(vy) - y) < .01f && f.inside(vx + .01f, vy + .01f)) { "$x $y" } }
        check(!f.inside(10f, 500f) && !f.inside(1910f, 500f)); check(MirrorFit(100, 100, 0, 0).scale == 1f)
        val p = MirrorPace(600); check(!p.due(0)); p.touch(1000); check(p.due(1000) && p.due(1600) && !p.due(1601))
        println("PASS: second screen, places and pace")
    }
}
