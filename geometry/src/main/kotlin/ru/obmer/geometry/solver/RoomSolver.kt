package ru.obmer.geometry.solver

import ru.obmer.geometry.Vec2
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.model.Room
import ru.obmer.geometry.model.Vertex
import ru.obmer.geometry.signedArea
import ru.obmer.geometry.wrapAngle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Измеренное расстояние между двумя вершинами (длина стены или диагональ). */
internal data class Constraint(val aId: String, val bId: String, val valueMm: Double, val sigmaMm: Double, val key: String)

/** Итог решения помещения. */
sealed interface SolveOutcome {
    data class Ok(val doc: PlanDocument) : SolveOutcome
    data class Rejected(val reason: String) : SolveOutcome
}

/**
 * Решатель размеров помещения: подгоняет координаты вершин под введённые длины.
 *
 * Постановка — взвешенные нелинейные наименьшие квадраты (Левенберг–Марквардт):
 *  - введённые длины стен и диагоналей (вес ∝ 1/σ, «жёсткий» уровень);
 *  - допущения об углах, принятые по привязке (средний вес) — только если введённых размеров
 *    не хватает для жёсткости помещения;
 *  - текущие углы в остальных вершинах (слабый вес) — сохраняют форму эскиза;
 *  - направление опорной стены (поворот) и слабая регуляризация к текущему положению.
 * Опорная вершина исключается из переменных (снимает сдвиг).
 */
object RoomSolver {
    const val MEASURE_WEIGHT = 100.0       // × 1/σ
    const val ASSUMED_TURN_WEIGHT = 1.0    // мм-эквивалент на радиан·ℓ
    const val FREE_TURN_WEIGHT = 0.02
    const val DIRECTION_WEIGHT = 30.0
    const val STAY_WEIGHT = 1e-4
    const val MIN_WALL_MM = 10.0

    internal fun constraints(doc: PlanDocument, room: Room): List<Constraint> {
        val ids = room.vertexIds.toSet()
        val out = ArrayList<Constraint>()
        for (w in doc.roomWalls(room)) {
            val m = w.length ?: continue
            out += Constraint(w.startId, w.endId, m.valueMm, m.effectiveSigmaMm, "wall:${w.id}")
        }
        for (d in doc.dimensions) {
            val m = d.value ?: continue
            if (d.aId in ids && d.bId in ids) out += Constraint(d.aId, d.bId, m.valueMm, m.effectiveSigmaMm, "dim:${d.id}")
        }
        return out
    }

    /** Текущий поворот в вершине i (от входящей стены к исходящей), рад. null — если вершина концевая. */
    fun turnAt(poly: List<Vec2>, closed: Boolean, i: Int): Double? {
        val n = poly.size
        if (n < 3) return null
        if (!closed && (i == 0 || i == n - 1)) return null
        val p = poly[(i - 1 + n) % n]
        val v = poly[i]
        val q = poly[(i + 1) % n]
        val a = v - p
        val b = q - v
        if (a.lengthSq < 1e-9 || b.lengthSq < 1e-9) return null
        return kotlin.math.atan2(a cross b, a dot b)
    }

