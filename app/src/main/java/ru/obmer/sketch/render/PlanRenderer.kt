package ru.obmer.sketch.render

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import ru.obmer.geometry.OpeningGeometry
import ru.obmer.geometry.Vec2
import ru.obmer.geometry.model.Opening
import ru.obmer.geometry.model.OpeningType
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.model.Room
import ru.obmer.geometry.solver.RoomAnalysis
import ru.obmer.geometry.solver.RoomReport
import ru.obmer.geometry.signedArea
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToLong

/** Цвета и размеры чертежа (px). Один стиль для экрана, PDF и PNG. */
data class PlanStyle(
    val background: Int,
    val wallFill: Int,
    val wallStroke: Int,
    val text: Int,
    val estimateText: Int,
    val plateFill: Int,
    val plateText: Int,
    val conflict: Int,
    val accent: Int,
    val accentText: Int,
    val selection: Int,
    val grid: Int,
    val roomFill: Int,
    val dimension: Int,
    val noteFill: Int,
    val density: Float,
    /** Размер текста подписей размеров, px. */
    val textPx: Float,
    val drawGrid: Boolean = true,
    val drawVertices: Boolean = true,
) {
    fun dp(v: Float) = v * density

    companion object {
        fun sun(density: Float, fontScale: Float = 1f) = PlanStyle(
            background = 0xFFFFFFFF.toInt(), wallFill = 0xFF3A3F47.toInt(), wallStroke = 0xFF000000.toInt(),
            text = 0xFF000000.toInt(), estimateText = 0xFF3C4450.toInt(), plateFill = 0xFF1F3A5F.toInt(),
            plateText = 0xFFFFFFFF.toInt(), conflict = 0xFFC62828.toInt(), accent = 0xFFFFB300.toInt(),
            accentText = 0xFF000000.toInt(), selection = 0xFF0067D6.toInt(), grid = 0x1F1F3A5F,
            roomFill = 0x0F1F3A5F, dimension = 0xFF5E35B1.toInt(), noteFill = 0xFFFFF3C4.toInt(),
            density = density, textPx = 15f * density * fontScale,
        )

        fun basement(density: Float, fontScale: Float = 1f) = PlanStyle(
            background = 0xFF121212.toInt(), wallFill = 0xFFA9AFB8.toInt(), wallStroke = 0xFFD8DADD.toInt(),
            text = 0xFFE3E5E8.toInt(), estimateText = 0xFFB9BDC3.toInt(), plateFill = 0xFF9EC2F0.toInt(),
            plateText = 0xFF0A1A2E.toInt(), conflict = 0xFFFF8A80.toInt(), accent = 0xFFFFB300.toInt(),
            accentText = 0xFF000000.toInt(), selection = 0xFF64B5F6.toInt(), grid = 0x22FFFFFF,
            roomFill = 0x149EC2F0, dimension = 0xFFB39DDB.toInt(), noteFill = 0xFF4A3F1A.toInt(),
            density = density, textPx = 15f * density * fontScale,
        )

        /** Для печати: чёрно-белый чертёж, размеры в пунктах страницы PDF (72 dpi). */
        fun paper(textPt: Float = 7.5f) = sun(density = 0.5f).copy(
            plateFill = 0xFFFFFFFF.toInt(), plateText = 0xFF000000.toInt(),
            roomFill = 0x00000000, grid = 0, textPx = textPt, drawGrid = false, drawVertices = false,
            wallFill = 0xFF555A60.toInt(),
        )
    }
}

/** Что подсвечено/выделено на чертеже. */
data class Highlight(
    val selectedVertexId: String? = null,
    val selectedWallId: String? = null,
    val selectedRoomId: String? = null,
    val selectedOpeningId: String? = null,
    val selectedDimensionId: String? = null,
    val selectedNoteId: String? = null,
    /** Стена, для которой сейчас вводится размер (крупная подсветка). */
    val currentWallId: String? = null,
    /** Начатая цепочка (рисование) — первая вершина показывается как цель замыкания. */
    val drawingRoomId: String? = null,
    /** Первая точка диагонали в режиме «Размеры». */
    val pendingVertexId: String? = null,
    /** Приглушить всё, кроме текущей стены. */
    val dimOthers: Boolean = false,
)

