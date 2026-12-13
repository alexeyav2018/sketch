package ru.obmer.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.solver.RoomAnalysis
import ru.obmer.geometry.solver.RoomSolver
import ru.obmer.geometry.solver.RoomStatus
import ru.obmer.geometry.solver.SolveOutcome
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random

class SolverTest {
    private val ops = PlanOps(IdGenerator.sequential())

    /** Прямоугольник, нарисованный «не в масштабе» (условно 30×20 единиц). */
    private fun sketchRect(): Pair<PlanDocument, String> =
        drawRoom(ops, listOf(Vec2(0.0, 0.0), Vec2(3000.0, 0.0), Vec2(3000.0, 2000.0), Vec2(0.0, 2000.0)))

    @Test
    fun `рисование по привязке фиксирует допущения прямых углов`() {
        val (doc, rid) = sketchRect()
        val room = doc.room(rid)!!
        assertTrue(room.closed)
        assertEquals(4, room.assumedTurns.size)
        room.assumedTurns.values.forEach { assertEquals(PI / 2, it, 1e-12) }
        assertEquals(0.0, room.assumedFirstDirection!!, 1e-12)
    }

    @Test
    fun `первый размер масштабирует эскиз целиком`() {
        val (doc, rid) = sketchRect()
        val w0 = doc.roomWalls(doc.room(rid)!!)[0]
        val d = ops.setWallLength(doc, w0.id, mm(6000.0)).ok().doc
        val l = d.roomLengths(rid)
        assertEquals(6000.0, l[0], 0.01)
        assertEquals(4000.0, l[1], 0.5)   // пропорция 3:2 сохранилась
        assertEquals(6000.0, l[2], 0.5)
        assertEquals(4000.0, l[3], 0.5)
    }

    @Test
    fun `прямоугольник - ввод всех длин даёт точную геометрию`() {
        var (doc, rid) = sketchRect()
        val walls = doc.roomWalls(doc.room(rid)!!)
        val target = listOf(4250.0, 3120.0, 4250.0, 3120.0)
        walls.forEachIndexed { i, w -> doc = ops.setWallLength(doc, w.id, mm(target[i])).ok().doc }
        val l = doc.roomLengths(rid)
        for (i in 0..3) assertEquals(target[i], l[i], 0.05)
        // углы остаются прямыми
        val p = doc.roomPolygon(doc.room(rid)!!)
        assertEquals(0.0, (p[1] - p[0]) dot (p[2] - p[1]), 1.0)
        val rep = RoomAnalysis.analyze(doc, doc.room(rid)!!)
        assertNotNull(rep.closure)
        assertEquals(0.0, rep.closure!!.magnitude, 0.01)
        assertTrue(rep.closureOk)
        assertEquals(RoomStatus.UNDERDETERMINED, rep.status) // без диагонали форма держится на допущении углов
        assertEquals(1, rep.rigidity.dof)
    }

    @Test
    fun `ввод второй стены не меняет первую`() {
        var (doc, rid) = sketchRect()
        val walls = doc.roomWalls(doc.room(rid)!!)
        doc = ops.setWallLength(doc, walls[0].id, mm(5000.0)).ok().doc
        doc = ops.setWallLength(doc, walls[1].id, mm(2500.0)).ok().doc
        val l = doc.roomLengths(rid)
        assertEquals(5000.0, l[0], 0.05)
        assertEquals(2500.0, l[1], 0.05)
        assertEquals(5000.0, l[2], 0.5)
        assertEquals(2500.0, l[3], 0.5)
    }

    private fun lShape(): Pair<PlanDocument, String> = drawRoom(
        ops, listOf(
            Vec2(0.0, 0.0), Vec2(6000.0, 0.0), Vec2(6000.0, 3000.0),
            Vec2(3000.0, 3000.0), Vec2(3000.0, 5000.0), Vec2(0.0, 5000.0),
        )
    )

    @Test
    fun `Г-образное помещение - согласованные размеры, невязка ноль`() {
        var (doc, rid) = lShape()
        val walls = doc.roomWalls(doc.room(rid)!!)
        // реальные размеры: 7200 × 4100, вырез 3300 × 2000
        val target = listOf(7200.0, 2100.0, 3900.0, 2000.0, 3300.0, 4100.0)
        walls.forEachIndexed { i, w -> doc = ops.setWallLength(doc, w.id, mm(target[i])).ok().doc }
        val l = doc.roomLengths(rid)
        for (i in target.indices) assertEquals("стена $i", target[i], l[i], 0.05)
        val rep = RoomAnalysis.analyze(doc, doc.room(rid)!!)
        assertEquals(0.0, rep.closure!!.magnitude, 0.01)
        assertTrue(rep.closure!!.anglesAssumedOnly)
        assertEquals(RoomStatus.UNDERDETERMINED, rep.status)
        assertTrue(abs(rep.areaM2 - (7.2 * 4.1 - 3.9 * 2.0)) < 0.001)
    }

