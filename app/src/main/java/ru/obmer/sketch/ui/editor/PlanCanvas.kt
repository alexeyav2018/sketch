package ru.obmer.sketch.ui.editor

import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import ru.obmer.geometry.SnapKind
import ru.obmer.geometry.Vec2
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.solver.RoomReport
import ru.obmer.sketch.editor.DrawCursor
import ru.obmer.sketch.render.Highlight
import ru.obmer.sketch.render.PlanRenderer
import ru.obmer.sketch.render.PlanStyle
import ru.obmer.sketch.render.ViewTransform
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToLong

/** Обработчики жестов холста (координаты — мировые, мм; допуск — мм). */
interface CanvasActions {
    fun onTap(p: Vec2, tolMm: Double)
    fun onCursor(p: Vec2?, tolMm: Double)
    fun onPlace(p: Vec2, tolMm: Double)
    fun canDrag(p: Vec2, tolMm: Double): Boolean
    /** Перетаскивать ли со смещённым курсором (точка) или прямо под пальцем (помещение, заметка). */
    fun dragUsesOffset(): Boolean
    fun onDragStart(p: Vec2)
    fun onDrag(p: Vec2, tolMm: Double)
    fun onDragEnd(p: Vec2, tolMm: Double)
    fun onDragCancel()
}

/** Режим касания одним пальцем. */
enum class TouchMode { DRAW, EDIT }

/**
 * Холст чертежа.
 * - Два пальца: масштаб и панорама (начатое ведение/перетаскивание отменяется).
 * - Режим рисования: тап (< 14 dp, < 250 мс) ставит точку в месте касания с увеличенным радиусом привязки;
 *   ведение показывает курсор, смещённый над пальцем (смещение нарастает с ходом пальца), и лупу;
 *   отпускание ставит точку под курсором.
 * - Режим правки: перетаскивается только выделенное; по пустому месту один палец — панорама.
 */