object PlanRenderer {

    /** Границы чертежа в мм: minX, minY, maxX, maxY (null — пусто). */
    fun bounds(doc: PlanDocument): DoubleArray? {
        val pts = doc.vertices.map { it.pos } + doc.notes.map { it.pos }
        if (pts.isEmpty()) return null
        val t = doc.walls.maxOfOrNull { it.thicknessMm } ?: 0.0
        return doubleArrayOf(pts.minOf { it.x } - t, pts.minOf { it.y } - t, pts.maxOf { it.x } + t, pts.maxOf { it.y } + t)
    }

    fun formatMm(v: Double): String = v.roundToLong().toString()

    fun draw(
        canvas: Canvas,
        doc: PlanDocument,
        vt: ViewTransform,
        style: PlanStyle,
        hl: Highlight = Highlight(),
        reports: Map<String, RoomReport> = doc.rooms.associate { it.id to RoomAnalysis.analyze(doc, it) },
        width: Float = canvas.width.toFloat(),
        height: Float = canvas.height.toFloat(),
    ) {
        val p = Paints(style)
        if (style.drawGrid) drawGrid(canvas, vt, style, p, width, height)
        // заливка помещений
        for (room in doc.rooms) {
            if (!room.closed || room.vertexIds.size < 3) continue
            val path = polyPath(doc.roomPolygon(room), vt, true)
            p.fill.color = if (room.id == hl.selectedRoomId) withAlpha(style.selection, 0x30) else style.roomFill
            if (p.fill.color != 0) canvas.drawPath(path, p.fill)
        }
        for (room in doc.rooms) drawWalls(canvas, doc, room, vt, style, p, hl, reports[room.id])
        for (o in doc.openings) drawOpening(canvas, doc, o, vt, style, p, o.id == hl.selectedOpeningId)
        // диагонали
        for (d in doc.dimensions) {
            val a = doc.vertex(d.aId)?.pos ?: continue
            val b = doc.vertex(d.bId)?.pos ?: continue
            val sa = vt.toScreen(a); val sb = vt.toScreen(b)
            p.dim.color = if (d.id == hl.selectedDimensionId) style.selection else style.dimension
            p.dim.strokeWidth = style.dp(if (d.id == hl.selectedDimensionId) 3f else 1.5f)
            canvas.drawLine(sa.x.toFloat(), sa.y.toFloat(), sb.x.toFloat(), sb.y.toFloat(), p.dim)
            val report = doc.roomOfVertex(d.aId)?.let { reports[it.id] }
            val res = report?.residuals?.firstOrNull { it.key == "dim:${d.id}" }
            val kind = when {
                d.value == null -> LabelKind.ESTIMATE
                res != null && res.exceeds -> LabelKind.CONFLICT
                else -> LabelKind.MEASURED
            }
            val text = d.value?.let { formatMm(it.valueMm) } ?: formatMm(a.distanceTo(b))
            // подпись не в середине, чтобы не наезжать на подпись помещения в центре
            val mid = sa + (sb - sa) * 0.32
            drawLabel(canvas, text, mid, (sb - sa).let { atan2(it.y, it.x) }, kind, style, p, emphasize = d.id == hl.selectedDimensionId)
        }
        // подписи помещений
        for (room in doc.rooms) {
            if (!room.closed || room.vertexIds.size < 3) continue
            drawRoomLabel(canvas, doc, room, reports[room.id], vt, style, p)
        }
        // заметки
        for (n in doc.notes) drawNote(canvas, n.text, vt.toScreen(n.pos), style, p, n.id == hl.selectedNoteId)
        // вершины
        if (style.drawVertices) {
            for (v in doc.vertices) {
                val s = vt.toScreen(v.pos)
                val selected = v.id == hl.selectedVertexId || v.id == hl.pendingVertexId
                p.fill.color = if (selected) style.selection else style.wallStroke
                canvas.drawCircle(s.x.toFloat(), s.y.toFloat(), style.dp(if (selected) 7f else 3.5f), p.fill)
                if (selected) {
                    p.stroke.color = style.selection; p.stroke.strokeWidth = style.dp(2f)
                    canvas.drawCircle(s.x.toFloat(), s.y.toFloat(), style.dp(16f), p.stroke)
                }
            }
            hl.drawingRoomId?.let { rid ->
                val room = doc.room(rid) ?: return@let
                if (room.closed || room.vertexIds.size < 3) return@let
                val s = vt.toScreen(doc.pos(room.vertexIds.first()))
                p.stroke.color = style.accent; p.stroke.strokeWidth = style.dp(3f)
                canvas.drawCircle(s.x.toFloat(), s.y.toFloat(), style.dp(14f), p.stroke)
            }
        }
    }

