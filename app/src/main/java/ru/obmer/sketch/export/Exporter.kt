package ru.obmer.sketch.export

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import ru.obmer.geometry.OpeningGeometry
import ru.obmer.geometry.io.PlanJson
import ru.obmer.geometry.model.OpeningType
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.solver.RoomAnalysis
import ru.obmer.sketch.render.Highlight
import ru.obmer.sketch.render.PlanRenderer
import ru.obmer.sketch.render.PlanStyle
import ru.obmer.sketch.render.ViewTransform
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Данные для штампа чертежа. */
data class SheetInfo(
    val projectName: String,
    val address: String,
    val date: LocalDate,
    val planName: String,
)

@Serializable
data class JsonExport(
    val format: String = "obmer-plan",
    val formatVersion: Int = 1,
    val app: String = "Обмерный эскиз",
    val exportedAtMs: Long,
    val project: JsonProject,
    val plan: JsonPlan,
    val document: JsonElement,
)

@Serializable
data class JsonProject(val name: String, val address: String, val date: String)

@Serializable
data class JsonPlan(val name: String, val units: String = "mm", val rooms: List<JsonRoomSummary>)

@Serializable
data class JsonRoomSummary(val id: String, val name: String, val areaM2: Double, val perimeterM: Double, val heightMm: Double?, val closureMm: Double?)

/**
 * Экспорт чертежа: PDF (A4 альбомная, векторный), PNG (растр той же страницы), JSON.
 */
object Exporter {
    /** A4 альбомная, пункты (1/72 дюйма). */
    const val PAGE_W = 842
    const val PAGE_H = 595
    private val SCALES = intArrayOf(10, 20, 25, 50, 75, 100, 125, 150, 200, 250, 300, 400, 500, 1000)
    private val DATE_FMT = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    fun dir(context: Context): File = File(context.cacheDir, "exports").apply { mkdirs() }

    fun fileBase(info: SheetInfo): String {
        val raw = "${info.projectName}_${info.planName}".ifBlank { "plan" }
        return raw.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(60)
    }

