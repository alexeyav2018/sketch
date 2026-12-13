package ru.obmer.sketch.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.obmer.geometry.Hit
import ru.obmer.geometry.HitTester
import ru.obmer.geometry.OpResult
import ru.obmer.geometry.OpeningGeometry
import ru.obmer.geometry.PlanOps
import ru.obmer.geometry.SnapKind
import ru.obmer.geometry.SnapResult
import ru.obmer.geometry.Snapper
import ru.obmer.geometry.Vec2
import ru.obmer.geometry.model.Measurement
import ru.obmer.geometry.model.Opening
import ru.obmer.geometry.model.OpeningType
import ru.obmer.geometry.model.PlanDocument
import ru.obmer.geometry.solver.RoomAnalysis
import ru.obmer.measure.ManualMeasurementSource
import ru.obmer.sketch.data.ObmerRepository
import ru.obmer.sketch.ui.settings.AppSettings
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Редактор плана. Документ неизменяемый; каждое завершённое действие — один шаг истории (undo/redo).
 * Автосохранение с задержкой после изменения, резервный снимок — периодически и при выходе.
 */
class EditorViewModel(
    private val planId: String,
    private val repo: ObmerRepository,
    private val settings: () -> AppSettings,
    private val manual: ManualMeasurementSource = ManualMeasurementSource(),
    private val ops: PlanOps = PlanOps(),
    private val autosave: Boolean = true,
) : ViewModel() {

    private val _state = MutableStateFlow(EditorUiState())
    val state: StateFlow<EditorUiState> = _state

    private val undo = ArrayDeque<PlanDocument>()
    private val redo = ArrayDeque<PlanDocument>()
    private var projectId: String = ""
    private var saveJob: Job? = null
    private var lastRevisionAt = 0L
    private var msgId = 0L
    private var lastSavedDoc: PlanDocument? = null
    private var lastRevisionDoc: PlanDocument? = null

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val loaded = repo.loadPlan(planId) ?: run {
            _state.update { it.copy(loading = false, message = msg("План не найден", error = true)) }
            return
        }
        projectId = loaded.entity.projectId
        val project = repo.getProject(projectId)
        val doc = loaded.decoded.doc
        _state.update {
            it.copy(
                loading = false,
                projectName = project?.name.orEmpty(),
                projectAddress = project?.address.orEmpty(),
                projectDateEpochDay = project?.dateEpochDay ?: 0,
                planName = loaded.entity.name,
                doc = doc,
                readOnly = loaded.decoded.readOnly,
                tool = if (doc.isEmpty()) Tool.WALLS else Tool.EDIT,
                reports = reportsOf(doc),
                fitRequest = it.fitRequest + 1,
                message = if (loaded.decoded.readOnly) msg("План создан более новой версией приложения или повреждён — открыт только для просмотра", error = true) else null,
            )
        }
    }

    private fun reportsOf(doc: PlanDocument) = doc.rooms.associate { it.id to RoomAnalysis.analyze(doc, it) }

    private fun msg(text: String, undoable: Boolean = false, error: Boolean = false) = UiMessage(++msgId, text, undoable, error)

    fun showMessage(text: String, error: Boolean = false) = _state.update { it.copy(message = msg(text, error = error)) }
    fun messageShown(id: Long) = _state.update { if (it.message?.id == id) it.copy(message = null) else it }

    // ---------- история ----------

    /** Применить результат операции как один шаг истории. */
    private fun commit(r: OpResult, okMessage: String? = null, undoable: Boolean = false, after: (EditorUiState) -> EditorUiState = { it }): Boolean {
        if (_state.value.readOnly) {
            showMessage("Только просмотр", error = true); return false
        }
        return when (r) {
            is OpResult.Fail -> { showMessage(r.message, error = true); false }
            is OpResult.Ok -> {
                val old = _state.value.doc
                if (r.doc != old) {
                    undo.addLast(old)
                    if (undo.size > MAX_HISTORY) undo.removeFirst()
                    redo.clear()
                }
                _state.update {
                    after(it.copy(
                        doc = r.doc, preview = null, reports = reportsOf(r.doc),
                        canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty(), saved = false,
                        message = okMessage?.let { m -> msg(m, undoable) } ?: it.message,
                    )).sanitize()
                }
                scheduleSave()
                true
            }
        }
    }

    /** Убрать ссылки на исчезнувшие элементы. */
    private fun EditorUiState.sanitize(): EditorUiState {
        val d = doc
        val sel = when (val s = selection) {
            is Selection.Vertex -> s.takeIf { d.vertex(s.id) != null }
            is Selection.Wall -> s.takeIf { d.wall(s.id) != null }
            is Selection.Room -> s.takeIf { d.room(s.id) != null }
            is Selection.Opening -> s.takeIf { d.opening(s.id) != null }
            is Selection.Dimension -> s.takeIf { d.dimension(s.id) != null }
            is Selection.Note -> s.takeIf { d.note(s.id) != null }
            null -> null
        }
        val drawing = drawingRoomId?.takeIf { id -> d.room(id)?.let { !it.closed } == true }
        return copy(
            selection = sel,
            drawingRoomId = drawing,
            pendingVertexId = pendingVertexId?.takeIf { d.vertex(it) != null },
        )
    }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        redo.addLast(_state.value.doc)
        _state.update {
            it.copy(doc = prev, preview = null, reports = reportsOf(prev), canUndo = undo.isNotEmpty(), canRedo = true, saved = false, cursor = null).sanitize()
        }
        scheduleSave()
    }

    fun redo() {
        val next = redo.removeLastOrNull() ?: return
        undo.addLast(_state.value.doc)
        _state.update {
            it.copy(doc = next, preview = null, reports = reportsOf(next), canUndo = true, canRedo = redo.isNotEmpty(), saved = false).sanitize()
        }
        scheduleSave()
    }

    // ---------- сохранение ----------

    private fun scheduleSave() {
        if (!autosave) return
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(SAVE_DELAY_MS)
            saveNow()
        }
    }

    suspend fun saveNow(forceRevision: Boolean = false) {
        val s = _state.value
        if (s.readOnly || s.loading || projectId.isEmpty()) return
        val now = System.currentTimeMillis()
        // документ не менялся с прошлой записи — не пишем повторно (выход + ON_STOP)
        if (s.doc === lastSavedDoc && (!forceRevision || s.doc === lastRevisionDoc)) return
        val revision = forceRevision || now - lastRevisionAt > REVISION_INTERVAL_MS
        try {
            withContext(NonCancellable) { repo.savePlan(planId, projectId, s.doc, revision) }
            lastSavedDoc = s.doc
            if (revision) { lastRevisionAt = now; lastRevisionDoc = s.doc }
            _state.update { if (it.doc === s.doc) it.copy(saved = true) else it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            showMessage("Ошибка сохранения: ${e.message}", error = true)
        }
    }

    /** Вызывается при уходе с экрана. */
    fun flush() {
        saveJob?.cancel()
        // отдельная область: запись должна завершиться, даже если ViewModel уже очищается
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + NonCancellable).launch { saveNow(forceRevision = true) }
    }

    // ---------- инструменты ----------

    fun selectTool(t: Tool) {
        if (t != Tool.WALLS && _state.value.drawingRoomId != null) finishChain()
        _state.update {
        it.copy(tool = t, selection = null, pendingVertexId = null, cursor = null, offerMeasureRoomId = null,
            drawingRoomId = if (t == Tool.WALLS) it.drawingRoomId else null)
        }
    }

    fun requestFit() = _state.update { it.copy(fitRequest = it.fitRequest + 1) }
    fun clearSelection() = _state.update { it.copy(selection = null, pendingVertexId = null) }
    fun closeSheet() = _state.update { it.copy(sheet = null, focusWallId = null) }
    fun openSheet(sheet: Sheet) = _state.update { it.copy(sheet = sheet) }

    // ---------- рисование стен ----------

    /** Привязка для точки под курсором при рисовании. */
    fun snapForDrawing(raw: Vec2, tolMm: Double): SnapResult {
        val s = _state.value
        val doc = s.doc
        val room = s.drawingRoomId?.let { doc.room(it) }
        val from = room?.vertexIds?.lastOrNull()?.let { doc.pos(it) }
        val own = room?.vertexIds.orEmpty()
        val prefer = if (room != null && own.size >= 3) setOf(own.first()) else emptySet()
        return Snapper.snap(doc, raw, from, settings().snap(), tolMm, excludeVertexIds = own.toSet() - prefer, preferVertexIds = prefer)
    }

    /** Показать курсор рисования (во время ведения пальцем). */
    fun updateCursor(raw: Vec2?, tolMm: Double) {
        if (raw == null) { _state.update { it.copy(cursor = null) }; return }
        val snap = snapForDrawing(raw, tolMm)
        val s = _state.value
        val fromId = s.drawingRoomId?.let { s.doc.room(it) }?.vertexIds?.lastOrNull()
        val from = fromId?.let { s.doc.pos(it) }
        val len = from?.distanceTo(snap.pos)
        val ang = from?.let { Math.toDegrees((snap.pos - it).angle) }
        _state.update { it.copy(cursor = DrawCursor(snap, fromId, len, ang)) }
    }

    /** Поставить точку стены. */
    fun placePoint(raw: Vec2, tolMm: Double) {
        val s = _state.value
        val snap = snapForDrawing(raw, tolMm)
        _state.update { it.copy(cursor = null) }
        val rid = s.drawingRoomId
        if (rid == null) {
            val r = ops.startRoom(s.doc, snap.pos)
            commit(r) { it.copy(drawingRoomId = r.createdId, offerMeasureRoomId = null) }
            return
        }
        val room = s.doc.room(rid) ?: return
        if (snap.kind == SnapKind.VERTEX && snap.vertexId == room.vertexIds.first() && room.vertexIds.size >= 3) {
            closeContour(); return
        }
        commit(ops.appendPoint(s.doc, rid, snap.pos))
    }

    fun closeContour() {
        val rid = _state.value.drawingRoomId ?: return
        commit(ops.closeRoom(_state.value.doc, rid), okMessage = "Контур замкнут") {
            it.copy(drawingRoomId = null, offerMeasureRoomId = rid)
        }
    }

    /** Закончить цепочку без замыкания. */
    fun finishChain() {
        val s = _state.value
        val rid = s.drawingRoomId ?: return
        val room = s.doc.room(rid)
        if (room != null && room.vertexIds.size < 2) {
            commit(ops.deleteRoom(s.doc, rid)) { it.copy(drawingRoomId = null) }
        } else _state.update { it.copy(drawingRoomId = null) }
    }

    fun removeLastPoint() {
        val s = _state.value
        val rid = s.drawingRoomId ?: return
        commit(ops.removeLastPoint(s.doc, rid)) { st ->
            st.copy(drawingRoomId = if (st.doc.room(rid) != null) rid else null)
        }
    }

    // ---------- касания (уже в мировых координатах) ----------

    fun onTap(p: Vec2, tolMm: Double) {
        val s = _state.value
        val doc = s.doc
        when (s.tool) {
            Tool.WALLS -> placePoint(p, tolMm)
            Tool.EDIT -> {
                val hit = HitTester.pick(doc, p, tolMm)
                val sel = when (hit) {
                    is Hit.VertexHit -> Selection.Vertex(hit.id)
                    is Hit.WallHit -> Selection.Wall(hit.id)
                    is Hit.OpeningHit -> Selection.Opening(hit.id)
                    is Hit.DimensionHit -> Selection.Dimension(hit.id)
                    is Hit.NoteHit -> Selection.Note(hit.id)
                    is Hit.RoomHit -> Selection.Room(hit.id)
                    null -> null
                }
                _state.update { it.copy(selection = if (it.selection == sel) null else sel) }
            }
            Tool.MEASURE -> {
                val v = HitTester.vertex(doc, p, tolMm)
                if (v != null) {
                    val pending = s.pendingVertexId
                    if (pending == null || pending == v.id) {
                        _state.update { it.copy(pendingVertexId = if (pending == v.id) null else v.id) }
                        if (pending == null) showMessage("Выберите вторую точку размера")
                    } else {
                        startNewDimension(pending, v.id)
                    }
                    return
                }
                val hit = HitTester.dimension(doc, p, tolMm) ?: HitTester.wall(doc, p, tolMm) ?: HitTester.room(doc, p)
                when (hit) {
                    is Hit.WallHit -> openWallLength(hit.id, sequence = true)
                    is Hit.DimensionHit -> openDimensionLength(hit.id)
                    is Hit.RoomHit -> openRoomHeight(hit.id)
                    else -> {}
                }
            }
            Tool.OPENING -> {
                val o = HitTester.opening(doc, p, tolMm)
                if (o != null) { editOpening(o.id); return }
                val w = HitTester.wall(doc, p, tolMm)
                if (w != null) newOpening(w.id, w.t) else showMessage("Коснитесь стены, чтобы добавить проём")
            }
            Tool.NOTE -> {
                val n = HitTester.note(doc, p, tolMm)
                if (n != null) editNote(n.id)
                else _state.update { it.copy(sheet = Sheet.NoteEdit(null, p.x, p.y, "")) }
            }
        }
    }

    /** Можно ли начать перетаскивание из этой точки (только выделенное). */
    fun canDragAt(p: Vec2, tolMm: Double): Boolean {
        val s = _state.value
        if (s.tool != Tool.EDIT || s.readOnly) return false
        return when (val sel = s.selection) {
            is Selection.Vertex -> s.doc.vertex(sel.id)?.pos?.distanceTo(p)?.let { it <= tolMm * 1.4 } == true
            is Selection.Note -> s.doc.note(sel.id)?.pos?.distanceTo(p)?.let { it <= tolMm * 2 } == true
            is Selection.Room -> s.doc.room(sel.id)?.let { HitTester.pointInPolygon(p, s.doc.roomPolygon(it)) } == true
            else -> false
        }
    }

    private var dragStart: Vec2? = null

    fun dragStart(p: Vec2) { dragStart = p }

    /** Перетаскивание выделенного (предпросмотр без решения и без записи в историю). */
    fun dragTo(p: Vec2, tolMm: Double) {
        val s = _state.value
        val start = dragStart ?: return
        val r = when (val sel = s.selection) {
            is Selection.Vertex -> ops.moveVertex(s.doc, sel.id, dragSnap(s.doc, sel.id, p, tolMm), solve = false)
            is Selection.Note -> ops.moveNote(s.doc, sel.id, p)
            is Selection.Room -> ops.moveRoom(s.doc, sel.id, p - start)
            else -> return
        }
        if (r is OpResult.Ok) _state.update { it.copy(preview = r.doc) }
    }

    fun dragEnd(p: Vec2, tolMm: Double) {
        val s = _state.value
        val start = dragStart ?: return
        dragStart = null
        val r = when (val sel = s.selection) {
            is Selection.Vertex -> ops.moveVertex(s.doc, sel.id, dragSnap(s.doc, sel.id, p, tolMm), solve = true)
            is Selection.Note -> ops.moveNote(s.doc, sel.id, p)
            is Selection.Room -> ops.moveRoom(s.doc, sel.id, p - start)
            else -> null
        }
        _state.update { it.copy(preview = null) }
        if (r != null) {
            val measured = (s.selection as? Selection.Vertex)?.let { v -> s.doc.roomOfVertex(v.id)?.let { room -> s.doc.roomWalls(room).any { it.length != null } } } == true
            commit(r, okMessage = if (measured) "Точка перемещена, размеры сохранены" else null, undoable = measured)
        }
    }

    /** Привязка при перетаскивании точки: к точкам других помещений и выравнивание; свои вершины исключены. */
    private fun dragSnap(doc: PlanDocument, vertexId: String, p: Vec2, tolMm: Double): Vec2 {
        val own = doc.roomOfVertex(vertexId)?.vertexIds?.toSet() ?: setOf(vertexId)
        return Snapper.snap(doc, p, null, settings().snap().copy(toAngles = false), tolMm, excludeVertexIds = own).pos
    }

    fun dragCancel() {
        dragStart = null
        _state.update { it.copy(preview = null) }
    }

    // ---------- действия с выделением ----------

    fun deleteSelection() {
        val s = _state.value
        val r = when (val sel = s.selection) {
            is Selection.Vertex -> ops.deleteVertex(s.doc, sel.id)
            is Selection.Wall -> ops.deleteWall(s.doc, sel.id)
            is Selection.Room -> ops.deleteRoom(s.doc, sel.id)
            is Selection.Opening -> ops.deleteOpening(s.doc, sel.id)
            is Selection.Dimension -> ops.deleteDimension(s.doc, sel.id)
            is Selection.Note -> ops.deleteNote(s.doc, sel.id)
            null -> return
        }
        commit(r, okMessage = "Удалено", undoable = true) { it.copy(selection = null) }
    }

    fun splitSelectedWall() {
        val s = _state.value
        val sel = s.selection as? Selection.Wall ?: return
        val w = s.doc.wall(sel.id) ?: return
        val mid = (s.doc.pos(w.startId) + s.doc.pos(w.endId)) * 0.5
        val r = ops.splitWall(s.doc, sel.id, mid)
        commit(r, okMessage = "Точка добавлена; размер стены сброшен") { st ->
            st.copy(selection = (r as? OpResult.Ok)?.createdId?.let { Selection.Vertex(it) })
        }
    }

    fun editSelection() {
        when (val sel = _state.value.selection) {
            is Selection.Wall -> openWallLength(sel.id, sequence = true)
            is Selection.Room -> openRoomProps(sel.id)
            is Selection.Opening -> editOpening(sel.id)
            is Selection.Dimension -> openDimensionLength(sel.id)
            is Selection.Note -> editNote(sel.id)
            else -> {}
        }
    }

    /** Продолжить рисование открытой цепочки, к которой относится выделенная вершина. */
    fun continueChain() {
        val s = _state.value
        val v = (s.selection as? Selection.Vertex)?.id ?: return
        val room = s.doc.roomOfVertex(v) ?: return
        if (room.closed || room.vertexIds.last() != v) { showMessage("Продолжить можно с последней точки незамкнутой цепочки"); return }
        _state.update { it.copy(tool = Tool.WALLS, drawingRoomId = room.id, selection = null) }
    }

    // ---------- ввод размеров ----------

    fun startMeasuringRoom(roomId: String) {
        val room = _state.value.doc.room(roomId) ?: return
        val walls = _state.value.doc.roomWalls(room)
        val first = walls.firstOrNull { it.length == null } ?: walls.firstOrNull() ?: return
        _state.update { it.copy(tool = Tool.MEASURE, offerMeasureRoomId = null, selection = null) }
        openWallLength(first.id, sequence = true)
    }

    fun openWallLength(wallId: String, sequence: Boolean) {
        val doc = _state.value.doc
        val w = doc.wall(wallId) ?: return
        val room = doc.roomOfWall(wallId) ?: return
        val walls = doc.roomWalls(room)
        val idx = walls.indexOfFirst { it.id == wallId }
        val drawn = doc.wallLength(w)
        _state.update {
            it.copy(
                sheet = Sheet.Length(LengthSheet(
                    LengthTarget.Wall(wallId), "Стена ${idx + 1} из ${walls.size}",
                    if (w.length == null) "нарисовано ≈${drawn.roundToLong()}" else "введено ${w.length!!.valueMm.roundToLong()}",
                    w.length?.valueMm?.roundToLong(), drawn, sequence,
                )),
                focusWallId = wallId,
                selection = null,
            )
        }
    }

    private fun openDimensionLength(dimId: String) {
        val doc = _state.value.doc
        val d = doc.dimension(dimId) ?: return
        val drawn = doc.pos(d.aId).distanceTo(doc.pos(d.bId))
        _state.update {
            it.copy(sheet = Sheet.Length(LengthSheet(LengthTarget.Dimension(dimId), "Диагональ", "по чертежу ≈${drawn.roundToLong()}",
                d.value?.valueMm?.roundToLong(), drawn, false)), selection = null)
        }
    }

    private fun startNewDimension(a: String, b: String) {
        val doc = _state.value.doc
        if (doc.roomOfVertex(a)?.id != doc.roomOfVertex(b)?.id) {
            showMessage("Обе точки должны быть в одном помещении", error = true)
            _state.update { it.copy(pendingVertexId = b) }
            return
        }
        if (doc.wallBetween(a, b) != null) {
            showMessage("Это стена — коснитесь стены, чтобы ввести её длину", error = true)
            _state.update { it.copy(pendingVertexId = null) }
            return
        }
        val drawn = doc.pos(a).distanceTo(doc.pos(b))
        _state.update {
            it.copy(sheet = Sheet.Length(LengthSheet(LengthTarget.NewDimension(a, b), "Новая диагональ", "по чертежу ≈${drawn.roundToLong()}", null, drawn, false)), message = null)
        }
    }

    private fun openRoomHeight(roomId: String) {
        val room = _state.value.doc.room(roomId) ?: return
        _state.update {
            it.copy(sheet = Sheet.Length(LengthSheet(LengthTarget.RoomHeight(roomId), "Высота: ${room.name}", "от пола до потолка",
                room.height?.valueMm?.roundToLong(), null, false)))
        }
    }

    /**
     * Ввод значения (мм) с клавиатуры. null — очистить. [next] — перейти к следующей стене контура
     * (+1 вперёд, −1 назад, 0 — закрыть).
     */
    fun submitLength(valueMm: Long?, next: Int = 0) {
        val s = _state.value
        val sheet = (s.sheet as? Sheet.Length)?.s ?: return
        val m: Measurement? = valueMm?.let { manual.fromInput(it.toDouble()) }
        val unchanged = valueMm == sheet.initialMm
        val ok = if (unchanged) true else when (val t = sheet.target) {
            is LengthTarget.Wall -> if (valueMm == null && s.doc.wall(t.wallId)?.length == null) true
                else commit(ops.setWallLength(s.doc, t.wallId, m))
            is LengthTarget.Dimension -> commit(ops.setDimensionValue(s.doc, t.dimId, m))
            is LengthTarget.NewDimension -> if (m == null) true else commit(ops.addDimension(s.doc, t.aId, t.bId, m)) { it.copy(pendingVertexId = null) }
            is LengthTarget.RoomHeight -> commit(ops.updateRoom(s.doc, t.roomId, height = m, clearHeight = m == null))
        }
        if (!ok) return
        val t = sheet.target
        if (next != 0 && t is LengthTarget.Wall) {
            val doc = _state.value.doc
            val room = doc.roomOfWall(t.wallId)
            if (room != null) {
                val walls = doc.roomWalls(room)
                val i = walls.indexOfFirst { it.id == t.wallId }
                val ni = i + next
                if (ni in walls.indices || room.closed) {
                    val nw = walls[(ni + walls.size) % walls.size]
                    // прошли весь контур — показываем итог
                    if (next > 0 && ni >= walls.size && walls.all { it.length != null }) {
                        finishSequence(room.id); return
                    }
                    openWallLength(nw.id, sequence = true); return
                }
                if (next > 0) { finishSequence(room.id); return }
            }
        }
        _state.update { it.copy(sheet = null, focusWallId = null) }
    }

    private fun finishSequence(roomId: String) {
        val r = _state.value.reports[roomId]
        val text = when {
            r == null -> "Готово"
            r.closure != null && !r.closureOk -> "Невязка контура ${r.closure!!.magnitude.roundToLong()} мм — проверьте размеры или добавьте диагональ"
            r.closure != null -> "Все стены введены, невязка ${r.closure!!.magnitude.roundToLong()} мм. Для контроля углов добавьте диагональ"
            else -> "Размеры введены"
        }
        _state.update { it.copy(sheet = null, focusWallId = null, message = msg(text, error = r?.closureOk == false)) }
    }

    // ---------- помещение ----------

    fun openRoomProps(roomId: String) {
        val room = _state.value.doc.room(roomId) ?: return
        _state.update { it.copy(sheet = Sheet.RoomProps(roomId, room.name, room.height?.valueMm?.roundToLong())) }
    }

    fun saveRoomProps(roomId: String, name: String, heightMm: Long?) {
        val doc = _state.value.doc
        val room = doc.room(roomId) ?: return
        val h = heightMm?.let {
            if (room.height?.valueMm?.roundToLong() == it) room.height else manual.fromInput(it.toDouble())
        }
        if (commit(ops.updateRoom(doc, roomId, name = name.trim(), height = h, clearHeight = h == null))) closeSheet()
    }

    // ---------- проёмы ----------

    private fun newOpening(wallId: String, t: Double) {
        val doc = _state.value.doc
        val w = doc.wall(wallId) ?: return
        val len = doc.wallLength(w)
        val width = OpeningGeometry.DEFAULT_DOOR_WIDTH
        // отступ — от ближнего к касанию угла, округлённый до 10 мм
        val center = t * len
        val fromEnd = t > 0.5
        val offset = ((if (fromEnd) len - center - width / 2 else center - width / 2).coerceAtLeast(0.0) / 10).roundToLong() * 10.0
        val o = Opening("", wallId, OpeningType.DOOR, offset = Measurement(offset, ru.obmer.geometry.model.MeasurementOrigin.manual(0)), width = null, fromEnd = fromEnd)
        _state.update { it.copy(sheet = Sheet.OpeningEdit(o, isNew = true, wallLengthMm = w.length?.valueMm ?: len)) }
    }

    private fun editOpening(id: String) {
        val doc = _state.value.doc
        val o = doc.opening(id) ?: return
        val w = doc.wall(o.wallId) ?: return
        _state.update { it.copy(sheet = Sheet.OpeningEdit(o, isNew = false, wallLengthMm = w.length?.valueMm ?: doc.wallLength(w)), selection = Selection.Opening(id)) }
    }

    /** Сохранить проём из формы. Значения — мм (null — не измерено). */
    fun saveOpening(base: Opening, isNew: Boolean, type: OpeningType, offset: Long?, width: Long?, height: Long?, sill: Long?, fromEnd: Boolean, swingInside: Boolean, hingeAtFar: Boolean) {
        fun keep(old: Measurement?, v: Long?): Measurement? = when {
            v == null -> null
            old != null && old.valueMm.roundToLong() == v -> old
            else -> manual.fromInput(v.toDouble())
        }
        val o = base.copy(
            type = type,
            offset = keep(base.offset, offset),
            width = keep(base.width, width),
            height = keep(base.height, height),
            sill = if (type == OpeningType.WINDOW) keep(base.sill, sill) else if (type == OpeningType.DOOR) null else keep(base.sill, sill),
            fromEnd = fromEnd,
            swingInside = swingInside,
            hingeAtFar = hingeAtFar,
        )
        val doc = _state.value.doc
        val ok = if (isNew) commit(ops.addOpening(doc, o), okMessage = "Проём добавлен") else commit(ops.updateOpening(doc, o))
        if (ok) closeSheet()
    }

    fun deleteOpening(id: String) {
        if (commit(ops.deleteOpening(_state.value.doc, id), okMessage = "Проём удалён", undoable = true) { it.copy(selection = null) }) closeSheet()
    }

    // ---------- заметки ----------

    private fun editNote(id: String) {
        val n = _state.value.doc.note(id) ?: return
        _state.update { it.copy(sheet = Sheet.NoteEdit(id, n.x, n.y, n.text), selection = Selection.Note(id)) }
    }

    fun saveNote(noteId: String?, x: Double, y: Double, text: String) {
        val doc = _state.value.doc
        val ok = if (noteId == null) {
            if (text.isBlank()) { closeSheet(); return }
            commit(ops.addNote(doc, Vec2(x, y), text))
        } else commit(ops.updateNote(doc, noteId, text))
        if (ok) closeSheet()
    }

    /** Есть ли подозрение на опечатку: значение отличается от нарисованного в 3+ раза (после масштабирования эскиза). */
    fun isSuspicious(sheet: LengthSheet, valueMm: Long): Boolean {
        val drawn = sheet.drawnMm ?: return valueMm < 1500 && sheet.target is LengthTarget.RoomHeight
        if (sheet.target is LengthTarget.Wall) {
            val doc = _state.value.doc
            val room = doc.roomOfWall((sheet.target as LengthTarget.Wall).wallId)
            // эскиз ещё не в масштабе — сравнивать не с чем
            if (room != null && doc.roomWalls(room).none { it.length != null } && doc.dimensions.none { it.value != null && doc.roomOfVertex(it.aId)?.id == room.id }) return false
        }
        val ratio = valueMm / drawn
        return ratio > 3 || ratio < 1.0 / 3
    }

    override fun onCleared() {
        super.onCleared()
    }

    companion object {
        const val MAX_HISTORY = 200
        const val SAVE_DELAY_MS = 600L
        const val REVISION_INTERVAL_MS = 120_000L
    }
}

/** Абсолютная величина для отображения. */
internal fun Double.absMm() = abs(this).roundToLong()
