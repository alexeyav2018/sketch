package ru.obmer.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.obmer.geometry.io.PlanJson
import ru.obmer.geometry.model.Opening
import ru.obmer.geometry.model.OpeningType
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.solver.RoomSolver

class OpsTest {
    private val ops = PlanOps(IdGenerator.sequential())

    private fun rect() = drawRoom(ops, listOf(Vec2(0.0, 0.0), Vec2(4000.0, 0.0), Vec2(4000.0, 3000.0), Vec2(0.0, 3000.0)))

    @Test
    fun `замыкание по часовой приводится к обходу против часовой`() {
        val (doc, rid) = drawRoom(ops, listOf(Vec2(0.0, 0.0), Vec2(0.0, 3000.0), Vec2(4000.0, 3000.0), Vec2(4000.0, 0.0)))
        val room = doc.room(rid)!!
        assertTrue(signedArea(doc.roomPolygon(room)) > 0)
        assertEquals(4, doc.roomWalls(room).size)
        // стены ориентированы по обходу
        val ids = room.vertexIds
        doc.roomWalls(room).forEachIndexed { i, w ->
            assertEquals(ids[i], w.startId); assertEquals(ids[(i + 1) % 4], w.endId)
        }
        room.assumedTurns.values.forEach { assertEquals(Math.PI / 2, it, 1e-12) }
    }

    @Test
    fun `нельзя замкнуть меньше трёх точек и самопересечение`() {
        val s = ops.startRoom(PlanDocument(), Vec2(0.0, 0.0))
        var doc = ops.appendPoint(s.doc, s.createdId!!, Vec2(1000.0, 0.0)).ok().doc
        assertTrue(ops.closeRoom(doc, s.createdId!!) is OpResult.Fail)
        // «бантик»
        doc = ops.appendPoint(doc, s.createdId!!, Vec2(0.0, 1000.0)).ok().doc
        doc = ops.appendPoint(doc, s.createdId!!, Vec2(1000.0, 1000.0)).ok().doc
        assertTrue(ops.closeRoom(doc, s.createdId!!) is OpResult.Fail)
    }

    @Test
    fun `слишком короткая стена не добавляется`() {
        val s = ops.startRoom(PlanDocument(), Vec2(0.0, 0.0))
        assertTrue(ops.appendPoint(s.doc, s.createdId!!, Vec2(1.0, 0.0)) is OpResult.Fail)
    }

    @Test
    fun `удаление вершины сливает стены`() {
        val (doc, rid) = rect()
        val v = doc.room(rid)!!.vertexIds[2]
        val d = ops.deleteVertex(doc, v).ok().doc
        val room = d.room(rid)!!
        assertEquals(3, room.vertexIds.size)
        assertTrue(room.closed)
        assertEquals(3, d.roomWalls(room).size)
        assertEquals(3, d.walls.size)
    }

    @Test
    fun `удаление стены размыкает контур, проёмы на ней удаляются`() {
        var (doc, rid) = rect()
        val w = doc.roomWalls(doc.room(rid)!!)[1]
        doc = ops.addOpening(doc, Opening("", w.id, OpeningType.DOOR, mm(200.0), mm(900.0))).ok().doc
        val d = ops.deleteWall(doc, w.id).ok().doc
        val room = d.room(rid)!!
        assertFalse(room.closed)
        assertEquals(4, room.vertexIds.size)
        assertEquals(3, d.roomWalls(room).size)
        assertTrue(d.openings.isEmpty())
    }

    @Test
    fun `удаление средней стены цепочки делит её на две`() {
        val s = ops.startRoom(PlanDocument(), Vec2(0.0, 0.0))
        var doc = s.doc; val rid = s.createdId!!
        for (p in listOf(Vec2(1000.0, 0.0), Vec2(2000.0, 0.0), Vec2(3000.0, 0.0))) doc = ops.appendPoint(doc, rid, p).ok().doc
        val w = doc.roomWalls(doc.room(rid)!!)[1]
        val d = ops.deleteWall(doc, w.id).ok().doc
        assertEquals(2, d.rooms.size)
        assertEquals(2, d.walls.size)
    }

    @Test
    fun `удаление помещения удаляет всё связанное`() {
        var (doc, rid) = rect()
        val ids = doc.room(rid)!!.vertexIds
        doc = ops.addDimension(doc, ids[0], ids[2], null).ok().doc
        val d = ops.deleteRoom(doc, rid).ok().doc
        assertTrue(d.vertices.isEmpty() && d.walls.isEmpty() && d.dimensions.isEmpty() && d.rooms.isEmpty())
    }