    private fun drawGrid(canvas: Canvas, vt: ViewTransform, style: PlanStyle, p: Paints, w: Float, h: Float) {
        // шаг сетки: 1 м, при крупном масштабе — 100 мм
        val step = if (vt.scale * 100 > style.dp(14f)) 100.0 else if (vt.scale * 1000 > style.dp(14f)) 1000.0 else 10000.0
        val tl = vt.toWorld(0f, 0f); val br = vt.toWorld(w, h)
        p.grid.color = style.grid
        var x = floor(tl.x / step) * step
        var guard = 0
        while (x <= br.x && guard++ < 400) {
            val sx = vt.toScreenX(x); canvas.drawLine(sx, 0f, sx, h, p.grid); x += step
        }
        var y = floor(br.y / step) * step
        guard = 0
        while (y <= tl.y && guard++ < 400) {
            val sy = vt.toScreenY(y); canvas.drawLine(0f, sy, w, sy, p.grid); y += step
        }
    }

    private fun polyPath(pts: List<Vec2>, vt: ViewTransform, close: Boolean): Path {
        val path = Path()
        pts.forEachIndexed { i, w ->
            val s = vt.toScreen(w)
            if (i == 0) path.moveTo(s.x.toFloat(), s.y.toFloat()) else path.lineTo(s.x.toFloat(), s.y.toFloat())
        }
        if (close) path.close()
        return path
    }

    /** Внешний контур стен: смещение внутреннего контура наружу на толщину с подрезкой углов. */
    internal fun outerOffset(inner: List<Vec2>, thick: List<Double>, closed: Boolean, outwardSign: Double): List<Vec2> {
        val n = inner.size
        val segs = if (closed) n else n - 1
        fun normal(i: Int): Vec2 {
            val d = (inner[(i + 1) % n] - inner[i]).normalized()
            // справа от направления обхода (для обхода против часовой — наружу)
            return Vec2(d.y, -d.x) * outwardSign
        }
        val out = ArrayList<Vec2>(n)
        for (i in 0 until n) {
            val prev = if (closed) (i - 1 + segs) % segs else i - 1
            val next = if (i < segs) i else -1
            val pts = when {
                prev < 0 && next >= 0 -> inner[i] + normal(next) * thick[next]
                next < 0 && prev >= 0 -> inner[i] + normal(prev) * thick[prev]
                prev >= 0 && next >= 0 -> {
                    val n1 = normal(prev); val n2 = normal(next)
                    val a1 = inner[i] + n1 * thick[prev]
                    val a2 = inner[i] + n2 * thick[next]
                    val d1 = inner[i] - inner[(i - 1 + n) % n]
                    val d2 = inner[(i + 1) % n] - inner[i]
                    val den = d1 cross d2
                    if (abs(den) < 1e-9 * d1.length * d2.length) a2
                    else {
                        val t = ((a2 - a1) cross d2) / den
                        val q = a1 + d1 * t
                        // острый угол: вместо далёкого «шипа» — точка на биссектрисе, ограниченная по длине
                        val lim = 4 * max(thick[prev], thick[next])
                        if (q.distanceTo(inner[i]) > lim) {
                            val bis = (n1 + n2).let { if (it.length < 1e-9) n2 else it.normalized() }
                            inner[i] + bis * lim
                        } else q
                    }
                }
                else -> inner[i]
            }
            out += pts
        }
        return out
    }

