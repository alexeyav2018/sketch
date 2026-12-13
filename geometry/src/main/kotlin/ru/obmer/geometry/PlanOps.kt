package ru.obmer.geometry

import ru.obmer.geometry.model.Dimension
import ru.obmer.geometry.model.Measurement
import ru.obmer.geometry.model.Note
import ru.obmer.geometry.model.Opening
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.model.Room
import ru.obmer.geometry.model.Vertex
import ru.obmer.geometry.model.Wall
import ru.obmer.geometry.solver.RoomSolver
import ru.obmer.geometry.solver.SolveOutcome
import java.util.UUID

/** Генератор идентификаторов (UUID — для обмена с ПК и слияния; в тестах — последовательный). */
fun interface IdGenerator {
    fun next(prefix: String): String

    companion object {
        val Uuid = IdGenerator { prefix -> prefix + "_" + UUID.randomUUID().toString().replace("-", "").take(16) }
        fun sequential(): IdGenerator {
            var n = 0
            return IdGenerator { prefix -> "$prefix${++n}" }
        }
    }
}

/** Результат операции: новый документ или отказ с понятной причиной (документ не меняется). */
sealed interface OpResult {
    data class Ok(val doc: PlanDocument, val createdId: String? = null) : OpResult
    data class Fail(val message: String) : OpResult
}

/** Чистые операции редактирования плана. */
class PlanOps(private val ids: IdGenerator = IdGenerator.Uuid) {

    // ---------- рисование стен ----------

    /** Начать новое помещение (цепочку) с точки [p]. Возвращает id помещения. */
    fun startRoom(doc: PlanDocument, p: Vec2, name: String = ""): OpResult.Ok {
        val v = Vertex(ids.next("v"), p.x, p.y)
        val roomName = name.ifBlank { "Помещение ${doc.rooms.size + 1}" }
        val room = Room(ids.next("r"), roomName, listOf(v.id))
        return OpResult.Ok(doc.copy(vertices = doc.vertices + v, rooms = doc.rooms + room), room.id)
    }

    /** Добавить к открытой цепочке [roomId] новую точку и стену до неё. */
    fun appendPoint(doc: PlanDocument, roomId: String, p: Vec2): OpResult {
        val room = doc.room(roomId) ?: return OpResult.Fail("Помещение не найдено")
        if (room.closed) return OpResult.Fail("Контур уже замкнут")
        val lastId = room.vertexIds.last()
        val last = doc.pos(lastId)
        if (last.distanceTo(p) < RoomSolver.MIN_WALL_MM) return OpResult.Fail("Слишком короткая стена")
        val v = Vertex(ids.next("v"), p.x, p.y)
        val w = Wall(ids.next("w"), lastId, v.id, thicknessMm = doc.defaultWallThicknessMm)
        var newRoom = room.copy(vertexIds = room.vertexIds + v.id)
        var d = doc.copy(vertices = doc.vertices + v, walls = doc.walls + w)
        newRoom = recordAssumptions(d, newRoom)
        d = d.replaceRoom(newRoom)
        return OpResult.Ok(d, v.id)
    }

    /** Замкнуть контур: стена от последней точки к первой. Контур приводится к обходу против часовой. */
    fun closeRoom(doc: PlanDocument, roomId: String): OpResult {
        val room = doc.room(roomId) ?: return OpResult.Fail("Помещение не найдено")
        if (room.closed) return OpResult.Fail("Контур уже замкнут")
        if (room.vertexIds.size < 3) return OpResult.Fail("Для замыкания нужно минимум 3 точки")
        val first = room.vertexIds.first(); val last = room.vertexIds.last()
        val w = Wall(ids.next("w"), last, first, thicknessMm = doc.defaultWallThicknessMm)
        var d = doc.copy(walls = doc.walls + w)
        var r = room.copy(closed = true)
        if (signedArea(d.roomPolygon(r)) < 0) {
            val res = reverseRoom(d, r); d = res.first; r = res.second
        }
        r = recordAssumptions(d, r)
        d = d.replaceRoom(r)
        if (intersectsSelf(d.roomPolygon(r))) return OpResult.Fail("Контур самопересекается")
        return OpResult.Ok(d, r.id)
    }

    /** Удалить последнюю точку открытой цепочки (шаг назад при рисовании). */
    fun removeLastPoint(doc: PlanDocument, roomId: String): OpResult {
        val room = doc.room(roomId) ?: return OpResult.Fail("Помещение не найдено")
        if (room.closed) return OpResult.Fail("Контур замкнут")
        return deleteVertex(doc, room.vertexIds.last())
    }