    @Test
    fun `разбиение стены`() {
        var (doc, rid) = rect()
        val w = doc.roomWalls(doc.room(rid)!!)[0]
        doc = ops.setWallLength(doc, w.id, mm(4000.0)).ok().doc
        doc = ops.addOpening(doc, Opening("", w.id, OpeningType.WINDOW, mm(2500.0), mm(1000.0))).ok().doc
        val r = ops.splitWall(doc, w.id, Vec2(1000.0, 10.0)).ok()
        val d = r.doc
        val room = d.room(rid)!!
        assertEquals(5, room.vertexIds.size)
        assertEquals(5, d.roomWalls(room).size)
        val o = d.openings.single()
        val (s, e) = OpeningGeometry.span(d, o)
        assertEquals(1500.0, s, 1e-6)
        assertEquals(2500.0, e, 1e-6)
        // разбиение внутри проёма запрещено
        assertTrue(ops.splitWall(d, o.wallId, Vec2(3000.0, 0.0)) is OpResult.Fail)
    }

    @Test
    fun `проём - отступ от начала и от конца`() {
        var (doc, rid) = rect()
        val w = doc.roomWalls(doc.room(rid)!!)[0]
        doc = ops.addOpening(doc, Opening("", w.id, OpeningType.DOOR, mm(300.0), mm(900.0), fromEnd = true)).ok().doc
        val o = doc.openings.single()
        val (s, e) = OpeningGeometry.span(doc, o)
        assertEquals(2800.0, s, 1e-9)
        assertEquals(3700.0, e, 1e-9)
        val (a, b) = OpeningGeometry.points(doc, o)!!
        assertEquals(Vec2(2800.0, 0.0), a)
        assertEquals(Vec2(3700.0, 0.0), b)
    }

    @Test
    fun `проём не помещается в измеренную стену`() {
        var (doc, rid) = rect()
        val w = doc.roomWalls(doc.room(rid)!!)[0]
        doc = ops.setWallLength(doc, w.id, mm(2000.0)).ok().doc
        val r = ops.addOpening(doc, Opening("", w.id, OpeningType.WINDOW, mm(1500.0), mm(1000.0)))
        assertTrue(r is OpResult.Fail)
    }

    @Test
    fun `диагональ только внутри одного помещения и не по стене`() {
        val (d1, r1) = rect()
        val (d2, r2) = drawRoom(ops, listOf(Vec2(5000.0, 0.0), Vec2(7000.0, 0.0), Vec2(7000.0, 2000.0)), d1)
        val a = d2.room(r1)!!.vertexIds[0]
        val b = d2.room(r2)!!.vertexIds[0]
        assertTrue(ops.addDimension(d2, a, b, null) is OpResult.Fail)
        val ids = d2.room(r1)!!.vertexIds
        assertTrue(ops.addDimension(d2, ids[0], ids[1], null) is OpResult.Fail)
        assertTrue(ops.addDimension(d2, ids[0], ids[2], null) is OpResult.Ok)
    }

    @Test
    fun `заметки`() {
        var doc = PlanDocument()
        val r = ops.addNote(doc, Vec2(1.0, 2.0), "  Трещина  ").ok()
        doc = r.doc
        assertEquals("Трещина", doc.notes.single().text)
        doc = ops.updateNote(doc, r.createdId!!, "").ok().doc
        assertTrue(doc.notes.isEmpty())
        assertTrue(ops.addNote(doc, Vec2.ZERO, " ") is OpResult.Fail)
    }

    @Test
    fun `высота и имя помещения`() {
        var (doc, rid) = rect()
        doc = ops.updateRoom(doc, rid, name = "Кухня", height = mm(2650.0)).ok().doc
        assertEquals("Кухня", doc.room(rid)!!.name)
        assertEquals(2650.0, doc.room(rid)!!.height!!.valueMm, 0.0)
        doc = ops.updateRoom(doc, rid, clearHeight = true).ok().doc
        assertNull(doc.room(rid)!!.height)
    }

    @Test
    fun `перетаскивание угла снимает допущения рядом`() {
        val (doc, rid) = rect()
        val v = doc.room(rid)!!.vertexIds[2]
        val d = ops.moveVertex(doc, v, Vec2(4500.0, 3300.0)).ok().doc
        val room = d.room(rid)!!
        assertEquals(Vec2(4500.0, 3300.0), d.pos(v))
        assertEquals(1, room.assumedTurns.size)
    }