    private fun drawWalls(
        canvas: Canvas, doc: PlanDocument, room: Room, vt: ViewTransform, style: PlanStyle, p: Paints, hl: Highlight,
        report: RoomReport?,
    ) {
        val ids = room.vertexIds
        if (ids.size < 2) return
        val inner = doc.roomPolygon(room)
        val n = inner.size
        val segs = if (room.closed) n else n - 1
        // стена каждого отрезка контура (null — если в данных её нет: рисуем по толщине по умолчанию)
        val segWalls = (0 until segs).map { doc.wallBetween(ids[it], ids[(it + 1) % n]) }
        if (segWalls.all { it == null }) return
        val sign = if (room.closed && signedArea(inner) < 0) -1.0 else 1.0
        val thick = segWalls.map { it?.thicknessMm ?: doc.defaultWallThicknessMm }
        val outer = outerOffset(inner, thick, room.closed, sign)
        val dimmed = hl.dimOthers
        // тело стен: у замкнутого помещения — одна фигура (внешний контур минус внутренний), без швов
        if (room.closed && n >= 3) {
            val body = polyPath(outer, vt, true)
            body.addPath(polyPath(inner, vt, true))
            body.fillType = Path.FillType.EVEN_ODD
            p.fill.color = if (dimmed) withAlpha(style.wallFill, 0x55) else style.wallFill
            canvas.drawPath(body, p.fill)
        }
        for (i in 0 until segs) {
            val j = (i + 1) % n
            val quad = listOf(inner[i], inner[j], outer[j], outer[i])
            val path = polyPath(quad, vt, true)
            val w = segWalls[i] ?: continue
            val special = w.id == hl.currentWallId || w.id == hl.selectedWallId
            if (room.closed && n >= 3 && !special) continue
            p.fill.color = when {
                w.id == hl.currentWallId -> style.accent
                w.id == hl.selectedWallId -> style.selection
                dimmed -> withAlpha(style.wallFill, 0x55)
                else -> style.wallFill
            }
            canvas.drawPath(path, p.fill)
        }
        // внутренняя грань — чёткая линия
        p.stroke.color = style.wallStroke
        p.stroke.strokeWidth = style.dp(2f)
        canvas.drawPath(polyPath(inner, vt, room.closed), p.stroke)
        p.stroke.strokeWidth = style.dp(1f)
        canvas.drawPath(polyPath(outer, vt, room.closed), p.stroke)
        // текущая стена — крупная подсветка со стрелкой обхода
        segWalls.forEachIndexed { i, w ->
            if (w == null) return@forEachIndexed
            if (w.id == hl.currentWallId || w.id == hl.selectedWallId) {
                val a = vt.toScreen(inner[i]); val b = vt.toScreen(inner[(i + 1) % n])
                p.stroke.color = if (w.id == hl.currentWallId) style.accent else style.selection
                p.stroke.strokeWidth = style.dp(6f)
                canvas.drawLine(a.x.toFloat(), a.y.toFloat(), b.x.toFloat(), b.y.toFloat(), p.stroke)
                p.fill.color = p.stroke.color
                canvas.drawCircle(a.x.toFloat(), a.y.toFloat(), style.dp(6f), p.fill)
                canvas.drawCircle(b.x.toFloat(), b.y.toFloat(), style.dp(6f), p.fill)
                if (w.id == hl.currentWallId) drawArrow(canvas, a, b, style, p)
            }
        }
        // подписи длин
        segWalls.forEachIndexed { i, w ->
            if (w == null) return@forEachIndexed
            val a = inner[i]; val b = inner[(i + 1) % n]
            val sa = vt.toScreen(a); val sb = vt.toScreen(b)
            val len = a.distanceTo(b)
            val res = report?.residuals?.firstOrNull { it.key == "wall:${w.id}" }
            val kind = when {
                w.id == hl.currentWallId -> LabelKind.CURRENT
                w.length == null -> LabelKind.ESTIMATE
                res != null && res.exceeds -> LabelKind.CONFLICT
                else -> LabelKind.MEASURED
            }
            val text = w.length?.let { formatMm(it.valueMm) } ?: formatMm(len)
            // снаружи стены: за толщиной + отступ
            val d = (b - a).normalized()
            val outN = Vec2(d.y, -d.x) * sign
            val mid = (a + b) * 0.5 + outN * w.thicknessMm
            val sMid = vt.toScreen(mid)
            val sOut = Vec2(outN.x, -outN.y)
            val pos = sMid + sOut * (style.textPx * 0.9 + style.dp(4f))
            drawLabel(canvas, text, pos, atan2(sb.y - sa.y, sb.x - sa.x), kind, style, p, faded = dimmed && kind != LabelKind.CURRENT)
        }
    }