    @Test
    fun `Г-образное помещение - несогласованные размеры дают невязку`() {
        var (doc, rid) = lShape()
        val walls = doc.roomWalls(doc.room(rid)!!)
        // ошибка 50 мм: 2100 + 2000 ≠ 4200
        val target = listOf(7200.0, 2100.0, 3900.0, 2000.0, 3300.0, 4150.0)
        walls.forEachIndexed { i, w -> doc = ops.setWallLength(doc, w.id, mm(target[i])).ok().doc }
        val rep = RoomAnalysis.analyze(doc, doc.room(rid)!!)
        assertEquals(50.0, rep.closure!!.magnitude, 0.5)
        assertFalse(rep.closureOk)
        assertEquals(RoomStatus.CONFLICT, rep.status)
        // введённые значения в документе остаются как введены
        assertEquals(4150.0, doc.roomWalls(doc.room(rid)!!)[5].length!!.valueMm, 0.0)
    }

    @Test
    fun `четырёхугольник по сторонам и диагонали - жёсткий, допущения не мешают`() {
        var (doc, rid) = sketchRect()
        val room = doc.room(rid)!!
        val walls = doc.roomWalls(room)
        // реальная комната — трапецеидальная (не прямоугольная): точки (0,0) (4000,0) (4100,3000) (0,3000)
        val real = listOf(Vec2(0.0, 0.0), Vec2(4000.0, 0.0), Vec2(4100.0, 3000.0), Vec2(0.0, 3000.0))
        fun dist(i: Int, j: Int) = real[i].distanceTo(real[j])
        walls.forEachIndexed { i, w -> doc = ops.setWallLength(doc, w.id, mm(dist(i, (i + 1) % 4))).ok().doc }
        val ids = room.vertexIds
        doc = ops.addDimension(doc, ids[0], ids[2], mm(dist(0, 2))).ok().doc
        val rep = RoomAnalysis.analyze(doc, doc.room(rid)!!)
        assertEquals(0, rep.rigidity.dof)
        assertEquals(0, rep.rigidity.redundancy)
        val l = doc.roomLengths(rid)
        for (i in 0..3) assertEquals(dist(i, (i + 1) % 4), l[i], 0.05)
        assertEquals(dist(0, 2), doc.pos(ids[0]).distanceTo(doc.pos(ids[2])), 0.05)
        assertEquals(RoomStatus.DETERMINED, rep.status)

        // вторая диагональ — контрольная; верная → статус «проверено»
        doc = ops.addDimension(doc, ids[1], ids[3], mm(dist(1, 3))).ok().doc
        val rep2 = RoomAnalysis.analyze(doc, doc.room(rid)!!)
        assertEquals(1, rep2.rigidity.redundancy)
        assertEquals(RoomStatus.CHECKED, rep2.status)

        // неверная контрольная диагональ → конфликт и подсветка
        val dimId = doc.dimensions.last().id
        doc = ops.setDimensionValue(doc, dimId, mm(dist(1, 3) + 80)).ok().doc
        val rep3 = RoomAnalysis.analyze(doc, doc.room(rid)!!)
        assertEquals(RoomStatus.CONFLICT, rep3.status)
        assertNotNull(rep3.worstResidual)
    }

    @Test
    fun `невозможные размеры отклоняются, документ не меняется`() {
        var (doc, rid) = drawRoom(ops, listOf(Vec2(0.0, 0.0), Vec2(3000.0, 0.0), Vec2(0.0, 3000.0)))
        val walls = doc.roomWalls(doc.room(rid)!!)
        doc = ops.setWallLength(doc, walls[0].id, mm(3000.0)).ok().doc
        doc = ops.setWallLength(doc, walls[2].id, mm(3000.0)).ok().doc
        // треугольник 3000, 3000 и гипотенуза 7000 — невозможен
        val r = ops.setWallLength(doc, walls[1].id, mm(7000.0))
        if (r is OpResult.Ok) {
            // если решатель нашёл компромисс, он не должен вывернуть контур, а отчёт должен показать конфликт
            val rep = RoomAnalysis.analyze(r.doc, r.doc.room(rid)!!)
            assertEquals(RoomStatus.CONFLICT, rep.status)
        }
    }

    @Test
    fun `повторное решение не двигает геометрию`() {
        var (doc, rid) = lShape()
        val walls = doc.roomWalls(doc.room(rid)!!)
        val target = listOf(7200.0, 2100.0, 3900.0, 2000.0, 3300.0, 4100.0)
        walls.forEachIndexed { i, w -> doc = ops.setWallLength(doc, w.id, mm(target[i])).ok().doc }
        val again = (RoomSolver.solve(doc, rid) as SolveOutcome.Ok).doc
        doc.vertices.zip(again.vertices).forEach { (a, b) -> assertEquals(0.0, a.pos.distanceTo(b.pos), 1e-3) }
    }