@Composable
fun PlanCanvas(
    doc: PlanDocument,
    vt: ViewTransform,
    onTransform: (ViewTransform) -> Unit,
    style: PlanStyle,
    highlight: Highlight,
    reports: Map<String, RoomReport>,
    mode: TouchMode,
    cursor: DrawCursor?,
    actions: CanvasActions,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val dens = density.density
    val haptic = LocalHapticFeedback.current
    val vtState = rememberUpdatedState(vt)
    val modeState = rememberUpdatedState(mode)
    val actionsState = rememberUpdatedState(actions)
    val onTransformState = rememberUpdatedState(onTransform)
    var fingerPos by remember { mutableStateOf<Offset?>(null) }
    var lastSnapKind by remember { mutableStateOf(SnapKind.NONE) }

    val slop = (14 * dens)
    val offsetMax = (72 * dens)
    val tapTol = (32 * dens)
    val dragTol = (22 * dens)
    val edge = (12 * dens)

    if (cursor != null && cursor.snap.kind != lastSnapKind) {
        if (cursor.snap.kind == SnapKind.VERTEX) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        lastSnapKind = cursor.snap.kind
    }

    Canvas(
        modifier = modifier.clipToBounds().pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val w = size.width.toFloat()
                // защита от касаний ладонью у боковых краёв
                if (down.position.x < edge || down.position.x > w - edge) return@awaitEachGesture
                val startTime = down.uptimeMillis
                val start = down.position
                var moved = false
                var multi = false
                var dragging = false
                var drawing = false
                var cursorRaw: Vec2? = null
                var lastDrag: Vec2? = null
                var dragOffset = false
                val a = actionsState.value
                val currentMode = modeState.value

                fun world(o: Offset) = vtState.value.toWorld(o.x, o.y)
                fun tolMm(px: Float) = vtState.value.pxToMm(px)
                fun cursorOffset(o: Offset): Offset {
                    val dist = hypot(o.x - start.x, o.y - start.y)
                    val k = min(1f, dist / (slop * 2.5f))
                    // у верхнего края смещение уменьшается, чтобы курсор не уходил за край
                    val off = min(offsetMax * k, o.y - (8 * dens))
                    return Offset(o.x, o.y - off.coerceAtLeast(0f))
                }

                if (currentMode == TouchMode.DRAW) {
                    drawing = true
                    fingerPos = start
                    cursorRaw = world(start)
                    a.onCursor(cursorRaw, tolMm(dragTol))
                } else if (a.canDrag(world(start), tolMm(tapTol))) {
                    dragging = true
                    dragOffset = a.dragUsesOffset()
                    a.onDragStart(world(start))
                }

                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size >= 2) {
                        // масштаб/панорама двумя пальцами
                        if (!multi) {
                            multi = true
                            if (drawing) { a.onCursor(null, 0.0); drawing = false; fingerPos = null }
                            if (dragging) { a.onDragCancel(); dragging = false }
                        }
                        val p1 = pressed[0]; val p2 = pressed[1]
                        val prevDist = (p1.previousPosition - p2.previousPosition).getDistance()
                        val curDist = (p1.position - p2.position).getDistance()
                        val prevC = (p1.previousPosition + p2.previousPosition) / 2f
                        val curC = (p1.position + p2.position) / 2f
                        var t = vtState.value.pan(curC.x - prevC.x, curC.y - prevC.y)
                        if (prevDist > 1f && curDist > 1f) t = t.zoom(curDist / prevDist, curC.x, curC.y)
                        onTransformState.value(t)
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                        continue
                    }
                    val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.first()
                    if (!change.pressed) {
                        // палец поднят
                        if (multi) break
                        val isTap = !moved && change.uptimeMillis - startTime < 400
                        when {
                            drawing -> {
                                fingerPos = null
                                if (isTap) a.onPlace(world(start), tolMm(tapTol))
                                else cursorRaw?.let { a.onPlace(it, tolMm(dragTol)) }
                            }
                            dragging -> {
                                val endP = lastDrag
                                if (moved && endP != null) a.onDragEnd(endP, tolMm(dragTol)) else { a.onDragCancel(); a.onTap(world(start), tolMm(tapTol)) }
                            }
                            isTap -> a.onTap(world(start), tolMm(tapTol))
                        }
                        break
                    }
                    if (!moved && (abs(change.position.x - start.x) > slop || abs(change.position.y - start.y) > slop)) moved = true
                    if (multi) continue
                    when {
                        drawing -> {
                            fingerPos = change.position
                            val c = if (moved) cursorOffset(change.position) else change.position
                            cursorRaw = world(c)
                            a.onCursor(cursorRaw, tolMm(dragTol))
                        }
                        dragging -> if (moved) {
                            // предпросмотр и фиксация — в одной и той же точке
                            val wp = world(if (dragOffset) cursorOffset(change.position) else change.position)
                            lastDrag = wp
                            a.onDrag(wp, tolMm(dragTol))
                        }
                        moved -> {
                            val d = change.position - change.previousPosition
                            onTransformState.value(vtState.value.pan(d.x, d.y))
                        }
                    }
                    change.consume()
                }
                if (drawing) { fingerPos = null; a.onCursor(null, 0.0) }
            }
        }
    ) {
        drawIntoCanvas { c ->
            val nc = c.nativeCanvas
            nc.drawColor(style.background)
            PlanRenderer.draw(nc, doc, vt, style, highlight, reports, size.width, size.height)
            if (cursor != null) {
                drawCursorOverlay(nc, doc, vt, style, cursor, fingerPos)
                drawLoupe(nc, doc, vt, style, highlight, reports, cursor, fingerPos, size.width, size.height)
            }
        }
    }
}