    /**
     * Принятые допущения об углах: если поворот в вершине (или направление первой стены) точно кратен 45°
     * — значит, точка поставлена по угловой привязке; фиксируем это как допущение.
     */
    private fun recordAssumptions(doc: PlanDocument, room: Room): Room {
        val poly = doc.roomPolygon(room)
        val n = poly.size
        val turns = room.assumedTurns.toMutableMap()
        for (i in 0 until n) {
            val id = room.vertexIds[i]
            if (id in turns) continue
            val t = RoomSolver.turnAt(poly, room.closed, i) ?: continue
            val e = exactMultipleOf45(t, Math.toRadians(0.01))
            if (e != null) turns[id] = e
        }
        var firstDir = room.assumedFirstDirection
        if (firstDir == null && n >= 2) firstDir = exactMultipleOf45((poly[1] - poly[0]).angle, Math.toRadians(0.01))
        return room.copy(assumedTurns = turns, assumedFirstDirection = firstDir)
    }

    private fun reverseRoom(doc: PlanDocument, room: Room): Pair<PlanDocument, Room> {
        // обход в обратную сторону с сохранением первой вершины
        val ids = listOf(room.vertexIds.first()) + room.vertexIds.drop(1).reversed()
        val roomWallIds = doc.roomWalls(room).map { it.id }.toSet()
        val walls = doc.walls.map { w -> if (w.id in roomWallIds) w.copy(startId = w.endId, endId = w.startId) else w }
        val openings = doc.openings.map { o -> if (o.wallId in roomWallIds) o.copy(fromEnd = !o.fromEnd) else o }
        val r = room.copy(
            vertexIds = ids,
            assumedTurns = room.assumedTurns.mapValues { -it.value },
            assumedFirstDirection = null,
        )
        return doc.copy(walls = walls, openings = openings).replaceRoom(r) to r
    }

    // ---------- перемещение ----------

    /** Переместить вершину. Если в помещении есть введённые размеры — остальная геометрия подстраивается. */
    fun moveVertex(doc: PlanDocument, vertexId: String, p: Vec2, solve: Boolean = true): OpResult {
        val room = doc.roomOfVertex(vertexId)
        val moved = doc.copy(vertices = doc.vertices.map { if (it.id == vertexId) Vertex(it.id, p.x, p.y) else it })
        if (room == null) return OpResult.Ok(moved)
        val poly = moved.roomPolygon(room)
        val segs = if (room.closed) poly.size else poly.size - 1
        for (k in 0 until segs) if (poly[k].distanceTo(poly[(k + 1) % poly.size]) < RoomSolver.MIN_WALL_MM)
            return OpResult.Fail("Точки совпадают — стена нулевой длины")
        if (room.closed && intersectsSelf(poly)) return OpResult.Fail("Контур самопересекается")
        // при перетаскивании угла допущения в нём и соседях больше не верны
        val r2 = dropAssumptionsAround(room, vertexId)
        var d = moved.replaceRoom(r2)
        if (solve && RoomSolver.constraints(d, r2).isNotEmpty()) {
            when (val s = RoomSolver.solve(d, r2.id, anchorId = vertexId, steps = 1)) {
                is SolveOutcome.Ok -> d = s.doc
                is SolveOutcome.Rejected -> return OpResult.Fail(s.reason)
            }
        }
        return OpResult.Ok(d)
    }

    private fun dropAssumptionsAround(room: Room, vertexId: String): Room {
        val i = room.vertexIds.indexOf(vertexId)
        val n = room.vertexIds.size
        val affected = setOf(room.vertexIds[i], room.vertexIds[(i + 1) % n], room.vertexIds[(i - 1 + n) % n])
        return room.copy(
            assumedTurns = room.assumedTurns - affected,
            assumedFirstDirection = if (i <= 1 || (room.closed && i == n - 1)) null else room.assumedFirstDirection,
        )
    }

    fun moveRoom(doc: PlanDocument, roomId: String, delta: Vec2): OpResult {
        val room = doc.room(roomId) ?: return OpResult.Fail("Помещение не найдено")
        val set = room.vertexIds.toSet()
        return OpResult.Ok(doc.copy(vertices = doc.vertices.map { if (it.id in set) Vertex(it.id, it.x + delta.x, it.y + delta.y) else it }))
    }