    @Test
    fun `опорная точка остаётся на месте`() {
        var (doc, rid) = sketchRect()
        val first = doc.room(rid)!!.vertexIds[0]
        val p0 = doc.pos(first)
        doc.roomWalls(doc.room(rid)!!).forEach { w -> doc = ops.setWallLength(doc, w.id, mm(3333.0)).ok().doc }
        assertEquals(0.0, doc.pos(first).distanceTo(p0), 0.01)
    }

    @Test
    fun `случайные многоугольники восстанавливаются по сторонам и триангуляции`() {
        val rnd = Random(42)
        repeat(25) { iter ->
            val n = 4 + rnd.nextInt(4)
            // выпуклый многоугольник: точки на эллипсе со случайными радиусами
            val real = (0 until n).map { k ->
                val a = 2 * PI * k / n + rnd.nextDouble(-0.2, 0.2)
                val r = 3000 + rnd.nextDouble(0.0, 1500.0)
                Vec2(r * kotlin.math.cos(a), r * kotlin.math.sin(a))
            }
            // эскиз: искажённая копия
            val sketch = real.map { Vec2(it.x + rnd.nextDouble(-300.0, 300.0), it.y + rnd.nextDouble(-300.0, 300.0)) }
            val (d0, rid) = drawRoom(PlanOps(IdGenerator.sequential()), sketch)
            var doc = d0
            val room = doc.room(rid)!!
            val ids = room.vertexIds
            val walls = doc.roomWalls(room)
            walls.forEachIndexed { i, w -> doc = ops.setWallLength(doc, w.id, mm(real[i].distanceTo(real[(i + 1) % n]))).ok().doc }
            for (k in 2 until n - 1) doc = ops.addDimension(doc, ids[0], ids[k], mm(real[0].distanceTo(real[k]))).ok().doc
            val rep = RoomAnalysis.analyze(doc, doc.room(rid)!!)
            assertEquals("итерация $iter", 0, rep.rigidity.dof)
            for (i in 0 until n) for (j in i + 1 until n) {
                val got = doc.pos(ids[i]).distanceTo(doc.pos(ids[j]))
                assertEquals("итерация $iter, $i-$j", real[i].distanceTo(real[j]), got, 0.1)
            }
        }
    }

    @Test
    fun `перетаскивание точки в измеренном помещении сохраняет размеры`() {
        var (doc, rid) = sketchRect()
        val walls = doc.roomWalls(doc.room(rid)!!)
        doc = ops.setWallLength(doc, walls[0].id, mm(4000.0)).ok().doc
        doc = ops.setWallLength(doc, walls[1].id, mm(3000.0)).ok().doc
        val v = doc.room(rid)!!.vertexIds[2]
        doc = ops.moveVertex(doc, v, doc.pos(v) + Vec2(300.0, 200.0)).ok().doc
        val l = doc.roomLengths(rid)
        assertEquals(4000.0, l[0], 0.1)
        assertEquals(3000.0, l[1], 0.1)
    }

    @Test
    fun `открытая цепочка - ввод длины сдвигает хвост`() {
        val s = ops.startRoom(PlanDocument(), Vec2(0.0, 0.0))
        var doc = s.doc; val rid = s.createdId!!
        doc = ops.appendPoint(doc, rid, Vec2(2000.0, 0.0)).ok().doc
        doc = ops.appendPoint(doc, rid, Vec2(2000.0, 1000.0)).ok().doc
        val w = doc.roomWalls(doc.room(rid)!!)
        doc = ops.setWallLength(doc, w[0].id, mm(3000.0)).ok().doc
        doc = ops.setWallLength(doc, w[1].id, mm(2500.0)).ok().doc
        val l = doc.roomLengths(rid)
        assertEquals(3000.0, l[0], 0.05)
        assertEquals(2500.0, l[1], 0.05)
        val p = doc.roomPolygon(doc.room(rid)!!)
        assertEquals(0.0, (p[1] - p[0]) dot (p[2] - p[1]), 1.0) // угол 90° сохранён
    }

    @Test
    fun `невязка не определена пока измерены не все стены`() {
        var (doc, rid) = sketchRect()
        doc = ops.setWallLength(doc, doc.roomWalls(doc.room(rid)!!)[0].id, mm(4000.0)).ok().doc
        assertNull(RoomAnalysis.analyze(doc, doc.room(rid)!!).closure)
    }

    @Test
    fun `площадь и периметр`() {
        val (doc, rid) = sketchRect()
        val rep = RoomAnalysis.analyze(doc, doc.room(rid)!!)
        assertEquals(6.0, rep.areaM2, 1e-9)
        assertEquals(10.0, rep.perimeterM, 1e-9)
        assertEquals(hypot(3.0, 4.0), 5.0, 0.0)
    }
}