    private fun drawArrow(canvas: Canvas, a: Vec2, b: Vec2, style: PlanStyle, p: Paints) {
        val d = (b - a)
        if (d.length < style.dp(30f)) return
        val u = d.normalized()
        val tip = a + d * 0.5 + u * style.dp(10f).toDouble()
        val back = tip - u * style.dp(14f).toDouble()
        val nrm = u.perp() * style.dp(7f).toDouble()
        val path = Path()
        path.moveTo(tip.x.toFloat(), tip.y.toFloat())
        path.lineTo((back + nrm).x.toFloat(), (back + nrm).y.toFloat())
        path.lineTo((back - nrm).x.toFloat(), (back - nrm).y.toFloat())
        path.close()
        p.fill.color = style.wallStroke
        canvas.drawPath(path, p.fill)
    }

    enum class LabelKind { ESTIMATE, MEASURED, CONFLICT, CURRENT }

    /**
     * Подпись размера. Оценка (нарисовано) — «≈3000» в пунктирной рамке; введено — сплошная плашка;
     * конфликт — красная плашка со знаком «!»; текущая — акцентная плашка.
     */
    fun drawLabel(
        canvas: Canvas, text: String, center: Vec2, angle: Double, kind: LabelKind, style: PlanStyle, p: Paints,
        emphasize: Boolean = false, faded: Boolean = false,
    ) {
        var a = angle
        if (a > PI / 2) a -= PI
        if (a < -PI / 2) a += PI
        val label = when (kind) {
            LabelKind.ESTIMATE -> "≈$text"
            LabelKind.CONFLICT -> "$text !"
            else -> text
        }
        p.text.textSize = style.textPx * if (emphasize) 1.15f else 1f
        p.text.typeface = if (kind == LabelKind.ESTIMATE) Typeface.DEFAULT else Typeface.DEFAULT_BOLD
        val tw = p.text.measureText(label)
        val padH = style.textPx * 0.35f
        val padV = style.textPx * 0.22f
        val rect = RectF(-tw / 2 - padH, -style.textPx * 0.62f - padV, tw / 2 + padH, style.textPx * 0.38f + padV)
        canvas.save()
        canvas.translate(center.x.toFloat(), center.y.toFloat())
        canvas.rotate(Math.toDegrees(a).toFloat())
        val r = style.textPx * 0.3f
        val alphaMul = if (faded) 0x66 else 0xFF
        when (kind) {
            LabelKind.ESTIMATE -> {
                p.fill.color = withAlpha(style.background, 0xE6 * alphaMul / 0xFF)
                canvas.drawRoundRect(rect, r, r, p.fill)
                p.dash.color = withAlpha(style.estimateText, alphaMul)
                p.dash.strokeWidth = max(1f, style.dp(1.2f))
                canvas.drawRoundRect(rect, r, r, p.dash)
                p.text.color = withAlpha(style.estimateText, alphaMul)
            }
            LabelKind.MEASURED -> {
                p.fill.color = withAlpha(style.plateFill, alphaMul)
                canvas.drawRoundRect(rect, r, r, p.fill)
                if (style.plateFill == style.background || style.plateFill == 0xFFFFFFFF.toInt()) {
                    p.stroke.color = style.text; p.stroke.strokeWidth = max(0.6f, style.dp(1f))
                    canvas.drawRoundRect(rect, r, r, p.stroke)
                }
                p.text.color = withAlpha(style.plateText, alphaMul)
            }
            LabelKind.CONFLICT -> {
                p.fill.color = style.conflict
                canvas.drawRoundRect(rect, r, r, p.fill)
                p.text.color = 0xFFFFFFFF.toInt()
            }
            LabelKind.CURRENT -> {
                p.fill.color = style.accent
                canvas.drawRoundRect(rect, r, r, p.fill)
                p.text.color = style.accentText
            }
        }
        canvas.drawText(label, -tw / 2, 0f, p.text)
        canvas.restore()
    }

