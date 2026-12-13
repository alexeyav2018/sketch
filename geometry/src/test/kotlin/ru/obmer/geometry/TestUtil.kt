package ru.obmer.geometry

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import ru.obmer.geometry.model.Measurement
import ru.obmer.geometry.model.MeasurementOrigin
import ru.obmer.geometry.model.PlanDocument

fun mm(v: Double) = Measurement(v, MeasurementOrigin.manual(0))

fun OpResult.ok(): OpResult.Ok = when (this) {
    is OpResult.Ok -> this
    is OpResult.Fail -> { fail("Ожидался успех, а получено: $message"); throw IllegalStateException() }
}

/** Нарисовать контур по точкам (мм) и замкнуть. Возвращает документ и id помещения. */
fun drawRoom(ops: PlanOps, pts: List<Vec2>, doc0: PlanDocument = PlanDocument(), close: Boolean = true): Pair<PlanDocument, String> {
    val s = ops.startRoom(doc0, pts[0])
    var doc = s.doc
    val rid = s.createdId!!
    for (p in pts.drop(1)) doc = ops.appendPoint(doc, rid, p).ok().doc
    if (close) doc = ops.closeRoom(doc, rid).ok().doc
    return doc to rid
}

fun assertLen(doc: PlanDocument, wallLen: Double, expected: Double, tol: Double = 0.05) =
    assertEquals(expected, wallLen, tol)

/** Стены помещения по порядку: длины по текущей геометрии. */
fun PlanDocument.roomLengths(roomId: String): List<Double> = roomWalls(room(roomId)!!).map { wallLength(it) }