    fun moveNote(doc: PlanDocument, noteId: String, p: Vec2): OpResult =
        OpResult.Ok(doc.copy(notes = doc.notes.map { if (it.id == noteId) it.copy(x = p.x, y = p.y) else it }))

    // ---------- размеры ----------

    /**
     * Ввести (или снять при null) длину стены. Первый введённый размер помещения масштабирует весь эскиз
     * равномерно (эскиз «не в масштабе» → в масштабе), дальше работает решатель.
     */
    fun setWallLength(doc: PlanDocument, wallId: String, m: Measurement?): OpResult {
        val wall = doc.wall(wallId) ?: return OpResult.Fail("Стена не найдена")
        if (m != null && m.valueMm < RoomSolver.MIN_WALL_MM) return OpResult.Fail("Длина должна быть больше ${RoomSolver.MIN_WALL_MM.toInt()} мм")
        val room = doc.roomOfWall(wallId) ?: return OpResult.Fail("Помещение не найдено")
        var d = doc
        if (m != null && RoomSolver.constraints(doc, room).isEmpty()) {
            val k = m.valueMm / doc.wallLength(wall)
            d = scaleRoom(d, room, k, doc.pos(room.vertexIds.first()))
        }
        d = d.copy(walls = d.walls.map { if (it.id == wallId) it.copy(length = m) else it })
        return solveRoom(d, room.id, anchor = wall.startId)
    }

    /** Добавить диагональ/контрольный размер между двумя вершинами одного помещения. */
    fun addDimension(doc: PlanDocument, aId: String, bId: String, m: Measurement?): OpResult {
        if (aId == bId) return OpResult.Fail("Выберите две разные точки")
        val ra = doc.roomOfVertex(aId); val rb = doc.roomOfVertex(bId)
        if (ra == null || ra.id != rb?.id) return OpResult.Fail("Размер можно задать только между точками одного помещения")
        if (doc.wallBetween(aId, bId) != null) return OpResult.Fail("Это стена — введите её длину тапом по стене")
        if (doc.dimensions.any { (it.aId == aId && it.bId == bId) || (it.aId == bId && it.bId == aId) })
            return OpResult.Fail("Такой размер уже есть")
        val dim = Dimension(ids.next("d"), aId, bId, value = m)
        var d = doc.copy(dimensions = doc.dimensions + dim)
        if (m != null && RoomSolver.constraints(doc, ra).isEmpty()) {
            d = scaleRoom(d, ra, m.valueMm / doc.pos(aId).distanceTo(doc.pos(bId)), doc.pos(ra.vertexIds.first()))
        }
        if (m == null) return OpResult.Ok(d, dim.id)
        return when (val r = solveRoom(d, ra.id, anchor = ra.vertexIds.first())) {
            is OpResult.Ok -> r.copy(createdId = dim.id)
            is OpResult.Fail -> r
        }
    }

    fun setDimensionValue(doc: PlanDocument, dimId: String, m: Measurement?): OpResult {
        val dim = doc.dimension(dimId) ?: return OpResult.Fail("Размер не найден")
        val room = doc.roomOfVertex(dim.aId) ?: return OpResult.Fail("Помещение не найдено")
        var d = doc.copy(dimensions = doc.dimensions.map { if (it.id == dimId) it.copy(value = m) else it })
        if (m != null && RoomSolver.constraints(doc, room).isEmpty()) {
            d = scaleRoom(d, room, m.valueMm / doc.pos(dim.aId).distanceTo(doc.pos(dim.bId)), doc.pos(room.vertexIds.first()))
        }
        return solveRoom(d, room.id, anchor = room.vertexIds.first())
    }

    fun deleteDimension(doc: PlanDocument, dimId: String): OpResult =
        OpResult.Ok(doc.copy(dimensions = doc.dimensions.filterNot { it.id == dimId }))

    fun solveRoom(doc: PlanDocument, roomId: String, anchor: String? = null): OpResult =
        when (val s = RoomSolver.solve(doc, roomId, anchor)) {
            is SolveOutcome.Ok -> OpResult.Ok(s.doc)
            is SolveOutcome.Rejected -> OpResult.Fail(s.reason)
        }