    private fun drawOpening(canvas: Canvas, doc: PlanDocument, o: Opening, vt: ViewTransform, style: PlanStyle, p: Paints, selected: Boolean) {
        val wall = doc.wall(o.wallId) ?: return
        val room = doc.roomOfWall(wall.id) ?: return
        val (a, b) = OpeningGeometry.points(doc, o) ?: return
        val poly = doc.roomPolygon(room)
        val sign = if (room.closed && signedArea(poly) < 0) -1.0 else 1.0
        val dir = (doc.pos(wall.endId) - doc.pos(wall.startId)).normalized()
        val outN = Vec2(dir.y, -dir.x) * sign
        val t = wall.thicknessMm
        val quad = listOf(a, b, b + outN * t, a + outN * t)
        // вырез в стене
        p.fill.color = style.background
        canvas.drawPath(polyPath(quad, vt, true), p.fill)
        p.stroke.color = if (selected) style.selection else style.wallStroke
        p.stroke.strokeWidth = style.dp(if (selected) 3f else 1.5f)
        fun line(u: Vec2, v: Vec2) {
            val su = vt.toScreen(u); val sv = vt.toScreen(v)
            canvas.drawLine(su.x.toFloat(), su.y.toFloat(), sv.x.toFloat(), sv.y.toFloat(), p.stroke)
        }
        // откосы
        line(a, a + outN * t); line(b, b + outN * t)
        val w = a.distanceTo(b)
        when (o.type) {
            OpeningType.WINDOW -> {
                line(a, b); line(a + outN * t, b + outN * t); line(a + outN * (t / 2), b + outN * (t / 2))
            }
            OpeningType.DOOR -> {
                // полотно — от петли внутрь (или наружу) помещения, дуга открывания
                val hingeAtB = o.hingeAtFar != o.fromEnd
                val hinge = if (hingeAtB) b else a
                val free = if (hingeAtB) a else b
                val inward = if (o.swingInside) -outN else outN
                val base = if (o.swingInside) Vec2.ZERO else outN * t
                val h = hinge + base
                val leafEnd = h + inward * w
                line(h, leafEnd)
                val sh = vt.toScreen(h)
                val r = (w * vt.scale)
                val startAng = Math.toDegrees(atan2(vt.toScreen(leafEnd).y - sh.y, vt.toScreen(leafEnd).x - sh.x))
                val endAng = Math.toDegrees(atan2(vt.toScreen(free + base).y - sh.y, vt.toScreen(free + base).x - sh.x))
                var sweep = endAng - startAng
                while (sweep > 180) sweep -= 360
                while (sweep < -180) sweep += 360
                p.thin.color = p.stroke.color
                p.thin.strokeWidth = style.dp(1f)
                canvas.drawArc(RectF((sh.x - r).toFloat(), (sh.y - r).toFloat(), (sh.x + r).toFloat(), (sh.y + r).toFloat()),
                    startAng.toFloat(), sweep.toFloat(), false, p.thin)
            }
            OpeningType.OPENING -> {
                p.thin.color = p.stroke.color; p.thin.strokeWidth = style.dp(1f)
                val s1 = vt.toScreen(a); val s2 = vt.toScreen(b + outN * t)
                canvas.drawLine(s1.x.toFloat(), s1.y.toFloat(), s2.x.toFloat(), s2.y.toFloat(), p.thin)
            }
        }
        // подпись проёма — внутри помещения
        val mid = (a + b) * 0.5 - outN * (if (o.type == OpeningType.DOOR && o.swingInside) w * 0.5 else 0.0)
        val sMid = vt.toScreen(mid) + Vec2(-outN.x, outN.y) * (style.textPx * 1.4).toDouble()
        val txt = openingLabel(o)
        val sa = vt.toScreen(a); val sb = vt.toScreen(b)
        drawSmallText(canvas, txt, sMid, atan2(sb.y - sa.y, sb.x - sa.x), style, p, if (selected) style.selection else style.text)
    }