/** Резиновая линия от предыдущей точки, перекрестие, направляющие и подпись длины/угла. */
private fun drawCursorOverlay(c: android.graphics.Canvas, doc: PlanDocument, vt: ViewTransform, style: PlanStyle, cursor: DrawCursor, finger: Offset?) {
    val s = vt.toScreen(cursor.snap.pos)
    val sx = s.x.toFloat(); val sy = s.y.toFloat()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
    // направляющие выравнивания
    paint.color = style.selection; paint.strokeWidth = style.dp(1f)
    paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(style.dp(6f), style.dp(4f)), 0f)
    cursor.snap.alignX?.let { id -> doc.vertex(id)?.let { v -> val p = vt.toScreen(v.pos); c.drawLine(p.x.toFloat(), p.y.toFloat(), sx, sy, paint) } }
    cursor.snap.alignY?.let { id -> doc.vertex(id)?.let { v -> val p = vt.toScreen(v.pos); c.drawLine(p.x.toFloat(), p.y.toFloat(), sx, sy, paint) } }
    paint.pathEffect = null
    // резиновая линия
    val from = cursor.fromId?.let { doc.vertex(it)?.pos }
    if (from != null) {
        val f = vt.toScreen(from)
        paint.color = style.accent; paint.strokeWidth = style.dp(4f)
        c.drawLine(f.x.toFloat(), f.y.toFloat(), sx, sy, paint)
    }
    // перекрестие
    paint.color = if (cursor.snap.kind == SnapKind.NONE || cursor.snap.kind == SnapKind.GRID) style.wallStroke else style.selection
    paint.strokeWidth = style.dp(2f)
    val r = style.dp(18f)
    c.drawLine(sx - r, sy, sx + r, sy, paint)
    c.drawLine(sx, sy - r, sx, sy + r, paint)
    c.drawCircle(sx, sy, style.dp(if (cursor.snap.kind == SnapKind.VERTEX) 12f else 6f), paint)
    // связь пальца и курсора
    if (finger != null && hypot(finger.x - sx, finger.y - sy) > style.dp(20f)) {
        paint.strokeWidth = style.dp(1f); paint.color = PlanRenderer.withAlpha(style.wallStroke, 0x66)
        c.drawLine(finger.x, finger.y, sx, sy, paint)
    }
    // подпись длины и угла
    if (cursor.lengthMm != null) {
        val kind = when (cursor.snap.kind) {
            SnapKind.VERTEX -> "точка"
            SnapKind.ANGLE -> "${((cursor.angleDeg ?: 0.0) + 360).roundToLong() % 360}°"
            SnapKind.ALIGN -> "выровнено"
            SnapKind.GRID -> "сетка"
            SnapKind.NONE -> "${((cursor.angleDeg ?: 0.0) + 360).roundToLong() % 360}°"
        }
        val text = "≈${cursor.lengthMm.roundToLong()} · $kind"
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = style.textPx; color = style.accentText; typeface = android.graphics.Typeface.DEFAULT_BOLD }
        val tw = tp.measureText(text)
        val bx = sx + style.dp(22f); val by = sy - style.dp(30f)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.accent }
        c.drawRoundRect(bx - style.dp(6f), by - style.textPx, bx + tw + style.dp(6f), by + style.dp(6f), style.dp(6f), style.dp(6f), bg)
        c.drawText(text, bx, by, tp)
    }
}

/** Лупа ×3: сверху по центру; если палец рядом — перескакивает вниз. */
private fun drawLoupe(
    c: android.graphics.Canvas, doc: PlanDocument, vt: ViewTransform, style: PlanStyle, hl: Highlight,
    reports: Map<String, RoomReport>, cursor: DrawCursor, finger: Offset?, w: Float, h: Float,
) {
    if (finger == null) return
    val radius = style.dp(58f)
    var cx = w / 2; var cy = radius + style.dp(12f)
    val s = vt.toScreen(cursor.snap.pos)
    if (hypot(finger.x - cx, finger.y - cy) < style.dp(140f) || hypot(s.x.toFloat() - cx, s.y.toFloat() - cy) < radius * 1.3f) {
        cy = h - radius - style.dp(12f)
    }
    val zoom = 3f
    val lvt = ViewTransform(vt.scale * zoom, 0f, 0f).let { t ->
        val p = t.toScreen(cursor.snap.pos)
        t.copy(tx = (cx - p.x).toFloat(), ty = (cy - p.y).toFloat())
    }
    c.save()
    val clip = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
    c.clipPath(clip)
    c.drawColor(style.background)
    PlanRenderer.draw(c, doc, lvt, style.copy(drawGrid = true), hl, reports, w, h)
    drawCursorOverlay(c, doc, lvt, style, cursor.copy(lengthMm = null), null)
    c.restore()
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE; strokeWidth = style.dp(3f); color = style.wallStroke }
    c.drawCircle(cx, cy, radius, p)
}