    /**
     * Решить помещение. [anchorId] — вершина, которая остаётся на месте (по умолчанию первая);
     * [steps] — число шагов продолжения от текущих длин к введённым (для больших изменений).
     */
    fun solve(doc: PlanDocument, roomId: String, anchorId: String? = null, steps: Int = 6): SolveOutcome {
        val room = doc.room(roomId) ?: return SolveOutcome.Rejected("Помещение не найдено")
        val cons = constraints(doc, room)
        val ids = room.vertexIds
        val n = ids.size
        if (n < 2) return SolveOutcome.Ok(doc)
        val idx = ids.withIndex().associate { it.value to it.index }
        val anchor = idx[anchorId ?: ids[0]] ?: 0

        val poly0 = ids.map { doc.pos(it) }
        val rig = Rigidity.analyze(poly0, room.closed, cons.map { idx.getValue(it.aId) to idx.getValue(it.bId) }, anchor)
        val usePriors = rig.dof > 0

        val turns0 = DoubleArray(n) { i -> turnAt(poly0, room.closed, i) ?: Double.NaN }
        val assumed = BooleanArray(n)
        val turnTarget = DoubleArray(n) { i ->
            val a = room.assumedTurns[ids[i]]
            if (a != null && !turns0[i].isNaN()) { assumed[i] = true; a } else turns0[i]
        }
        // масштаб для угловых невязок — средняя длина стены
        val scale = run {
            var s = 0.0; var c = 0
            val segs = if (room.closed) n else n - 1
            for (i in 0 until segs) { s += poly0[i].distanceTo(poly0[(i + 1) % n]); c++ }
            if (c == 0) 1000.0 else max(100.0, s / c)
        }
        // опорное направление: стена от якоря к следующей (или предыдущей) вершине
        val dirTo = if (anchor + 1 < n) anchor + 1 else if (room.closed) 0 else anchor - 1
        val dir0 = if (anchor == 0 && room.assumedFirstDirection != null) room.assumedFirstDirection
        else (poly0[dirTo] - poly0[anchor]).angle

        val area0 = if (room.closed) signedArea(poly0) else 0.0
        var x = flatten(poly0)
        val start = cons.map { poly0[idx.getValue(it.aId)].distanceTo(poly0[idx.getValue(it.bId)]) }
        val stepsEff = if (cons.isEmpty()) 1 else max(1, steps)
        for (s in 1..stepsEff) {
            val t = s.toDouble() / stepsEff
            val targets = cons.mapIndexed { k, c -> start[k] + (c.valueMm - start[k]) * t }
            x = lm(x, n, anchor, cons, idx, targets, usePriors, turnTarget, assumed, room.closed, scale, dirTo, dir0, poly0)
        }
        val poly = unflatten(x)
        // проверки результата
        val segs = if (room.closed) n else n - 1
        for (i in 0 until segs) {
            if (poly[i].distanceTo(poly[(i + 1) % n]) < MIN_WALL_MM)
                return SolveOutcome.Rejected("Размеры несовместимы: стена схлопывается")
        }
        if (room.closed && n >= 3) {
            val area = signedArea(poly)
            if (area0 != 0.0 && (area * area0 <= 0 || abs(area) < abs(area0) * 1e-3))
                return SolveOutcome.Rejected("Размеры несовместимы: контур выворачивается")
            if (selfIntersects(poly)) return SolveOutcome.Rejected("Размеры несовместимы: контур самопересекается")
        }
        if (poly.any { it.x.isNaN() || it.y.isNaN() }) return SolveOutcome.Rejected("Не удалось решить размеры")
        val newVerts = doc.vertices.map { v ->
            val i = idx[v.id]
            if (i == null) v else Vertex(v.id, poly[i].x, poly[i].y)
        }
        return SolveOutcome.Ok(doc.copy(vertices = newVerts))
    }

    private fun flatten(p: List<Vec2>) = DoubleArray(p.size * 2) { if (it % 2 == 0) p[it / 2].x else p[it / 2].y }
    private fun unflatten(x: DoubleArray) = List(x.size / 2) { Vec2(x[2 * it], x[2 * it + 1]) }

    /** Одна строка невязки: значение и частные производные по координатам вершин. */
    private class Row(var r: Double, val vars: IntArray, val d: DoubleArray)

    private fun buildRows(
        x: DoubleArray, n: Int, cons: List<Constraint>, idx: Map<String, Int>, targets: List<Double>,
        usePriors: Boolean, turnTarget: DoubleArray, assumed: BooleanArray, closed: Boolean, scale: Double,
        anchor: Int, dirTo: Int, dir0: Double, poly0: List<Vec2>,
    ): List<Row> {
        fun p(i: Int) = Vec2(x[2 * i], x[2 * i + 1])
        val rows = ArrayList<Row>()
        cons.forEachIndexed { k, c ->
            val a = idx.getValue(c.aId); val b = idx.getValue(c.bId)
            val d = p(b) - p(a)
            val len = max(d.length, 1e-6)
            val w = MEASURE_WEIGHT / c.sigmaMm
            val u = d / len
            rows += Row((len - targets[k]) * w, intArrayOf(2 * a, 2 * a + 1, 2 * b, 2 * b + 1),
                doubleArrayOf(-u.x * w, -u.y * w, u.x * w, u.y * w))
        }
        if (usePriors) {
            for (i in 0 until n) {
                val tt = turnTarget[i]
                if (tt.isNaN()) continue
                val ip = (i - 1 + n) % n; val iq = (i + 1) % n
                val a = p(i) - p(ip)
                val b = p(iq) - p(i)
                val la = max(a.lengthSq, 1e-6); val lb = max(b.lengthSq, 1e-6)
                val th = kotlin.math.atan2(a cross b, a dot b)
                val w = (if (assumed[i]) ASSUMED_TURN_WEIGHT else FREE_TURN_WEIGHT) * scale
                // θ = φ(b) − φ(a); dφ(u)/du = (−uy, ux)/|u|²
                val ga = Vec2(-a.y / la, a.x / la)
                val gb = Vec2(-b.y / lb, b.x / lb)
                // a = p_i − p_ip, b = p_iq − p_i
                // dθ/dp_ip = +ga ; dθ/dp_i = −ga − gb ; dθ/dp_iq = gb
                rows += Row(wrapAngle(th - tt) * w,
                    intArrayOf(2 * ip, 2 * ip + 1, 2 * i, 2 * i + 1, 2 * iq, 2 * iq + 1),
                    doubleArrayOf(ga.x * w, ga.y * w, (-ga.x - gb.x) * w, (-ga.y - gb.y) * w, gb.x * w, gb.y * w))
            }
        }
        if (dirTo != anchor && dirTo in 0 until n) {
            val d = p(dirTo) - p(anchor)
            val l2 = max(d.lengthSq, 1e-6)
            val w = DIRECTION_WEIGHT * scale
            val g = Vec2(-d.y / l2, d.x / l2)
            rows += Row(wrapAngle(d.angle - dir0) * w, intArrayOf(2 * anchor, 2 * anchor + 1, 2 * dirTo, 2 * dirTo + 1),
                doubleArrayOf(-g.x * w, -g.y * w, g.x * w, g.y * w))
        }
        for (i in 0 until n) {
            rows += Row((x[2 * i] - poly0[i].x) * STAY_WEIGHT, intArrayOf(2 * i), doubleArrayOf(STAY_WEIGHT))
            rows += Row((x[2 * i + 1] - poly0[i].y) * STAY_WEIGHT, intArrayOf(2 * i + 1), doubleArrayOf(STAY_WEIGHT))
        }
        return rows
    }