    fun exportPdf(context: Context, doc: PlanDocument, info: SheetInfo): File {
        val pdf = PdfDocument()
        try {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create())
            drawSheet(page.canvas, doc, info, PAGE_W.toFloat(), PAGE_H.toFloat())
            pdf.finishPage(page)
            val f = File(dir(context), fileBase(info) + ".pdf")
            FileOutputStream(f).use { pdf.writeTo(it) }
            return f
        } finally {
            pdf.close()
        }
    }

    /** Растр страницы: [k] пикселей на пункт (4 ≈ 288 dpi). */
    fun renderBitmap(doc: PlanDocument, info: SheetInfo, k: Float = 4f): Bitmap {
        val bmp = Bitmap.createBitmap((PAGE_W * k).toInt(), (PAGE_H * k).toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFFFFFFF.toInt())
        c.scale(k, k)
        drawSheet(c, doc, info, PAGE_W.toFloat(), PAGE_H.toFloat())
        return bmp
    }

    fun exportPng(context: Context, doc: PlanDocument, info: SheetInfo): File {
        val bmp = renderBitmap(doc, info)
        val f = File(dir(context), fileBase(info) + ".png")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()
        return f
    }

    fun jsonText(doc: PlanDocument, info: SheetInfo, nowMs: Long = System.currentTimeMillis()): String {
        val rooms = doc.rooms.map { r ->
            val rep = RoomAnalysis.analyze(doc, r)
            JsonRoomSummary(r.id, r.name, round2(rep.areaM2), round2(rep.perimeterM), r.height?.valueMm, rep.closure?.magnitude?.let { round2(it) })
        }
        val e = JsonExport(
            exportedAtMs = nowMs,
            project = JsonProject(info.projectName, info.address, info.date.toString()),
            plan = JsonPlan(info.planName, rooms = rooms),
            document = PlanJson.json.encodeToJsonElement(PlanDocument.serializer(), doc),
        )
        return PlanJson.pretty.encodeToString(JsonExport.serializer(), e)
    }

    fun exportJson(context: Context, doc: PlanDocument, info: SheetInfo): File {
        val f = File(dir(context), fileBase(info) + ".json")
        f.writeText(jsonText(doc, info))
        return f
    }

    fun share(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Отправить чертёж").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun round2(v: Double) = (v * 100).roundToLong() / 100.0

    /** Подобрать стандартный масштаб 1:N, при котором чертёж помещается в область (пункты). */
    fun chooseScale(widthMm: Double, heightMm: Double, areaW: Float, areaH: Float): Int {
        val ptPerMm = 72.0 / 25.4
        for (n in SCALES) {
            val w = widthMm / n * ptPerMm; val h = heightMm / n * ptPerMm
            if (w <= areaW && h <= areaH) return n
        }
        return SCALES.last()
    }

    /** Лист: рамка, чертёж в масштабе, ведомость и штамп. */
    fun drawSheet(c: Canvas, doc: PlanDocument, info: SheetInfo, w: Float, h: Float) {
        val margin = 20f
        val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f; color = 0xFF000000.toInt() }
        val thin = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.6f; color = 0xFF000000.toInt() }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); textSize = 8f }
        val bold = Paint(text).apply { typeface = Typeface.DEFAULT_BOLD; textSize = 10f }
        c.drawRect(margin, margin, w - margin, h - margin, frame)

        // правая колонка: ведомость + штамп
        val colW = 210f
        val colX = w - margin - colW
        c.drawLine(colX, margin, colX, h - margin, frame)

        // штамп
        val stampH = 118f
        val sy = h - margin - stampH
        c.drawLine(colX, sy, w - margin, sy, frame)
        val bounds = PlanRenderer.bounds(doc)
        val areaW = colX - margin - 30f
        val areaH = h - 2 * margin - 30f
        val scaleN = if (bounds != null) chooseScale(bounds[2] - bounds[0], bounds[3] - bounds[1], areaW - 50f, areaH - 50f) else 100
        val rows = listOf(
            "Объект" to info.projectName,
            "Адрес" to info.address.ifBlank { "—" },
            "План" to info.planName,
            "Дата обмера" to info.date.format(DATE_FMT),
            "Масштаб" to "1:$scaleN (A4)",
            "Единицы" to "мм",
        )
        val rowH = stampH / rows.size
        rows.forEachIndexed { i, (k, v) ->
            val y = sy + rowH * i
            if (i > 0) c.drawLine(colX, y, w - margin, y, thin)
            text.textSize = 7f; text.color = 0xFF555555.toInt()
            c.drawText(k, colX + 4f, y + rowH * 0.62f, text)
            val vp = if (i == 0 || i == 2) bold else Paint(text).apply { textSize = 8.5f; color = 0xFF000000.toInt() }
            vp.textSize = if (i == 0 || i == 2) 9f else 8.5f
            c.drawText(ellipsize(v, vp, colW - 70f), colX + 64f, y + rowH * 0.66f, vp)
        }
        c.drawLine(colX + 60f, sy, colX + 60f, h - margin, thin)
        text.color = 0xFF000000.toInt()

        // ведомость помещений и проёмов
        var y = margin + 16f
        bold.textSize = 9.5f
        c.drawText("Помещения", colX + 6f, y, bold); y += 12f
        text.textSize = 7.5f
        for (room in doc.rooms) {
            if (y > sy - 60f) break
            val rep = RoomAnalysis.analyze(doc, room)
            val line1 = room.name.ifBlank { "Помещение" }
            c.drawText(ellipsize(line1, bold.apply { textSize = 8f }, colW - 12f), colX + 6f, y, bold); y += 10f
            val parts = ArrayList<String>()
            if (room.closed) parts += "S=" + fmt2(rep.areaM2) + " м²"
            parts += "P=" + fmt2(rep.perimeterM) + " м"
            room.height?.let { parts += "h=" + it.valueMm.roundToLong() }
            c.drawText(parts.joinToString("  "), colX + 10f, y, text); y += 9.5f
            val stat = buildString {
                append("стен измерено ${rep.measuredWalls}/${rep.wallCount}")
                rep.closure?.let { append(", невязка ${it.magnitude.roundToLong()} мм") }
                if (rep.rigidity.redundancy > 0) append(", контр. ${rep.rigidity.redundancy}")
            }
            c.drawText(stat, colX + 10f, y, text); y += 12f
        }
        if (doc.openings.isNotEmpty() && y < sy - 40f) {
            y += 4f
            bold.textSize = 9.5f
            c.drawText("Проёмы", colX + 6f, y, bold); y += 12f
            doc.openings.forEachIndexed { i, o ->
                if (y > sy - 12f) return@forEachIndexed
                val type = when (o.type) { OpeningType.DOOR -> "Дверь"; OpeningType.WINDOW -> "Окно"; OpeningType.OPENING -> "Проём" }
                val room = doc.roomOfWall(o.wallId)
                val wIdx = room?.let { r -> doc.roomWalls(r).indexOfFirst { it.id == o.wallId } + 1 } ?: 0
                val wd = o.width?.valueMm?.roundToLong()?.toString() ?: "≈" + OpeningGeometry.widthOf(o).roundToLong()
                val ht = o.height?.valueMm?.roundToLong()?.let { "×$it" } ?: ""
                val sill = o.sill?.valueMm?.roundToLong()?.let { ", подок. $it" } ?: ""
                val off = o.offset?.valueMm?.roundToLong()?.let { ", отступ $it" } ?: ""
                c.drawText(ellipsize("${i + 1}. $type $wd$ht$sill$off (ст. $wIdx)", text, colW - 12f), colX + 6f, y, text)
                y += 10f
            }
        }
        // легенда
        text.textSize = 6.5f; text.color = 0xFF333333.toInt()
        c.drawText("Размеры в мм по внутренней грани стен.", colX + 6f, sy - 20f, text)
        c.drawText("≈ — по эскизу, не измерено; ! — расхождение.", colX + 6f, sy - 11f, text)

        // чертёж
        if (bounds != null) {
            val ptPerMm = (72.0 / 25.4 / scaleN).toFloat()
            val cx = ((bounds[0] + bounds[2]) / 2)
            val cyw = ((bounds[1] + bounds[3]) / 2)
            val ax = margin + (colX - margin) / 2
            val ay = margin + (h - 2 * margin) / 2
            val vt = ViewTransform(ptPerMm, (ax - cx * ptPerMm).toFloat(), (ay + cyw * ptPerMm).toFloat())
            c.save()
            c.clipRect(RectF(margin + 1, margin + 1, colX - 1, h - margin - 1))
            PlanRenderer.draw(c, doc, vt, PlanStyle.paper(), Highlight(), width = colX, height = h)
            c.restore()
        } else {
            text.textSize = 12f
            c.drawText("План пуст", margin + 40f, h / 2, text)
        }
        // заголовок листа
        bold.textSize = 11f
        c.drawText(ellipsize(info.planName, bold, colX - margin - 20f), margin + 8f, margin + 16f, bold)
    }

    private fun fmt2(v: Double) = String.format(Locale.ROOT, "%.2f", v).replace('.', ',')

    private fun ellipsize(s: String, p: Paint, maxW: Float): String {
        if (p.measureText(s) <= maxW) return s
        var t = s
        while (t.isNotEmpty() && p.measureText("$t…") > maxW) t = t.dropLast(1)
        return "$t…"
    }

    @Suppress("unused")
    private fun clampF(v: Float, lo: Float, hi: Float) = min(hi, max(lo, v))
}
