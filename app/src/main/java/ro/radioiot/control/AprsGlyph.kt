package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.View

/** Own drawings for the common APRS symbols; everything else shows the symbol character itself. */
enum class AprsGlyph {
    CAR, MOTORCYCLE, TRUCK, BUS, TRAIN, BICYCLE, PERSON, SHIP, SAIL, PLANE, HELICOPTER, BALLOON, HOUSE, YAGI, TENT, WEATHER, DIGI, GATE, TOWER, DISH, CROSS, FIRE, PHONE, TEXT;

    companion object {
        fun of(table: Char, symbol: Char): AprsGlyph = when {
            symbol == '_' -> WEATHER; symbol == '#' -> DIGI; symbol == '&' -> GATE; symbol == '>' -> CAR
            table != '/' -> TEXT
            else -> when (symbol) { 'j', 'P' -> CAR; '<' -> MOTORCYCLE; 'k', 'u', 'v', 'R' -> TRUCK; 'U' -> BUS; '=' -> TRAIN; 'b' -> BICYCLE; '[' -> PERSON; 's', 'C' -> SHIP; 'Y' -> SAIL; '^', '\'', 'g' -> PLANE; 'X' -> HELICOPTER; 'O' -> BALLOON
                '-' -> HOUSE; 'y' -> YAGI; ';' -> TENT; 'r', 'm' -> TOWER; '`' -> DISH; 'a', 'h', '+' -> CROSS; 'f', 'd', ':' -> FIRE; '$' -> PHONE; else -> TEXT }
        }
        /** Draws inside a circle of radius [r] centred on x, y, in the colour already set on [p]. */
        fun draw(c: Canvas, table: Char, symbol: Char, x: Float, y: Float, r: Float, p: Paint) {
            val style = p.style; val width = p.strokeWidth; val cap = p.strokeCap; val k = r / 12f; c.save(); c.translate(x, y); c.scale(k, k); p.style = Paint.Style.FILL; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = 1.8f
            fun poly(vararg v: Float) { val q = Path(); q.moveTo(v[0], v[1]); for (i in 2 until v.size step 2) q.lineTo(v[i], v[i + 1]); q.close(); c.drawPath(q, p) }
            fun box(a: Float, b: Float, d: Float, e: Float) = c.drawRoundRect(a, b, d, e, 1.2f, 1.2f, p)
            fun dot(a: Float, b: Float, s: Float) = c.drawCircle(a, b, s, p)
            fun line(a: Float, b: Float, d: Float, e: Float) = c.drawLine(a, b, d, e, p)
            fun ring(a: Float, b: Float, s: Float) { p.style = Paint.Style.STROKE; c.drawCircle(a, b, s, p); p.style = Paint.Style.FILL }
            when (of(table, symbol)) {
                CAR -> { poly(-8f, 0f, -5f, -1f, -3f, -5f, 3f, -5f, 5.5f, -1f, 8f, 0f, 8f, 3f, -8f, 3f); dot(-4.5f, 4f, 2.1f); dot(4.5f, 4f, 2.1f) }
                MOTORCYCLE -> { ring(-5f, 3f, 2.8f); ring(5f, 3f, 2.8f); line(-5f, 3f, 0f, -1f); line(0f, -1f, 5f, 3f); line(5f, 3f, 3f, -4f); line(-3f, -2f, 1f, -2f) }
                TRUCK -> { box(-8f, -5f, 2f, 3f); poly(3f, -2.5f, 6f, -2.5f, 8f, .5f, 8f, 3f, 3f, 3f); dot(-4.5f, 4.2f, 2f); dot(5f, 4.2f, 2f) }
                BUS -> { box(-8f, -5f, 8f, 3f); dot(-4.5f, 4.2f, 2f); dot(4.5f, 4.2f, 2f) }
                TRAIN -> { box(-5f, -7f, 5f, 4f); line(-4f, 7f, -2f, 4f); line(4f, 7f, 2f, 4f) }
                BICYCLE -> { ring(-4.5f, 2.5f, 3.2f); ring(4.5f, 2.5f, 3.2f); line(-4.5f, 2.5f, -1f, -3f); line(-1f, -3f, 3f, -3f); line(3f, -3f, 4.5f, 2.5f); line(-1f, -3f, 1f, 2.5f); line(-2.5f, -4.5f, 0f, -4.5f) }
                PERSON -> { dot(0f, -5.5f, 2.5f); line(0f, -3f, 0f, 2f); line(-4f, -1f, 4f, -1f); line(0f, 2f, -3f, 7.5f); line(0f, 2f, 3f, 7.5f) }
                SHIP -> { poly(-8f, 1f, 8f, 1f, 5f, 6f, -5f, 6f); box(-3f, -3f, 3f, 0f); line(0f, -3f, 0f, -7f) }
                SAIL -> { poly(-7f, 4f, 7f, 4f, 4.5f, 7f, -4.5f, 7f); poly(-1f, -8f, -1f, 2.5f, -6.5f, 2.5f); poly(1f, -5f, 1f, 2.5f, 6f, 2.5f) }
                PLANE -> poly(0f, -8f, 1.3f, -2.5f, 8f, 1.5f, 8f, 3f, 1.3f, 1.2f, 1f, 5f, 3.5f, 7f, 3.5f, 8f, 0f, 7f, -3.5f, 8f, -3.5f, 7f, -1f, 5f, -1.3f, 1.2f, -8f, 3f, -8f, 1.5f, -1.3f, -2.5f)
                HELICOPTER -> { line(-8f, -5.5f, 8f, -5.5f); line(1f, -5.5f, 1f, -3f); c.drawOval(-3f, -3.5f, 6f, 3f, p); line(-3f, -.5f, -8.5f, -1.5f); line(-2f, 5.5f, 6f, 5.5f) }
                BALLOON -> { dot(0f, -2.5f, 5.5f); line(-3f, 2f, -1.2f, 5f); line(3f, 2f, 1.2f, 5f); box(-1.8f, 5f, 1.8f, 8f) }
                HOUSE -> { poly(0f, -7.5f, 8f, -.5f, -8f, -.5f); box(-5.5f, -.5f, 5.5f, 6.5f) }
                YAGI -> { poly(0f, -1.5f, 7f, 3f, -7f, 3f); box(-5f, 3f, 5f, 7.5f); line(-6f, -5f, 6f, -5f); line(-5f, -8f, -5f, -2.5f); line(0f, -7.3f, 0f, -1.5f); line(5f, -6.8f, 5f, -3.4f) }
                TENT -> { p.style = Paint.Style.STROKE; poly(0f, -6.5f, 8f, 6f, -8f, 6f); p.style = Paint.Style.FILL; poly(0f, -1f, 3f, 6f, -3f, 6f) }
                WEATHER -> { dot(2.8f, -3.6f, 3.2f); dot(-3.5f, .5f, 3.3f); dot(1.2f, -.3f, 4f); box(-6.5f, .5f, 6.5f, 3.8f); line(-3f, 5.5f, -4f, 8f); line(1f, 5.5f, 0f, 8f); line(5f, 5.5f, 4f, 8f) }
                DIGI -> { val q = Path(); for (i in 0 until 10) { val a = Math.PI * i / 5 - Math.PI / 2; val s = if (i % 2 == 0) 9f else 4f; val u = (s * Math.cos(a)).toFloat(); val v = (s * Math.sin(a)).toFloat(); if (i == 0) q.moveTo(u, v) else q.lineTo(u, v) }; q.close(); c.drawPath(q, p) }
                GATE -> { p.style = Paint.Style.STROKE; poly(0f, -8.5f, 8.5f, 0f, 0f, 8.5f, -8.5f, 0f); p.style = Paint.Style.FILL; dot(0f, -3.6f, 1.2f); line(0f, -.8f, 0f, 4f) }
                TOWER -> { line(0f, -4f, -4f, 8f); line(0f, -4f, 4f, 8f); line(-2.4f, 3.2f, 2.4f, 3.2f); dot(0f, -4.5f, 1.7f); p.style = Paint.Style.STROKE; c.drawArc(-5f, -9.5f, 5f, .5f, 140f, 80f, false, p); c.drawArc(-5f, -9.5f, 5f, .5f, -40f, 80f, false, p); p.style = Paint.Style.FILL }
                DISH -> { p.style = Paint.Style.STROKE; c.drawArc(-8f, -10f, 6f, 4f, 20f, 150f, false, p); p.style = Paint.Style.FILL; line(-1f, 3.5f, 4f, -5f); dot(4f, -5.5f, 1.6f); line(-1f, 4f, -4f, 8f); line(-1f, 4f, 2f, 8f) }
                CROSS -> { box(-2.3f, -7f, 2.3f, 7f); box(-7f, -2.3f, 7f, 2.3f) }
                FIRE -> { val q = Path(); q.moveTo(0f, -8.5f); q.cubicTo(1f, -4f, 6.5f, -2f, 5.5f, 3f); q.cubicTo(5f, 6.5f, 2.5f, 8f, 0f, 8f); q.cubicTo(-3.5f, 8f, -6f, 5.5f, -5.5f, 2f); q.cubicTo(-5.2f, -.5f, -3f, -1f, -2.8f, -3.5f); q.cubicTo(-1.2f, -3f, -.2f, -5.5f, 0f, -8.5f); c.drawPath(q, p) }
                PHONE -> { p.style = Paint.Style.STROKE; c.drawRoundRect(-4f, -8f, 4f, 8f, 1.8f, 1.8f, p); p.style = Paint.Style.FILL; dot(0f, 5.5f, 1f) }
                TEXT -> { val size = p.textSize; val face = p.typeface; val align = p.textAlign; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD; p.textSize = 13f; c.drawText(symbol.toString(), 0f, 4.6f, p); p.textSize = size; p.typeface = face; p.textAlign = align }
            }
            c.restore(); p.style = style; p.strokeWidth = width; p.strokeCap = cap
        }
    }
}
/** Small round symbol for lists. */
class AprsGlyphView(c: Context, private val table: Char, private val symbol: Char, private val back: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = AprsSymbols.name(table, symbol) }
    override fun onDraw(c: Canvas) { val r = minOf(width, height) / 2f; p.color = back; c.drawCircle(width / 2f, height / 2f, r, p); p.color = 0xff0b141b.toInt(); AprsGlyph.draw(c, table, symbol, width / 2f, height / 2f, r * .82f, p) }
}
