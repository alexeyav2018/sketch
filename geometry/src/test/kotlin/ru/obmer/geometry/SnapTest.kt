package ru.obmer.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.model.Vertex
import kotlin.math.PI

class SnapTest {
    private val doc = PlanDocument(vertices = listOf(Vertex("a", 0.0, 0.0), Vertex("b", 3000.0, 2000.0)))
    private val all = SnapSettings()

    @Test
    fun `привязка к вершине имеет приоритет`() {
        val r = Snapper.snap(doc, Vec2(3050.0, 1960.0), Vec2(0.0, 0.0), all, tolMm = 100.0)
        assertEquals(SnapKind.VERTEX, r.kind)
        assertEquals("b", r.vertexId)
        assertEquals(Vec2(3000.0, 2000.0), r.pos)
    }

    @Test
    fun `угловая привязка к горизонтали с округлением длины до сетки`() {
        val r = Snapper.snap(doc, Vec2(2440.0, 130.0), Vec2(0.0, 0.0), all, tolMm = 50.0)
        assertEquals(SnapKind.ANGLE, r.kind)
        assertEquals(Vec2(2400.0, 0.0), r.pos)
    }

    @Test
    fun `угловая привязка 45 градусов`() {
        val r = Snapper.snap(doc, Vec2(1000.0, 1050.0), Vec2(0.0, 0.0), all.copy(toGrid = false), tolMm = 30.0)
        assertEquals(SnapKind.ANGLE, r.kind)
        assertEquals(PI / 4, r.angle!!, 1e-12)
        assertEquals(r.pos.x, r.pos.y, 1e-9)
    }

    @Test
    fun `вертикаль строго вертикальна`() {
        val r = Snapper.snap(doc, Vec2(15.0, -2333.0), Vec2(0.0, 0.0), all.copy(toGrid = false, toPoints = false), tolMm = 30.0)
        assertEquals(0.0, r.pos.x, 0.0)
        assertEquals(-2332.95, r.pos.y, 0.1)
    }

    @Test
    fun `выравнивание по существующей точке`() {
        val r = Snapper.snap(doc, Vec2(2990.0, 900.0), Vec2(500.0, 600.0), all.copy(toAngles = false), tolMm = 50.0)
        assertEquals(SnapKind.ALIGN, r.kind)
        assertEquals(3000.0, r.pos.x, 0.0)
        assertEquals(900.0, r.pos.y, 0.0)
    }

    @Test
    fun `угловая привязка с выравниванием по точке вдоль луча`() {
        // идём влево по горизонтали от (3000, 2500); точка «a» (0,0) задаёт X=0
        val r = Snapper.snap(doc, Vec2(-60.0, 2520.0), Vec2(3000.0, 2500.0), all.copy(toGrid = false), tolMm = 100.0)
        assertEquals(SnapKind.ANGLE, r.kind)
        assertEquals(Vec2(0.0, 2500.0), r.pos)
        assertEquals("a", r.alignX)
    }

    @Test
    fun `сетка`() {
        val r = Snapper.snap(PlanDocument(), Vec2(1234.0, 5678.0), null, all, tolMm = 10.0)
        assertEquals(SnapKind.GRID, r.kind)
        assertEquals(Vec2(1200.0, 5700.0), r.pos)
    }

    @Test
    fun `все привязки выключены`() {
        val r = Snapper.snap(doc, Vec2(3001.0, 2001.0), Vec2(0.0, 0.0), SnapSettings(false, false, false), tolMm = 100.0)
        assertEquals(SnapKind.NONE, r.kind)
        assertEquals(Vec2(3001.0, 2001.0), r.pos)
    }

    @Test
    fun `кратность 45`() {
        assertEquals(PI / 2, exactMultipleOf45(PI / 2 + 1e-6)!!, 0.0)
        assertTrue(exactMultipleOf45(0.3) == null)
    }

    @Test
    fun `хит-тест`() {
        val ops = PlanOps(IdGenerator.sequential())
        val (d, rid) = drawRoom(ops, listOf(Vec2(0.0, 0.0), Vec2(4000.0, 0.0), Vec2(4000.0, 3000.0), Vec2(0.0, 3000.0)))
        assertTrue(HitTester.pick(d, Vec2(10.0, 10.0), 100.0) is Hit.VertexHit)
        assertTrue(HitTester.pick(d, Vec2(2000.0, 40.0), 100.0) is Hit.WallHit)
        assertEquals(Hit.RoomHit(rid), HitTester.pick(d, Vec2(2000.0, 1500.0), 100.0))
        assertEquals(null, HitTester.pick(d, Vec2(9000.0, 1500.0), 100.0))
    }

    @Test
    fun `геометрия векторов`() {
        assertEquals(PI, wrapAngle(3 * PI), 1e-12)
        assertEquals(-PI / 2, wrapAngle(3 * PI / 2), 1e-12)
        val (d, t) = distanceToSegment(Vec2(5.0, 5.0), Vec2(0.0, 0.0), Vec2(10.0, 0.0))
        assertEquals(5.0, d, 1e-12); assertEquals(0.5, t, 1e-12)
        assertEquals(-12.0, signedArea(listOf(Vec2(0.0, 0.0), Vec2(0.0, 3.0), Vec2(4.0, 3.0), Vec2(4.0, 0.0))), 1e-12)
    }
}
