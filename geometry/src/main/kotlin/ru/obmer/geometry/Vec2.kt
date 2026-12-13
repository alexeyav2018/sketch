package ru.obmer.geometry

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/** Точка/вектор на плане, мм. */
data class Vec2(val x: Double, val y: Double) {
    operator fun plus(o: Vec2) = Vec2(x + o.x, y + o.y)
    operator fun minus(o: Vec2) = Vec2(x - o.x, y - o.y)
    operator fun times(k: Double) = Vec2(x * k, y * k)
    operator fun div(k: Double) = Vec2(x / k, y / k)
    operator fun unaryMinus() = Vec2(-x, -y)
    infix fun dot(o: Vec2) = x * o.x + y * o.y
    infix fun cross(o: Vec2) = x * o.y - y * o.x
    val length: Double get() = hypot(x, y)
    val lengthSq: Double get() = x * x + y * y
    val angle: Double get() = atan2(y, x)
    fun normalized(): Vec2 {
        val l = length
        return if (l < 1e-12) Vec2(1.0, 0.0) else Vec2(x / l, y / l)
    }
    /** Перпендикуляр (поворот на +90°). */
    fun perp() = Vec2(-y, x)
    fun distanceTo(o: Vec2) = hypot(x - o.x, y - o.y)

    companion object {
        val ZERO = Vec2(0.0, 0.0)
        fun polar(len: Double, angle: Double) = Vec2(len * kotlin.math.cos(angle), len * kotlin.math.sin(angle))
    }
}

/** Приведение угла к диапазону (-π, π]. */
fun wrapAngle(a: Double): Double {
    var r = a % (2 * PI)
    if (r <= -PI) r += 2 * PI
    if (r > PI) r -= 2 * PI
    return r
}

/** Расстояние от точки p до отрезка ab и параметр проекции t∈[0,1]. */
fun distanceToSegment(p: Vec2, a: Vec2, b: Vec2): Pair<Double, Double> {
    val ab = b - a
    val l2 = ab.lengthSq
    if (l2 < 1e-12) return p.distanceTo(a) to 0.0
    val t = ((p - a) dot ab) / l2
    val tc = t.coerceIn(0.0, 1.0)
    val proj = a + ab * tc
    return p.distanceTo(proj) to tc
}

/** Знаковая площадь многоугольника (мм²), >0 — против часовой стрелки. */
fun signedArea(poly: List<Vec2>): Double {
    if (poly.size < 3) return 0.0
    var s = 0.0
    for (i in poly.indices) {
        val a = poly[i]
        val b = poly[(i + 1) % poly.size]
        s += a cross b
    }
    return s / 2
}

/** Длина ломаной. */
fun perimeter(poly: List<Vec2>, closed: Boolean): Double {
    var s = 0.0
    val n = poly.size
    val segs = if (closed) n else n - 1
    for (i in 0 until segs) s += poly[i].distanceTo(poly[(i + 1) % n])
    return s
}

internal fun sq(x: Double) = x * x
internal fun safeSqrt(x: Double) = sqrt(maxOf(0.0, x))
