package ru.obmer.geometry.solver

import ru.obmer.geometry.Vec2
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.model.Room
import ru.obmer.geometry.perimeter
import ru.obmer.geometry.signedArea
import kotlin.math.abs
import kotlin.math.max

/** Степени свободы помещения относительно введённых размеров. */
data class Rigidity(
    /** Сколько ещё независимых размеров нужно, чтобы форма определялась только измерениями. */
    val dof: Int,
    /** Сколько введено лишних (контрольных) размеров. */
    val redundancy: Int,
) {
    companion object {
        /**
         * Ранговый анализ якобиана введённых расстояний. Опорная вершина и поворот исключены
         * (3 степени свободы твёрдого тела).
         */
        fun analyze(poly: List<Vec2>, closed: Boolean, pairs: List<Pair<Int, Int>>, anchor: Int = 0): Rigidity {
            val n = poly.size
            if (n < 2) return Rigidity(0, pairs.size)
            val cols = 2 * n
            val rows = ArrayList<DoubleArray>()
            for ((a, b) in pairs) {
                val d = poly[b] - poly[a]
                val l = max(d.length, 1e-9)
                val u = d / l
                val r = DoubleArray(cols)
                r[2 * a] -= u.x; r[2 * a + 1] -= u.y; r[2 * b] += u.x; r[2 * b + 1] += u.y
                rows += r
            }
            val measRows = rows.size
            // фиксация сдвига (опорная вершина) и поворота
            rows += DoubleArray(cols).also { it[2 * anchor] = 1.0 }
            rows += DoubleArray(cols).also { it[2 * anchor + 1] = 1.0 }
            val other = if (anchor + 1 < n) anchor + 1 else anchor - 1
            val d = poly[other] - poly[anchor]
            val l2 = max(d.lengthSq, 1e-9)
            rows += DoubleArray(cols).also {
                it[2 * other] = -d.y / l2 * d.length; it[2 * other + 1] = d.x / l2 * d.length
                it[2 * anchor] = d.y / l2 * d.length; it[2 * anchor + 1] = -d.x / l2 * d.length
            }
            val rank = LinAlg.rank(rows, cols, 1e-7)
            val measRank = rank - 3
            return Rigidity(dof = cols - rank, redundancy = max(0, measRows - measRank))
        }
    }
}

/** Невязка хода по контуру: ход по введённым длинам и принятым (или нарисованным) углам. */
data class Closure(val fx: Double, val fy: Double, val perimeterMm: Double, val anglesAssumedOnly: Boolean) {
    val magnitude: Double get() = Vec2(fx, fy).length
    /** Относительная невязка f/P. */
    val relative: Double get() = if (perimeterMm > 0) magnitude / perimeterMm else 0.0
}

/** Отклонение уравненной геометрии от введённого размера. */
data class Residual(val key: String, val enteredMm: Double, val actualMm: Double, val sigmaMm: Double) {
    val deltaMm: Double get() = actualMm - enteredMm
    val normalized: Double get() = abs(deltaMm) / sigmaMm
    val exceeds: Boolean get() = abs(deltaMm) > Tolerance.forLength(enteredMm)
}

object Tolerance {
    /** Допуск на расхождение размера: 3 мм + 1 мм на каждый метр. */
    fun forLength(lengthMm: Double) = 3.0 + abs(lengthMm) / 1000.0
    /** Допуск невязки контура. */
    fun forClosure(perimeterMm: Double) = 5.0 + perimeterMm / 2000.0
}

data class RoomReport(
    val roomId: String,
    val closed: Boolean,
    val wallCount: Int,
    val measuredWalls: Int,
    val rigidity: Rigidity,
    /** null — невязка не определена (не все стены измерены или контур не замкнут). */
    val closure: Closure?,
    val residuals: List<Residual>,
    val areaM2: Double,
    val perimeterM: Double,
) {
    val worstResidual: Residual? get() = residuals.filter { it.exceeds }.maxByOrNull { it.normalized }
    val closureOk: Boolean get() = closure == null || closure.magnitude <= Tolerance.forClosure(closure.perimeterMm)
    val status: RoomStatus
        get() = when {
            worstResidual != null || !closureOk -> RoomStatus.CONFLICT
            rigidity.dof > 0 -> RoomStatus.UNDERDETERMINED
            rigidity.redundancy > 0 -> RoomStatus.CHECKED
            else -> RoomStatus.DETERMINED
        }
}

enum class RoomStatus { UNDERDETERMINED, DETERMINED, CHECKED, CONFLICT }

object RoomAnalysis {
    fun analyze(doc: PlanDocument, room: Room): RoomReport {
        val ids = room.vertexIds
        val idx = ids.withIndex().associate { it.value to it.index }
        val poly = doc.roomPolygon(room)
        val walls = doc.roomWalls(room)
        val cons = RoomSolver.constraints(doc, room)
        val rig = Rigidity.analyze(poly, room.closed, cons.map { idx.getValue(it.aId) to idx.getValue(it.bId) })
        val residuals = cons.map { c ->
            Residual(c.key, c.valueMm, poly[idx.getValue(c.aId)].distanceTo(poly[idx.getValue(c.bId)]), c.sigmaMm)
        }
        // Если помещение жёстко определено размерами, допущения об углах не используются и ход по ним
        // бессмыслен — контроль даёт избыточность (остатки размеров).
        val closure = if (rig.dof > 0 && room.closed && walls.size == ids.size && walls.all { it.length != null } && ids.size >= 3) {
            traverse(doc, room)
        } else null
        return RoomReport(
            roomId = room.id,
            closed = room.closed,
            wallCount = walls.size,
            measuredWalls = walls.count { it.length != null },
            rigidity = rig,
            closure = closure,
            residuals = residuals,
            areaM2 = if (room.closed) abs(signedArea(poly)) / 1e6 else 0.0,
            perimeterM = perimeter(poly, room.closed) / 1000.0,
        )
    }

    /**
     * Ход по контуру: направление первой стены — текущее, далее поворот в каждой вершине
     * по принятому допущению (если есть) или по текущей геометрии; длины — введённые.
     */
    fun traverse(doc: PlanDocument, room: Room): Closure {
        val ids = room.vertexIds
        val n = ids.size
        val poly = doc.roomPolygon(room)
        val walls = doc.roomWalls(room)
        var dir = (poly[1 % n] - poly[0]).angle
        var pos = Vec2.ZERO
        var per = 0.0
        var allAssumed = true
        for (i in 0 until n) {
            val len = walls[i].length!!.valueMm
            per += len
            pos += Vec2.polar(len, dir)
            val vNext = (i + 1) % n
            val turn = room.assumedTurns[ids[vNext]] ?: run {
                allAssumed = false
                RoomSolver.turnAt(poly, true, vNext) ?: 0.0
            }
            dir += turn
        }
        return Closure(pos.x, pos.y, per, allAssumed)
    }
}
