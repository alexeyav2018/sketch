package ru.obmer.geometry

import ru.obmer.geometry.model.PlanDocument

/** Что находится под пальцем. */
sealed interface Hit {
    data class VertexHit(val id: String) : Hit
    data class WallHit(val id: String, val t: Double) : Hit
    data class OpeningHit(val id: String) : Hit
    data class DimensionHit(val id: String) : Hit
    data class NoteHit(val id: String) : Hit
    data class RoomHit(val id: String) : Hit
}

object HitTester {
    /** Точка внутри многоугольника (чётно-нечётное правило). */
    fun pointInPolygon(p: Vec2, poly: List<Vec2>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.y > p.y) != (b.y > p.y) && p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x) inside = !inside
            j = i
        }
        return inside
    }

    fun vertex(doc: PlanDocument, p: Vec2, tol: Double): Hit.VertexHit? =
        doc.vertices.map { it to it.pos.distanceTo(p) }.filter { it.second <= tol }.minByOrNull { it.second }
            ?.let { Hit.VertexHit(it.first.id) }

    fun wall(doc: PlanDocument, p: Vec2, tol: Double): Hit.WallHit? {
        var best: Hit.WallHit? = null
        var bd = Double.MAX_VALUE
        for (w in doc.walls) {
            val a = doc.vertex(w.startId)?.pos ?: continue
            val b = doc.vertex(w.endId)?.pos ?: continue
            val (d, t) = distanceToSegment(p, a, b)
            if (d <= tol && d < bd) { bd = d; best = Hit.WallHit(w.id, t) }
        }
        return best
    }

    fun opening(doc: PlanDocument, p: Vec2, tol: Double): Hit.OpeningHit? {
        var best: Hit.OpeningHit? = null
        var bd = Double.MAX_VALUE
        for (o in doc.openings) {
            val (a, b) = OpeningGeometry.points(doc, o) ?: continue
            val (d, _) = distanceToSegment(p, a, b)
            if (d <= tol && d < bd) { bd = d; best = Hit.OpeningHit(o.id) }
        }
        return best
    }

    fun dimension(doc: PlanDocument, p: Vec2, tol: Double): Hit.DimensionHit? {
        var best: Hit.DimensionHit? = null
        var bd = Double.MAX_VALUE
        for (dim in doc.dimensions) {
            val a = doc.vertex(dim.aId)?.pos ?: continue
            val b = doc.vertex(dim.bId)?.pos ?: continue
            val (d, t) = distanceToSegment(p, a, b)
            // концы диагонали совпадают с углами — их оставляем вершинам
            if (d <= tol && t in 0.1..0.9 && d < bd) { bd = d; best = Hit.DimensionHit(dim.id) }
        }
        return best
    }

    fun note(doc: PlanDocument, p: Vec2, tol: Double): Hit.NoteHit? =
        doc.notes.map { it to it.pos.distanceTo(p) }.filter { it.second <= tol * 1.5 }.minByOrNull { it.second }
            ?.let { Hit.NoteHit(it.first.id) }

    fun room(doc: PlanDocument, p: Vec2): Hit.RoomHit? =
        doc.rooms.filter { it.closed }.lastOrNull { pointInPolygon(p, doc.roomPolygon(it)) }?.let { Hit.RoomHit(it.id) }

    /** Выбор объекта в режиме правки: точка → проём → заметка → стена → размер → помещение. */
    fun pick(doc: PlanDocument, p: Vec2, tol: Double): Hit? =
        vertex(doc, p, tol) ?: opening(doc, p, tol * 0.8) ?: note(doc, p, tol) ?: wall(doc, p, tol)
            ?: dimension(doc, p, tol) ?: room(doc, p)
}
