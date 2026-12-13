package ru.obmer.geometry.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import ru.obmer.geometry.Vec2

/**
 * Документ плана (этаж или помещение-лист). Все координаты — мм, мировая система координат
 * (X вправо, Y вверх). Z вершин плана = [levelElevationMm]. Документ неизменяемый: каждое изменение
 * создаёт новый экземпляр (удобно для undo/redo и автосохранения).
 *
 * Топология v1: каждое помещение — собственный замкнутый (или пока незамкнутый) контур по внутренним
 * граням стен со своими вершинами. Помещения не делят вершины (у смежных помещений внутренние углы
 * разнесены на толщину стены). Связи смежности — задел следующих версий.
 */
@Serializable
data class PlanDocument(
    val schemaVersion: Int = CURRENT_SCHEMA,
    /** Отметка чистого пола этажа, мм (для 3D/сборки здания из этажей). Единственный источник истины. */
    val levelElevationMm: Double = 0.0,
    /** Положение плана в общей системе координат объекта (для сборки этажей и DXF). */
    val placement: Placement = Placement(),
    val defaultWallHeightMm: Double = 2700.0,
    val defaultWallThicknessMm: Double = 200.0,
    val vertices: List<Vertex> = emptyList(),
    val walls: List<Wall> = emptyList(),
    val rooms: List<Room> = emptyList(),
    val dimensions: List<Dimension> = emptyList(),
    val openings: List<Opening> = emptyList(),
    val notes: List<Note> = emptyList(),
) {
    fun vertex(id: String): Vertex? = vertices.firstOrNull { it.id == id }
    fun wall(id: String): Wall? = walls.firstOrNull { it.id == id }
    fun room(id: String): Room? = rooms.firstOrNull { it.id == id }
    fun dimension(id: String): Dimension? = dimensions.firstOrNull { it.id == id }
    fun opening(id: String): Opening? = openings.firstOrNull { it.id == id }
    fun note(id: String): Note? = notes.firstOrNull { it.id == id }
    fun pos(id: String): Vec2 = vertex(id)?.pos ?: error("Нет вершины $id")

    fun wallBetween(a: String, b: String): Wall? =
        walls.firstOrNull { (it.startId == a && it.endId == b) || (it.startId == b && it.endId == a) }

    fun wallsAt(vertexId: String): List<Wall> = walls.filter { it.startId == vertexId || it.endId == vertexId }

    fun wallLength(w: Wall): Double = pos(w.startId).distanceTo(pos(w.endId))

    fun roomOfVertex(vertexId: String): Room? = rooms.firstOrNull { vertexId in it.vertexIds }
    fun roomOfWall(wallId: String): Room? = wall(wallId)?.let { roomOfVertex(it.startId) }

    /** Стены помещения по порядку обхода. */
    fun roomWalls(room: Room): List<Wall> {
        val ids = room.vertexIds
        val n = ids.size
        if (n < 2) return emptyList()
        val segs = if (room.closed) n else n - 1
        return (0 until segs).mapNotNull { i -> wallBetween(ids[i], ids[(i + 1) % n]) }
    }

    fun roomPolygon(room: Room): List<Vec2> = room.vertexIds.map { pos(it) }

    fun isEmpty() = vertices.isEmpty() && notes.isEmpty()

    companion object {
        const val CURRENT_SCHEMA = 1
    }
}

@Serializable
data class Placement(val originXMm: Double = 0.0, val originYMm: Double = 0.0, val rotationRad: Double = 0.0)

@Serializable
data class Vertex(val id: String, val x: Double, val y: Double) {
    val pos: Vec2 get() = Vec2(x, y)
}

@Serializable
data class Wall(
    val id: String,
    /** Начало стены — по направлению обхода помещения. */
    val startId: String,
    val endId: String,
    val thicknessMm: Double = 200.0,
    /** Высота стены; null — берётся высота помещения/плана. */
    val heightMm: Double? = null,
    /** Введённая (измеренная) длина по внутренней грани. null — длина только нарисована. */
    val length: Measurement? = null,
)