    private fun lm(
        x0: DoubleArray, n: Int, anchor: Int, cons: List<Constraint>, idx: Map<String, Int>, targets: List<Double>,
        usePriors: Boolean, turnTarget: DoubleArray, assumed: BooleanArray, closed: Boolean, scale: Double,
        dirTo: Int, dir0: Double, poly0: List<Vec2>,
    ): DoubleArray {
        // переменные: все координаты, кроме опорной вершины
        val varOf = IntArray(2 * n) { -1 }
        var k = 0
        for (j in 0 until 2 * n) if (j / 2 != anchor) varOf[j] = k++
        val nv = k
        if (nv == 0) return x0
        var x = x0.copyOf()
        fun rowsAt(xx: DoubleArray) = buildRows(xx, n, cons, idx, targets, usePriors, turnTarget, assumed, closed, scale, anchor, dirTo, dir0, poly0)
        fun cost(rows: List<Row>) = rows.sumOf { it.r * it.r }
        var rows = rowsAt(x)
        var c = cost(rows)
        var lambda = 1e-3
        repeat(200) {
            val a = Array(nv) { DoubleArray(nv) }
            val g = DoubleArray(nv)
            for (row in rows) {
                for (p in row.vars.indices) {
                    val vp = varOf[row.vars[p]]; if (vp < 0) continue
                    g[vp] += row.d[p] * row.r
                    for (q in row.vars.indices) {
                        val vq = varOf[row.vars[q]]; if (vq < 0) continue
                        a[vp][vq] += row.d[p] * row.d[q]
                    }
                }
            }
            var improved = false
            var tries = 0
            while (!improved && tries < 12) {
                val aa = Array(nv) { i -> a[i].copyOf().also { it[i] += lambda * max(a[i][i], 1e-9) + 1e-12 } }
                val step = LinAlg.choleskySolve(aa, DoubleArray(nv) { -g[it] })
                if (step == null) { lambda *= 10; tries++; continue }
                val xn = x.copyOf()
                for (j in 0 until 2 * n) { val v = varOf[j]; if (v >= 0) xn[j] += step[v] }
                val rn = rowsAt(xn)
                val cn = cost(rn)
                if (cn < c) {
                    val maxStep = step.maxOf { abs(it) }
                    x = xn; rows = rn
                    val rel = (c - cn) / max(c, 1e-30)
                    c = cn
                    lambda = max(lambda / 3, 1e-12)
                    improved = true
                    if (maxStep < 1e-7 || rel < 1e-15) return x
                } else {
                    lambda *= 4; tries++
                }
            }
            if (!improved) return x
        }
        return x
    }

    private fun selfIntersects(p: List<Vec2>): Boolean {
        val n = p.size
        if (n < 4) return false
        for (i in 0 until n) {
            val a1 = p[i]; val a2 = p[(i + 1) % n]
            for (j in i + 1 until n) {
                if (j == i || (j + 1) % n == i || (i + 1) % n == j) continue
                if (segmentsIntersect(a1, a2, p[j], p[(j + 1) % n])) return true
            }
        }
        return false
    }

    internal fun segmentsIntersect(p1: Vec2, p2: Vec2, q1: Vec2, q2: Vec2): Boolean {
        val d1 = (p2 - p1) cross (q1 - p1)
        val d2 = (p2 - p1) cross (q2 - p1)
        val d3 = (q2 - q1) cross (p1 - q1)
        val d4 = (q2 - q1) cross (p2 - q1)
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
    }

    @Suppress("unused")
    private fun clamp(v: Double, lo: Double, hi: Double) = min(hi, max(lo, v))
}