    private fun scaleRoom(doc: PlanDocument, room: Room, k: Double, center: Vec2): PlanDocument {
        val set = room.vertexIds.toSet()
        return doc.copy(vertices = doc.vertices.map {
            if (it.id in set) {
                val p = center + (it.pos - center) * k
                Vertex(it.id, p.x, p.y)
            } else it
        })
    }

    // ---------- свойства помещения ----------

    fun updateRoom(doc: PlanDocument, roomId: String, name: String? = null, height: Measurement? = null, clearHeight: Boolean = false): OpResult {
        val room = doc.room(roomId) ?: return OpResult.Fail("Помещение не найдено")
        val r = room.copy(
            name = name ?: room.name,
            height = if (clearHeight) null else height ?: room.height,
        )
        return OpResult.Ok(doc.replaceRoom(r))
    }

    // ---------- проёмы ----------

    fun addOpening(doc: PlanDocument, opening: Opening): OpResult {
        doc.wall(opening.wallId) ?: return OpResult.Fail("Стена не найдена")
        val o = if (opening.id.isBlank()) opening.copy(id = ids.next("o")) else opening
        val err = OpeningGeometry.validate(doc, o)
        if (err != null) return OpResult.Fail(err)
        return OpResult.Ok(doc.copy(openings = doc.openings + o), o.id)
    }

    fun updateOpening(doc: PlanDocument, opening: Opening): OpResult {
        if (doc.opening(opening.id) == null) return OpResult.Fail("Проём не найден")
        val err = OpeningGeometry.validate(doc, opening)
        if (err != null) return OpResult.Fail(err)
        return OpResult.Ok(doc.copy(openings = doc.openings.map { if (it.id == opening.id) opening else it }))
    }

    fun deleteOpening(doc: PlanDocument, id: String): OpResult =
        OpResult.Ok(doc.copy(openings = doc.openings.filterNot { it.id == id }))

    // ---------- заметки ----------

    fun addNote(doc: PlanDocument, p: Vec2, text: String): OpResult {
        if (text.isBlank()) return OpResult.Fail("Пустая заметка")
        val n = Note(ids.next("n"), p.x, p.y, text.trim())
        return OpResult.Ok(doc.copy(notes = doc.notes + n), n.id)
    }

    fun updateNote(doc: PlanDocument, id: String, text: String): OpResult {
        if (text.isBlank()) return deleteNote(doc, id)
        return OpResult.Ok(doc.copy(notes = doc.notes.map { if (it.id == id) it.copy(text = text.trim()) else it }))
    }

    fun deleteNote(doc: PlanDocument, id: String): OpResult = OpResult.Ok(doc.copy(notes = doc.notes.filterNot { it.id == id }))

    // ---------- удаление ----------

    /** Удалить вершину: соседние стены сливаются в одну (её размер сбрасывается). */
    fun deleteVertex(doc: PlanDocument, vertexId: String): OpResult {
        val room = doc.roomOfVertex(vertexId) ?: return OpResult.Fail("Точка не найдена")
        val ids0 = room.vertexIds
        val i = ids0.indexOf(vertexId)
        val n = ids0.size
        val incident = doc.wallsAt(vertexId).map { it.id }.toSet()
        var walls = doc.walls.filterNot { it.id in incident }
        val newIds = ids0.filterIndexed { k, _ -> k != i }
        var closed = room.closed
        val prev = ids0[(i - 1 + n) % n]; val next = ids0[(i + 1) % n]
        val interior = room.closed || (i in 1 until n - 1)
        if (closed && newIds.size < 3) closed = false
        var dims = doc.dimensions.filterNot { it.aId == vertexId || it.bId == vertexId }
        if (interior && newIds.size >= 2 && (room.closed && newIds.size >= 3 || !room.closed)) {
            if (walls.none { (it.startId == prev && it.endId == next) || (it.startId == next && it.endId == prev) }) {
                // если между соседями была диагональ — её значение становится длиной новой стены
                val diag = dims.firstOrNull { (it.aId == prev && it.bId == next) || (it.aId == next && it.bId == prev) }
                walls = walls + Wall(this.ids.next("w"), prev, next, thicknessMm = doc.defaultWallThicknessMm, length = diag?.value)
                if (diag != null) dims = dims - diag
            }
        }
        var d = doc.copy(
            vertices = doc.vertices.filterNot { it.id == vertexId },
            walls = walls,
            openings = doc.openings.filterNot { it.wallId in incident },
            dimensions = dims,
        )
        if (newIds.isEmpty()) return OpResult.Ok(d.copy(rooms = d.rooms.filterNot { it.id == room.id }))
        val r = room.copy(
            vertexIds = newIds,
            closed = closed,
            assumedTurns = room.assumedTurns - setOf(vertexId, prev, next),
            assumedFirstDirection = if (i == 0 || i == 1) null else room.assumedFirstDirection,
        )
        d = orientWalls(d.replaceRoom(r), r.id).pruneOrphans()
        d.room(r.id)?.let { d = d.replaceRoom(recordAssumptions(d, it)) }
        return OpResult.Ok(d)
    }