/** Помещение или незамкнутая цепочка стен: упорядоченный список вершин. */
@Serializable
data class Room(
    val id: String,
    val name: String = "",
    val vertexIds: List<String>,
    val closed: Boolean = false,
    /** Измеренная высота помещения (от пола до потолка). */
    val height: Measurement? = null,
    /** Перепад пола помещения относительно отметки этажа, мм. */
    val floorOffsetMm: Double = 0.0,
    /**
     * Допущения об углах в вершинах (принятые при рисовании по привязке 0/45/90°).
     * Ключ — id вершины, значение — внутренний поворот (угол от входящей стены к исходящей), рад.
     * Если введённых размеров достаточно для жёсткости помещения, допущения не используются.
     */
    val assumedTurns: Map<String, Double> = emptyMap(),
    /** Направление первой стены (абсолютное), если оно принято по привязке (горизонталь/вертикаль). */
    val assumedFirstDirection: Double? = null,
)

@Serializable
enum class DimensionKind {
    /** Диагональ/контрольный размер между вершинами — участвует в решении. */
    @SerialName("diagonal") DIAGONAL,
}

/** Размер между двумя вершинами одного помещения (диагональ, контрольный размер). */
@Serializable
data class Dimension(
    val id: String,
    val aId: String,
    val bId: String,
    val kind: DimensionKind = DimensionKind.DIAGONAL,
    val value: Measurement? = null,
)

@Serializable
enum class OpeningType {
    @SerialName("door") DOOR,
    @SerialName("window") WINDOW,
    @SerialName("opening") OPENING,
}

/**
 * Проём в стене. Положение — отступ от угла стены до ближнего края проёма: от начала стены
 * (startId) или, если [fromEnd], от её конца. Отметки — от уровня чистого пола помещения.
 */
@Serializable
data class Opening(
    val id: String,
    val wallId: String,
    val type: OpeningType,
    val offset: Measurement?,
    val width: Measurement?,
    val height: Measurement? = null,
    /** Высота низа проёма от пола (подоконник). Для дверей 0. */
    val sill: Measurement? = null,
    val fromEnd: Boolean = false,
    /** Сторона открывания двери: +1 внутрь помещения, -1 наружу. */
    val swingInside: Boolean = true,
    /** Петли у дальнего (от угла отсчёта) края. */
    val hingeAtFar: Boolean = false,
)

@Serializable
data class Note(val id: String, val x: Double, val y: Double, val text: String) {
    val pos: Vec2 get() = Vec2(x, y)
}

/** Значение размера с источником. Значение в документе — всегда введённое, не уравненное. */
@Serializable
data class Measurement(
    val valueMm: Double,
    val origin: MeasurementOrigin = MeasurementOrigin.manual(0),
    /** СКО измерения, мм (рулетка ~3, дальномер ~1.5). null — по типу источника. */
    val sigmaMm: Double? = null,
    /** Сырые повторные отсчёты (для дальномера), мм. */
    val readings: List<Double> = emptyList(),
) {
    val effectiveSigmaMm: Double
        get() = sigmaMm ?: if (origin.kind == MeasurementKind.DEVICE) 1.5 else 3.0
}

@Serializable
enum class MeasurementKind {
    @SerialName("manual") MANUAL,
    @SerialName("device") DEVICE,
}

@Serializable
data class MeasurementOrigin(
    val kind: MeasurementKind,
    /** Идентификатор прибора (серийный номер дальномера). */
    val deviceId: String? = null,
    /** Модель прибора («Leica DISTO D2»). */
    val deviceName: String? = null,
    /** Время измерения, epoch ms. */
    val timestampMs: Long = 0,
) {
    companion object {
        fun manual(timestampMs: Long) = MeasurementOrigin(MeasurementKind.MANUAL, timestampMs = timestampMs)
    }
}
