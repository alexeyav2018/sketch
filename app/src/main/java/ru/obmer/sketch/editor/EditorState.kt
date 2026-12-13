package ru.obmer.sketch.editor

import ru.obmer.geometry.SnapResult
import ru.obmer.geometry.model.Opening
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.solver.RoomReport
import ru.obmer.geometry.solver.RoomStatus

enum class Tool(val title: String) {
    EDIT("Правка"),
    WALLS("Стены"),
    MEASURE("Размеры"),
    OPENING("Проём"),
    NOTE("Заметка"),
}

/** Выделенный элемент. */
sealed interface Selection {
    data class Vertex(val id: String) : Selection
    data class Wall(val id: String) : Selection
    data class Room(val id: String) : Selection
    data class Opening(val id: String) : Selection
    data class Dimension(val id: String) : Selection
    data class Note(val id: String) : Selection
}

/** Что вводится на цифровой клавиатуре. */
sealed interface LengthTarget {
    data class Wall(val wallId: String) : LengthTarget
    data class Dimension(val dimId: String) : LengthTarget
    data class NewDimension(val aId: String, val bId: String) : LengthTarget
    data class RoomHeight(val roomId: String) : LengthTarget
}

data class LengthSheet(
    val target: LengthTarget,
    /** Заголовок: «Стена 3 из 6». */
    val title: String,
    /** Подсказка: нарисованное значение «≈3000». */
    val hint: String,
    /** Текущее введённое значение (если было). */
    val initialMm: Long?,
    /** Нарисованное/текущее значение для проверки «в 3 раза больше/меньше». */
    val drawnMm: Double?,
    /** Последовательный ввод по контуру (показывать «Далее/Назад/Пропустить»). */
    val sequence: Boolean,
)

sealed interface Sheet {
    data class Length(val s: LengthSheet) : Sheet
    data class OpeningEdit(val opening: Opening, val isNew: Boolean, val wallLengthMm: Double) : Sheet
    data class RoomProps(val roomId: String, val name: String, val heightMm: Long?) : Sheet
    data class NoteEdit(val noteId: String?, val x: Double, val y: Double, val text: String) : Sheet
    data object Export : Sheet
    data object Snaps : Sheet
}

data class UiMessage(val id: Long, val text: String, val undoable: Boolean = false, val isError: Boolean = false)

/** Курсор рисования (смещённый от пальца) с результатом привязки. */
data class DrawCursor(val snap: SnapResult, val fromId: String?, val lengthMm: Double?, val angleDeg: Double?)

data class EditorUiState(
    val loading: Boolean = true,
    val projectName: String = "",
    val projectAddress: String = "",
    val projectDateEpochDay: Long = 0,
    val planName: String = "",
    val doc: PlanDocument = PlanDocument(),
    /** Документ на время перетаскивания (без записи в историю). */
    val preview: PlanDocument? = null,
    val readOnly: Boolean = false,
    val tool: Tool = Tool.WALLS,
    val selection: Selection? = null,
    val drawingRoomId: String? = null,
    val pendingVertexId: String? = null,
    val cursor: DrawCursor? = null,
    val sheet: Sheet? = null,
    val message: UiMessage? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val reports: Map<String, RoomReport> = emptyMap(),
    /** Предложить ввод размеров после замыкания контура. */
    val offerMeasureRoomId: String? = null,
    /** Счётчик запросов «вписать в экран». */
    val fitRequest: Int = 0,
    /** Стена, на которую нужно навести вид (последовательный ввод). */
    val focusWallId: String? = null,
    val saved: Boolean = true,
) {
    val shownDoc: PlanDocument get() = preview ?: doc

    /** Помещение, о котором показывать статус: выделенное → рисуемое → единственное. */
    val statusRoomId: String?
        get() = when (val s = selection) {
            is Selection.Room -> s.id
            is Selection.Wall -> doc.roomOfWall(s.id)?.id
            is Selection.Vertex -> doc.roomOfVertex(s.id)?.id
            is Selection.Opening -> doc.opening(s.id)?.let { doc.roomOfWall(it.wallId)?.id }
            else -> null
        } ?: drawingRoomId ?: (sheet as? Sheet.Length)?.s?.target?.let { t ->
            when (t) {
                is LengthTarget.Wall -> doc.roomOfWall(t.wallId)?.id
                is LengthTarget.RoomHeight -> t.roomId
                else -> null
            }
        } ?: doc.rooms.singleOrNull()?.id

    fun statusText(): String? {
        val rid = statusRoomId ?: return null
        val room = doc.room(rid) ?: return null
        val r = reports[rid] ?: return null
        val name = room.name.ifBlank { "Помещение" }
        if (!room.closed) return "$name: контур не замкнут · стен ${r.wallCount}"
        val parts = ArrayList<String>()
        parts += "измерено ${r.measuredWalls} из ${r.wallCount}"
        when (r.status) {
            RoomStatus.CONFLICT -> {
                val c = r.closure
                if (c != null && !r.closureOk) parts += "невязка ${c.magnitude.toLong()} мм"
                r.worstResidual?.let { parts += "расхождение ${kotlin.math.abs(it.deltaMm).toLong()} мм" }
            }
            RoomStatus.UNDERDETERMINED -> {
                val c = r.closure
                if (c != null) parts += "невязка ${c.magnitude.toLong()} мм ✓"
                else if (r.measuredWalls < r.wallCount) parts += "введите остальные стены"
                if (r.measuredWalls == r.wallCount) parts += "углы приняты, для контроля — диагональ"
            }
            RoomStatus.DETERMINED -> parts += "форма определена размерами"
            RoomStatus.CHECKED -> parts += "проверено диагоналями ✓"
        }
        return "$name: " + parts.joinToString(" · ")
    }

    val statusIsConflict: Boolean get() = statusRoomId?.let { reports[it]?.status == RoomStatus.CONFLICT } == true
}