    /** Ориентировать стены помещения по направлению обхода (проёмы сохраняют положение: fromEnd меняется). */
    internal fun orientWalls(doc: PlanDocument, roomId: String): PlanDocument {
        val room = doc.room(roomId) ?: return doc
        val ids = room.vertexIds
        val n = ids.size
        val segs = if (room.closed) n else n - 1
        val flip = HashSet<String>()
        for (i in 0 until segs) {
            val a = ids[i]; val b = ids[(i + 1) % n]
            val w = doc.wallBetween(a, b) ?: continue
            if (w.startId == b && w.endId == a) flip += w.id
        }
        if (flip.isEmpty()) return doc
        return doc.copy(
            walls = doc.walls.map { if (it.id in flip) it.copy(startId = it.endId, endId = it.startId) else it },
            openings = doc.openings.map { if (it.wallId in flip) it.copy(fromEnd = !it.fromEnd) else it },
        )
    }

    /** Удалить стену: замкнутый контур размыкается, у цепочки — разделяется на две. */
    fun deleteWall(doc: PlanDocument, wallId: String): OpResult {
        val wall = doc.wall(wallId) ?: return OpResult.Fail("Стена не найдена")
        val room = doc.roomOfWall(wallId) ?: return OpResult.Fail("Помещение не найдено")
        val ids0 = room.vertexIds
        val n = ids0.size
        var d = doc.copy(
            walls = doc.walls.filterNot { it.id == wallId },
            openings = doc.openings.filterNot { it.wallId == wallId },
        )
        // индекс k: стена между ids0[k] и ids0[k+1]
        val k = (0 until n).first { j ->
            val a = ids0[j]; val b = ids0[(j + 1) % n]
            (wall.startId == a && wall.endId == b) || (wall.startId == b && wall.endId == a)
        }
        if (room.closed) {
            // начинаем обход с вершины после удалённой стены
            val rotated = (1..n).map { ids0[(k + it) % n] }
            val r = room.copy(vertexIds = rotated, closed = false, assumedTurns = room.assumedTurns - setOf(ids0[k], ids0[(k + 1) % n]), assumedFirstDirection = null)
            d = d.replaceRoom(r)
        } else {
            val first = ids0.subList(0, k + 1)
            val second = ids0.subList(k + 1, n)
            val newRooms = d.rooms.filterNot { it.id == room.id }.toMutableList()
            val dropVertices = HashSet<String>()
            if (first.size >= 2) {
                newRooms += room.copy(vertexIds = first.toList(), assumedTurns = room.assumedTurns.filterKeys { it in first && it != ids0[k] })
            } else dropVertices += first
            if (second.size >= 2) {
                newRooms += room.copy(
                    id = ids.next("r"), name = room.name + " (2)", vertexIds = second.toList(),
                    assumedTurns = room.assumedTurns.filterKeys { it in second && it != ids0[k + 1] },
                    assumedFirstDirection = null,
                )
            } else dropVertices += second
            d = d.copy(rooms = newRooms, vertices = d.vertices.filterNot { it.id in dropVertices })
        }
        return OpResult.Ok(d.pruneOrphans())
    }

    fun deleteRoom(doc: PlanDocument, roomId: String): OpResult {
        val room = doc.room(roomId) ?: return OpResult.Fail("Помещение не найдено")
        val vs = room.vertexIds.toSet()
        val ws = doc.walls.filter { it.startId in vs || it.endId in vs }.map { it.id }.toSet()
        return OpResult.Ok(doc.copy(
            rooms = doc.rooms.filterNot { it.id == roomId },
            vertices = doc.vertices.filterNot { it.id in vs },
            walls = doc.walls.filterNot { it.id in ws },
            openings = doc.openings.filterNot { it.wallId in ws },
            dimensions = doc.dimensions.filterNot { it.aId in vs || it.bId in vs },
        ))
    }