    @Test
    fun `JSON - запись и чтение без потерь`() {
        var (doc, rid) = rect()
        val w = doc.roomWalls(doc.room(rid)!!)[0]
        doc = ops.setWallLength(doc, w.id, mm(4123.0)).ok().doc
        doc = ops.addOpening(doc, Opening("", w.id, OpeningType.WINDOW, mm(500.0), mm(1200.0), mm(1400.0), mm(850.0))).ok().doc
        doc = ops.addNote(doc, Vec2(100.0, 100.0), "Электрощит").ok().doc
        val s = PlanJson.encodeVerified(doc)
        val back = PlanJson.decode(s)
        assertEquals(doc, back.doc)
        assertFalse(back.readOnly)
        assertTrue(s.contains("\"kind\":\"manual\""))
    }

    @Test
    fun `JSON - документ из будущей версии открывается только для чтения`() {
        val s = PlanJson.encode(PlanDocument()).replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        val d = PlanJson.decode(s.replace("{", "{\"futureField\":1,"))
        assertTrue(d.readOnly)
        assertNotNull(d.doc)
    }

    @Test
    fun `минимальная стена`() {
        assertEquals(10.0, RoomSolver.MIN_WALL_MM, 0.0)
    }

    @Test
    fun `удаление вершины переносит диагональ в длину новой стены`() {
        val (doc0, rid) = rect()
        val ids = doc0.room(rid)!!.vertexIds
        // диагональ 1–3 (через вершину 2); после удаления вершины 2 она станет стеной
        val d1 = ops.addDimension(doc0, ids[1], ids[3], mm(5000.0)).ok().doc
        val d = ops.deleteVertex(d1, ids[2]).ok().doc
        assertTrue(d.dimensions.isEmpty())
        val w = d.wallBetween(ids[1], ids[3])
        assertNotNull(w)
        assertEquals(5000.0, w!!.length!!.valueMm, 1e-9)
    }

    @Test
    fun `после удаления вершины стены ориентированы по обходу и делятся`() {
        val (doc0, rid) = rect()
        var d = ops.deleteVertex(doc0, doc0.room(rid)!!.vertexIds[2]).ok().doc
        val room = d.room(rid)!!
        d.roomWalls(room).forEachIndexed { i, w ->
            assertEquals(room.vertexIds[i], w.startId)
            assertEquals(room.vertexIds[(i + 1) % room.vertexIds.size], w.endId)
        }
        val w = d.roomWalls(room)[1]
        val a = d.vertex(w.startId)!!.pos; val b = d.vertex(w.endId)!!.pos
        d = ops.splitWall(d, w.id, (a + b) * 0.5).ok().doc
        assertEquals(4, d.room(rid)!!.vertexIds.size)
        assertEquals(4, d.roomWalls(d.room(rid)!!).size)
    }

    @Test
    fun `перенос точки в соседнюю отклоняется`() {
        val (doc, rid) = rect()
        val ids = doc.room(rid)!!.vertexIds
        assertTrue(ops.moveVertex(doc, ids[1], doc.vertex(ids[0])!!.pos) is OpResult.Fail)
    }

    @Test
    fun `первая диагональ масштабирует помещение`() {
        val (doc0, rid) = rect()
        val ids = doc0.room(rid)!!.vertexIds
        val d = ops.addDimension(doc0, ids[0], ids[2], mm(10000.0)).ok().doc
        val p0 = d.vertex(ids[0])!!.pos; val p2 = d.vertex(ids[2])!!.pos
        assertEquals(10000.0, p0.distanceTo(p2), 0.5)
        // форма сохранилась: 8000 × 6000
        assertEquals(8000.0, d.roomLengths(rid)[0], 0.5)
    }

    @Test
    fun `удаление крайней стены цепочки убирает висящую точку`() {
        val (doc, rid) = drawRoom(ops, listOf(Vec2(0.0, 0.0), Vec2(3000.0, 0.0), Vec2(3000.0, 2000.0)), close = false)
        val last = doc.roomWalls(doc.room(rid)!!).last()
        val d = ops.deleteWall(doc, last.id).ok().doc
        assertEquals(1, d.rooms.size)
        assertEquals(2, d.room(rid)!!.vertexIds.size)
        assertEquals(2, d.vertices.size)
        assertEquals(1, d.walls.size)
    }
}