    fun openingLabel(o: Opening): String {
        val prefix = when (o.type) { OpeningType.DOOR -> "Д"; OpeningType.WINDOW -> "О"; OpeningType.OPENING -> "П" }
        val w = o.width?.let { formatMm(it.valueMm) } ?: "≈" + formatMm(OpeningGeometry.widthOf(o))
        val h = o.height?.let { "×" + formatMm(it.valueMm) } ?: ""
        val sill = if (o.type == OpeningType.WINDOW) o.sill?.let { " пд" + formatMm(it.valueMm) } ?: "" else ""
        val off = o.offset?.let { " ↤" + formatMm(it.valueMm) } ?: ""
        return "$prefix $w$h$sill$off"
    }

    private fun drawSmallText(canvas: Canvas, text: String, center: Vec2, angle: Double, style: PlanStyle, p: Paints, color: Int) {
        var a = angle
        if (a > PI / 2) a -= PI
        if (a < -PI / 2) a += PI
        p.text.textSize = style.textPx * 0.85f
        p.text.typeface = Typeface.DEFAULT
        val tw = p.text.measureText(text)
        canvas.save()
        canvas.translate(center.x.toFloat(), center.y.toFloat())
        canvas.rotate(Math.toDegrees(a).toFloat())
        p.fill.color = withAlpha(style.background, 0xD0)
        canvas.drawRect(-tw / 2 - 2, -p.text.textSize * 0.8f, tw / 2 + 2, p.text.textSize * 0.3f, p.fill)
        p.text.color = color
        canvas.drawText(text, -tw / 2, 0f, p.text)
        canvas.restore()
    }

