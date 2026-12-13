package ru.obmer.geometry

import ru.obmer.geometry.model.Opening
import ru.obmer.geometry.model.OpeningType
import ru.obmer.geometry.model.PlanDocument

object OpeningGeometry {
    const val DEFAULT_DOOR_WIDTH = 900.0
    const val DEFAULT_WINDOW_WIDTH = 1200.0

    /** Ширина проёма для построения (если не измерена — типовая). */
    fun widthOf(o: Opening): Double = o.width?.valueMm ?: when (o.type) {
        OpeningType.DOOR -> DEFAULT_DOOR_WIDTH
        else -> DEFAULT_WINDOW_WIDTH
    }

    /**
     * Положение проёма вдоль стены от её начала (startId): [s, e] в мм.
     * Если отступ не измерен — проём по центру стены.
     */
    fun span(doc: PlanDocument, o: Opening): Pair<Double, Double> {
        val wall = doc.wall(o.wallId) ?: return 0.0 to 0.0
        val len = doc.wallLength(wall)
        val w = widthOf(o)
        val off = o.offset?.valueMm ?: ((len - w) / 2).coerceAtLeast(0.0)
        return if (o.fromEnd) (len - off - w) to (len - off) else off to (off + w)
    }

    /** Точки краёв проёма на внутренней грани стены. */
    fun points(doc: PlanDocument, o: Opening): Pair<Vec2, Vec2>? {
        val wall = doc.wall(o.wallId) ?: return null
        val a = doc.pos(wall.startId); val b = doc.pos(wall.endId)
        val len = a.distanceTo(b)
        if (len < 1e-6) return null
        val u = (b - a) / len
        val (s, e) = span(doc, o)
        return (a + u * s) to (a + u * e)
    }

    /** Отступ от другого угла (контроль: отступ + ширина + отступ2 = длина стены). */
    fun otherOffset(doc: PlanDocument, o: Opening): Double {
        val wall = doc.wall(o.wallId) ?: return 0.0
        return doc.wallLength(wall) - (o.offset?.valueMm ?: 0.0) - widthOf(o)
    }

    /** Проверка: проём помещается в стену (с допуском на неточность эскиза). null — всё хорошо. */
    fun validate(doc: PlanDocument, o: Opening): String? {
        val wall = doc.wall(o.wallId) ?: return "Стена не найдена"
        val w = o.width?.valueMm
        if (w != null && w <= 0) return "Ширина проёма должна быть больше нуля"
        if ((o.offset?.valueMm ?: 0.0) < 0) return "Отступ не может быть отрицательным"
        if ((o.height?.valueMm ?: 1.0) <= 0) return "Высота проёма должна быть больше нуля"
        if ((o.sill?.valueMm ?: 0.0) < 0) return "Высота подоконника не может быть отрицательной"
        // длину проверяем только если стена измерена: в эскизе «не в масштабе» проём может не влезать
        val wl = wall.length?.valueMm
        if (wl != null && (o.offset?.valueMm ?: 0.0) + widthOf(o) > wl + Tolerance.forLength(wl)) {
            return "Проём не помещается в стену длиной ${wl.toLong()} мм"
        }
        return null
    }
}

private object Tolerance {
    fun forLength(l: Double) = ru.obmer.geometry.solver.Tolerance.forLength(l)
}