    /** Вставить точку на стену (разбить стену). Размер стены сбрасывается, проёмы перепривязываются. */
    fun splitWall(doc: PlanDocument, wallId: String, p: Vec2): OpResult {
        val wall = doc.wall(wallId) ?: return OpResult.Fail("Стена не найдена")
        val room = doc.roomOfWall(wallId) ?: return OpResult.Fail("Помещение не найдено")
        val a = doc.pos(wall.startId); val b = doc.pos(wall.endId)
        val (_, t) = distanceToSegment(p, a, b)
        val total = a.distanceTo(b)
        val splitAt = total * t
        if (splitAt < RoomSolver.MIN_WALL_MM || total - splitAt < RoomSolver.MIN_WALL_MM) return OpResult.Fail("Слишком близко к углу")
        for (o in doc.openings.filter { it.wallId == wallId }) {
            val (s, e) = OpeningGeometry.span(doc, o)
            if (splitAt > s && splitAt < e) return OpResult.Fail("Точка попадает в проём")
        }
        val pos = a + (b - a) * t
        val v = Vertex(ids.next("v"), pos.x, pos.y)
        val w1 = wall.copy(id = ids.next("w"), endId = v.id, length = null)
        val w2 = wall.copy(id = ids.next("w"), startId = v.id, length = null)
        val openings = doc.openings.map { o ->
            if (o.wallId != wallId) o else {
                val (s, e) = OpeningGeometry.span(doc, o)
                when {
                    // опорный угол остался у своей половины — измеренный отступ сохраняется как есть
                    e <= splitAt && !o.fromEnd -> o.copy(wallId = w1.id)
                    e > splitAt && o.fromEnd -> o.copy(wallId = w2.id)
                    // иначе отступ пересчитывается от новой точки (по геометрии)
                    e <= splitAt -> o.copy(wallId = w1.id, offset = o.offset?.copy(valueMm = s), fromEnd = false)
                    else -> o.copy(wallId = w2.id, offset = o.offset?.copy(valueMm = s - splitAt), fromEnd = false)
                }
            }
        }
        val ids0 = room.vertexIds
        val ia = ids0.indexOf(wall.startId); val ib = ids0.indexOf(wall.endId)
        val n = ids0.size
        val insertAt = when {
            ia + 1 == ib -> ib
            ib + 1 == ia -> ia
            else -> 0 // замыкающая стена (последняя → первая): точка в конец обхода
        }.let { if (it == 0) n else it }
        val newIds = ids0.toMutableList().also { it.add(insertAt, v.id) }
        val r = room.copy(vertexIds = newIds, assumedTurns = room.assumedTurns + (v.id to 0.0))
        val d = doc.copy(
            vertices = doc.vertices + v,
            walls = doc.walls.filterNot { it.id == wallId } + w1 + w2,
            openings = openings,
        ).replaceRoom(r)
        return OpResult.Ok(d, v.id)
    }

    // ---------- служебное ----------

    private fun intersectsSelf(p: List<Vec2>): Boolean {
        val n = p.size
        if (n < 4) return false
        for (i in 0 until n) for (j in i + 2 until n) {
            if (i == 0 && j == n - 1) continue
            if (RoomSolver.segmentsIntersect(p[i], p[(i + 1) % n], p[j], p[(j + 1) % n])) return true
        }
        return false
    }
}

fun PlanDocument.replaceRoom(r: Room): PlanDocument = copy(rooms = rooms.map { if (it.id == r.id) r else it })

/** Убрать стены/проёмы/размеры, потерявшие опору, и пустые помещения. */
fun PlanDocument.pruneOrphans(): PlanDocument {
    val vIds = vertices.map { it.id }.toSet()
    val roomsOk = rooms.filter { r -> r.vertexIds.isNotEmpty() && r.vertexIds.all { it in vIds } }
    val inRoom = roomsOk.flatMap { it.vertexIds }.toSet()
    val ws = walls.filter { it.startId in inRoom && it.endId in inRoom }
    val wIds = ws.map { it.id }.toSet()
    return copy(
        rooms = roomsOk,
        vertices = vertices.filter { it.id in inRoom },
        walls = ws,
        openings = openings.filter { it.wallId in wIds },
        dimensions = dimensions.filter { d ->
            d.aId in inRoom && d.bId in inRoom && roomsOk.any { r -> d.aId in r.vertexIds && d.bId in r.vertexIds }
        },
    )
}