    private fun drawRoomLabel(canvas: Canvas, doc: PlanDocument, room: Room, report: RoomReport?, vt: ViewTransform, style: PlanStyle, p: Paints) {
        val poly = doc.roomPolygon(room)
        val c = labelPoint(poly)
        val s = vt.toScreen(c)
        val lines = ArrayList<String>()
        if (room.name.isNotBlank()) lines += room.name
        report?.let { lines += "S = " + String.format(java.util.Locale.ROOT, "%.2f", it.areaM2).replace('.', ',') + " м²" }
        room.height?.let { lines += "h = " + formatMm(it.valueMm) }
        p.text.textSize = style.textPx
        var y = (s.y - (lines.size - 1) * style.textPx * 0.6).toFloat()
        lines.forEachIndexed { i, line ->
            p.text.typeface = if (i == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            p.text.color = style.text
            val tw = p.text.measureText(line)
            canvas.drawText(line, s.x.toFloat() - tw / 2, y, p.text)
            y += style.textPx * 1.25f
        }
    }

    /** Точка для подписи помещения: центроид, если он внутри, иначе центр самой «толстой» горизонтали. */
    fun labelPoint(poly: List<Vec2>): Vec2 {
        val area = signedArea(poly)
        var cx = 0.0; var cy = 0.0
        if (abs(area) > 1e-6) {
            for (i in poly.indices) {
                val a = poly[i]; val b = poly[(i + 1) % poly.size]
                val f = a cross b
                cx += (a.x + b.x) * f; cy += (a.y + b.y) * f
            }
            cx /= 6 * area; cy /= 6 * area
        }
        val c = Vec2(cx, cy)
        if (ru.obmer.geometry.HitTester.pointInPolygon(c, poly)) return c
        // запасной вариант: середина самого длинного горизонтального сечения на нескольких уровнях
        val minY = poly.minOf { it.y }; val maxY = poly.maxOf { it.y }
        var best = poly[0]; var bestW = -1.0
        for (k in 1..9) {
            val y = minY + (maxY - minY) * k / 10
            val xs = ArrayList<Double>()
            for (i in poly.indices) {
                val a = poly[i]; val b = poly[(i + 1) % poly.size]
                if ((a.y > y) != (b.y > y)) xs += a.x + (y - a.y) * (b.x - a.x) / (b.y - a.y)
            }
            xs.sort()
            var j = 0
            while (j + 1 < xs.size) {
                val w = xs[j + 1] - xs[j]
                if (w > bestW) { bestW = w; best = Vec2((xs[j] + xs[j + 1]) / 2, y) }
                j += 2
            }
        }
        return best
    }

    private fun drawNote(canvas: Canvas, text: String, s: Vec2, style: PlanStyle, p: Paints, selected: Boolean) {
        p.text.textSize = style.textPx * 0.95f
        p.text.typeface = Typeface.DEFAULT
        val lines = text.split('\n').take(4).map { if (it.length > 40) it.take(39) + "…" else it }
        val tw = lines.maxOf { p.text.measureText(it) }
        val lh = p.text.textSize * 1.2f
        val pad = style.dp(5f)
        val x = s.x.toFloat() + style.dp(8f)
        val y = s.y.toFloat() - lh * lines.size - pad
        val rect = RectF(x, y, x + tw + 2 * pad, y + lh * lines.size + pad * 1.3f)
        p.fill.color = style.noteFill
        canvas.drawRoundRect(rect, pad, pad, p.fill)
        p.stroke.color = if (selected) style.selection else style.estimateText
        p.stroke.strokeWidth = style.dp(if (selected) 2.5f else 1f)
        canvas.drawRoundRect(rect, pad, pad, p.stroke)
        p.text.color = style.text
        lines.forEachIndexed { i, l -> canvas.drawText(l, x + pad, y + pad * 0.5f + lh * (i + 1) - lh * 0.2f, p.text) }
        // маркер точки
        p.fill.color = style.secondaryMarker()
        canvas.drawCircle(s.x.toFloat(), s.y.toFloat(), style.dp(4f), p.fill)
        canvas.drawLine(s.x.toFloat(), s.y.toFloat(), x, y + rect.height(), p.stroke)
    }

    private fun PlanStyle.secondaryMarker() = 0xFFE65100.toInt()

    fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    class Paints(style: PlanStyle) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.FILL }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE; strokeJoin = Paint.Join.MITER }
        val thin = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE }
        val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(style.dp(4f), style.dp(3f)), 0f)
        }
        val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(style.dp(8f), style.dp(5f)), 0f)
        }
        val grid = Paint().apply { this.style = Paint.Style.STROKE; strokeWidth = 1f }
        val text = Paint(Paint.ANTI_ALIAS_FLAG)
    }
}
