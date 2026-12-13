package ru.obmer.geometry

import ru.obmer.geometry.model.PlanDocument
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToLong

data class SnapSettings(
    val toPoints: Boolean = true,
    val toAngles: Boolean = true,
    val toGrid: Boolean = true,
    val gridStepMm: Double = 100.0,
    /** Шаг угловой привязки, рад (45°). */
    val angleStep: Double = PI / 4,
    /** Допуск угловой привязки, рад. */
    val angleTolerance: Double = Math.toRadians(7.0),
)

enum class SnapKind { NONE, VERTEX, ANGLE, ALIGN, GRID }

data class SnapResult(
    val pos: Vec2,
    val kind: SnapKind,
    /** Вершина, к которой привязались (для замыкания контура/выбора). */
    val vertexId: String? = null,
    /** Угол направления от предыдущей точки, если сработала угловая привязка. */
    val angle: Double? = null,
    /** Вершины, по которым выровнена точка (по X / по Y) — для направляющих. */
    val alignX: String? = null,
    val alignY: String? = null,
)

/**
 * Привязки при рисовании. Приоритет: существующая вершина → угол 0/45/90° от предыдущей точки
 * (длина при этом округляется до шага сетки) → выравнивание по X/Y с вершинами → сетка.
 * [tolMm] — радиус захвата в мм (переводится из экранных пикселей вызывающим кодом).
 */
object Snapper {
    fun snap(
        doc: PlanDocument,
        raw: Vec2,
        from: Vec2?,
        settings: SnapSettings,
        tolMm: Double,
        excludeVertexIds: Set<String> = emptySet(),
        preferVertexIds: Set<String> = emptySet(),
    ): SnapResult {
        if (settings.toPoints) {
            // приоритетные вершины (например, первая точка контура для замыкания) — с увеличенным радиусом
            val pref = doc.vertices.filter { it.id in preferVertexIds && it.id !in excludeVertexIds }
                .minByOrNull { it.pos.distanceTo(raw) }
            if (pref != null && pref.pos.distanceTo(raw) <= tolMm * 1.5) return SnapResult(pref.pos, SnapKind.VERTEX, pref.id)
            val v = doc.vertices.filter { it.id !in excludeVertexIds }.minByOrNull { it.pos.distanceTo(raw) }
            if (v != null && v.pos.distanceTo(raw) <= tolMm) return SnapResult(v.pos, SnapKind.VERTEX, v.id)
        }
        if (settings.toAngles && from != null) {
            val d = raw - from
            val len = d.length
            if (len > tolMm * 0.5) {
                val a = d.angle
                val snapped = (a / settings.angleStep).roundToLong() * settings.angleStep
                val dirErr = abs(wrapAngle(a - snapped))
                val perpDist = abs(len * kotlin.math.sin(dirErr))
                if (dirErr <= settings.angleTolerance || perpDist <= tolMm * 0.5) {
                    var l = len * kotlin.math.cos(dirErr)
                    if (settings.toGrid && settings.gridStepMm > 0) {
                        l = maxOf(settings.gridStepMm, (l / settings.gridStepMm).roundToLong() * settings.gridStepMm)
                    }
                    var p = exact(from + Vec2.polar(l, snapped), from, snapped, l)
                    // выравнивание вдоль луча: точка на луче с той же X или Y, что у существующей вершины
                    var ax: String? = null; var ay: String? = null
                    if (settings.toPoints) {
                        val u = Vec2.polar(1.0, snapped)
                        var best = tolMm * 0.8
                        val candidates = doc.vertices.filter { it.id !in excludeVertexIds || it.id in preferVertexIds }
                            .sortedByDescending { it.id in preferVertexIds }
                        for (v in candidates) {
                            if (abs(u.x) > 1e-6) {
                                val t = (v.x - from.x) / u.x
                                val q = from + u * t
                                if (t > 0 && q.distanceTo(p) < best && abs(v.x - from.x) > 1e-6) { best = q.distanceTo(p); p = Vec2(v.x, q.y); ax = v.id; ay = null }
                            }
                            if (abs(u.y) > 1e-6) {
                                val t = (v.y - from.y) / u.y
                                val q = from + u * t
                                if (t > 0 && q.distanceTo(p) < best && abs(v.y - from.y) > 1e-6) { best = q.distanceTo(p); p = Vec2(q.x, v.y); ay = v.id; ax = null }
                            }
                        }
                        // для осевых направлений вторая координата остаётся точно на луче
                        if (ax != null && abs(u.y) < 1e-12) p = Vec2(p.x, from.y)
                        if (ay != null && abs(u.x) < 1e-12) p = Vec2(from.x, p.y)
                    }
                    return SnapResult(p, SnapKind.ANGLE, angle = snapped, alignX = ax, alignY = ay)
                }
            }
        }
        if (settings.toPoints) {
            var x = raw.x; var y = raw.y
            var ax: String? = null; var ay: String? = null
            doc.vertices.filter { it.id !in excludeVertexIds }.forEach { v ->
                if (abs(v.x - raw.x) <= tolMm * 0.6 && (ax == null || abs(v.x - raw.x) < abs(x - raw.x))) { x = v.x; ax = v.id }
                if (abs(v.y - raw.y) <= tolMm * 0.6 && (ay == null || abs(v.y - raw.y) < abs(y - raw.y))) { y = v.y; ay = v.id }
            }
            if (ax != null || ay != null) {
                if (settings.toGrid && settings.gridStepMm > 0) {
                    if (ax == null) x = roundTo(x, settings.gridStepMm)
                    if (ay == null) y = roundTo(y, settings.gridStepMm)
                }
                return SnapResult(Vec2(x, y), SnapKind.ALIGN, alignX = ax, alignY = ay)
            }
        }
        if (settings.toGrid && settings.gridStepMm > 0) {
            return SnapResult(Vec2(roundTo(raw.x, settings.gridStepMm), roundTo(raw.y, settings.gridStepMm)), SnapKind.GRID)
        }
        return SnapResult(raw, SnapKind.NONE)
    }

    /** Для осевых направлений убираем погрешность cos/sin, чтобы горизонталь была строго горизонталью. */
    private fun exact(p: Vec2, from: Vec2, angle: Double, l: Double): Vec2 {
        val k = Math.round(angle / (PI / 2))
        return if (abs(angle - k * PI / 2) < 1e-12) {
            when (((k % 4) + 4) % 4) {
                0L -> Vec2(from.x + l, from.y)
                1L -> Vec2(from.x, from.y + l)
                2L -> Vec2(from.x - l, from.y)
                else -> Vec2(from.x, from.y - l)
            }
        } else p
    }

    fun roundTo(v: Double, step: Double) = (v / step).roundToLong() * step
}

/** Если угол близок к кратному 45°, вернуть точно кратный, иначе null. */
fun exactMultipleOf45(angle: Double, tol: Double = Math.toRadians(0.05)): Double? {
    val step = PI / 4
    val k = (angle / step).roundToLong()
    val s = k * step
    return if (abs(angle - s) <= tol) s else null
}
