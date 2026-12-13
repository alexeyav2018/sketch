package ru.obmer.sketch

import android.graphics.Bitmap
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ru.obmer.geometry.Vec2
import ru.obmer.geometry.io.PlanJson
import ru.obmer.geometry.model.OpeningType
import ru.obmer.geometry.solver.RoomStatus
import ru.obmer.sketch.editor.EditorUiState
import ru.obmer.sketch.editor.EditorViewModel
import ru.obmer.sketch.editor.LengthTarget
import ru.obmer.sketch.editor.Selection
import ru.obmer.sketch.editor.Sheet
import ru.obmer.sketch.editor.Tool
import ru.obmer.sketch.export.Exporter
import ru.obmer.sketch.export.SheetInfo
import ru.obmer.sketch.ui.editor.EditorCallbacks
import ru.obmer.sketch.ui.editor.EditorScreen
import ru.obmer.sketch.ui.settings.AppSettings
import ru.obmer.sketch.ui.theme.ObmerTheme
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate

/**
 * Сквозной сценарий: создать объект → нарисовать Г-образное помещение → ввести все размеры →
 * добавить дверь и окно → экспортировать PDF. Попутно снимаются скриншоты редактора.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class ScenarioTest {
    @get:Rule val compose = createComposeRule()

    private val env = TestEnv()

    private fun shot(vm: EditorViewModel, name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(TestEnv.outDir, "$name.png").path)
    }

    private fun setContent(vm: EditorViewModel) {
        compose.setContent {
            val st by vm.state.collectAsState()
            ObmerTheme(env.settings.theme) {
                EditorScreen(vm, st, env.settings, EditorCallbacks({}, {}, {}, {}, { f -> env.settings = f(env.settings) }))
            }
        }
    }

    private val st: (EditorViewModel) -> EditorUiState = { it.state.value }

    @Test
    fun fullScenario() = runBlocking {
        // 1. объект и план
        val projectId = env.repo.createProject("ЖК «Северный», кв. 47", "г. Пермь, ул. Ленина, 12", LocalDate.of(2026, 12, 13), "Обмер под перепланировку")
        val planId = env.repo.createPlan(projectId, "Этаж 1 — кухня-гостиная")
        val vm = env.editor(planId)
        assertEquals(Tool.WALLS, st(vm).tool)
        setContent(vm)
        shot(vm, "01_editor_empty")

        // 2. Г-образное помещение «от руки» (условный масштаб: эскиз в 2 раза меньше реального)
        val tol = 150.0
        val pts = listOf(
            Vec2(0.0, 0.0), Vec2(3620.0, 30.0), Vec2(3600.0, 1530.0),
            Vec2(1950.0, 1560.0), Vec2(1980.0, 2560.0), Vec2(-20.0, 2540.0),
        )
        for (p in pts) vm.placePoint(p, tol)
        // курсор рисования для скриншота
        vm.updateCursor(Vec2(30.0, 60.0), tol)
        shot(vm, "02_drawing_cursor")
        vm.updateCursor(null, tol)
        vm.placePoint(Vec2(25.0, 40.0), tol) // замыкание касанием первой точки
        val room = st(vm).doc.rooms.single()
        assertTrue("контур замкнут", room.closed)
        assertEquals(6, room.vertexIds.size)
        assertEquals(6, room.assumedTurns.size) // все углы по привязке 90°
        assertNotNull(st(vm).offerMeasureRoomId)
        shot(vm, "03_contour_closed")

        // 3. ввод всех размеров последовательно (Далее →)
        vm.startMeasuringRoom(room.id)
        val target = listOf(7240L, 3050L, 3310L, 2010L, 3930L, 5060L)
        for ((i, v) in target.withIndex()) {
            val sheet = (st(vm).sheet as Sheet.Length).s
            assertTrue(sheet.target is LengthTarget.Wall)
            assertTrue(sheet.title.startsWith("Стена ${i + 1} из 6"))
            if (i == 2) shot(vm, "04_length_input")
            vm.submitLength(v, next = +1)
        }
        val doc = st(vm).doc
        val lens = doc.roomWalls(doc.rooms.single()).map { doc.wallLength(it) }
        target.forEachIndexed { i, v -> assertEquals("стена $i", v.toDouble(), lens[i], 0.1) }
        val report = st(vm).reports.getValue(room.id)
        assertEquals(0.0, report.closure!!.magnitude, 0.5)
        assertTrue(report.status != RoomStatus.CONFLICT)
        assertEquals(null, st(vm).sheet)

        // высота помещения
        vm.openRoomProps(room.id)
        vm.saveRoomProps(room.id, "Кухня-гостиная", 2710)
        assertEquals(2710.0, st(vm).doc.rooms.single().height!!.valueMm, 0.0)

        // 4. дверь и окно
        val walls = st(vm).doc.roomWalls(st(vm).doc.rooms.single())
        vm.selectTool(Tool.OPENING)
        val w0 = walls[0]
        val a0 = st(vm).doc.pos(w0.startId); val b0 = st(vm).doc.pos(w0.endId)
        vm.onTap(a0 + (b0 - a0) * 0.5, tol)
        var sheet = st(vm).sheet as Sheet.OpeningEdit
        vm.saveOpening(sheet.opening, true, OpeningType.WINDOW, offset = 2500, width = 1500, height = 1450, sill = 850, fromEnd = false, swingInside = true, hingeAtFar = false)
        val w5 = walls[5]
        val a5 = st(vm).doc.pos(w5.startId); val b5 = st(vm).doc.pos(w5.endId)
        vm.onTap(a5 + (b5 - a5) * 0.3, tol)
        sheet = st(vm).sheet as Sheet.OpeningEdit
        shot(vm, "05_opening_panel")
        vm.saveOpening(sheet.opening, true, OpeningType.DOOR, offset = 400, width = 900, height = 2100, sill = null, fromEnd = false, swingInside = true, hingeAtFar = false)
        assertEquals(2, st(vm).doc.openings.size)

        // контрольная диагональ (верная)
        vm.selectTool(Tool.MEASURE)
        val ids = st(vm).doc.rooms.single().vertexIds
        vm.onTap(st(vm).doc.pos(ids[0]), tol)
        vm.onTap(st(vm).doc.pos(ids[2]), tol)
        val diag = Math.round(Math.hypot(7240.0, 3050.0))
        vm.submitLength(diag)
        assertEquals(1, st(vm).doc.dimensions.size)

        // заметка
        vm.selectTool(Tool.NOTE)
        vm.saveNote(null, 4500.0, 1500.0, "Радиатор под окном")

        vm.selectTool(Tool.EDIT)
        vm.requestFit()
        shot(vm, "06_plan_with_dimensions")
        vm.onTap(st(vm).doc.pos(st(vm).doc.walls[1].startId) * 0.5 + st(vm).doc.pos(st(vm).doc.walls[1].endId) * 0.5, tol)
        assertTrue(st(vm).selection is Selection.Wall)
        shot(vm, "07_wall_selected")

        // 5. сохранение и экспорт
        vm.saveNow(forceRevision = true)
        val saved = env.repo.loadPlan(planId)!!
        assertEquals(st(vm).doc, saved.decoded.doc)
        assertTrue(env.repo.revisionCount(planId) >= 1)

        val info = SheetInfo("ЖК «Северный», кв. 47", "г. Пермь, ул. Ленина, 12", LocalDate.of(2026, 12, 13), "Этаж 1 — кухня-гостиная")
        // PdfDocument — нативный класс; в Robolectric он не реализован («document is closed»).
        // На устройстве PDF рисуется теми же вызовами drawSheet, что и растр ниже.
        runCatching { Exporter.exportPdf(env.context, st(vm).doc, info) }
            .onSuccess { it.copyTo(File(TestEnv.outDir, "08_export.pdf"), overwrite = true) }
            .onFailure { assertTrue(it.message.orEmpty().contains("closed")) }
        val bmp = Exporter.renderBitmap(st(vm).doc, info, k = 2.5f)
        FileOutputStream(File(TestEnv.outDir, "08_export_sheet.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val png = Exporter.exportPng(env.context, st(vm).doc, info)
        assertTrue(png.length() > 10_000)
        val json = Exporter.jsonText(st(vm).doc, info, 0)
        assertTrue(json.contains("\"format\": \"obmer-plan\""))
        File(TestEnv.outDir, "08_export.json").writeText(json)
        // JSON документа читается обратно
        val back = PlanJson.json.parseToJsonElement(json)
        assertNotNull(back)

        // экран панели экспорта
        vm.openSheet(Sheet.Export)
        shot(vm, "09_export_panel")
        vm.closeSheet()

        // тема «Подвал»
        env.settings = AppSettings(theme = ru.obmer.sketch.ui.settings.FieldTheme.BASEMENT)
    }

    @Test
    fun basementTheme() {
        env.settings = AppSettings(theme = ru.obmer.sketch.ui.settings.FieldTheme.BASEMENT)
        val projectId = runBlocking { env.repo.createProject("Подвал", "", LocalDate.of(2026, 1, 1), "") }
        val planId = runBlocking { env.repo.createPlan(projectId, "Техподполье") }
        val vm = env.editor(planId)
        for (p in listOf(Vec2(0.0, 0.0), Vec2(4000.0, 0.0), Vec2(4000.0, 3000.0), Vec2(0.0, 3000.0))) vm.placePoint(p, 100.0)
        vm.closeContour()
        val rid = st(vm).doc.rooms.single().id
        vm.startMeasuringRoom(rid)
        vm.submitLength(5200, +1)
        vm.submitLength(3800, +1)
        vm.closeSheet()
        // конфликтная диагональ
        vm.selectTool(Tool.MEASURE)
        val ids = st(vm).doc.rooms.single().vertexIds
        vm.onTap(st(vm).doc.pos(ids[0]), 100.0)
        vm.onTap(st(vm).doc.pos(ids[2]), 100.0)
        vm.submitLength(6500)
        vm.selectTool(Tool.EDIT)
        vm.requestFit()
        setContent(vm)
        shot(vm, "13_basement_theme")
    }

    @Test
    fun undoRedoAndDelete() {
        val projectId = runBlocking { env.repo.createProject("Тест", "", LocalDate.of(2026, 1, 1), "") }
        val planId = runBlocking { env.repo.createPlan(projectId, "План") }
        val vm = env.editor(planId)
        for (p in listOf(Vec2(0.0, 0.0), Vec2(4000.0, 0.0), Vec2(4000.0, 3000.0), Vec2(0.0, 3000.0))) vm.placePoint(p, 100.0)
        vm.closeContour()
        assertTrue(st(vm).doc.rooms.single().closed)
        vm.undo()
        assertTrue(!st(vm).doc.rooms.single().closed)
        vm.redo()
        assertTrue(st(vm).doc.rooms.single().closed)
        vm.selectTool(Tool.EDIT)
        vm.onTap(Vec2(2000.0, 1500.0), 100.0)
        assertTrue(st(vm).selection is Selection.Room)
        vm.deleteSelection()
        assertTrue(st(vm).doc.rooms.isEmpty())
        assertTrue(st(vm).message!!.undoable)
        vm.undo()
        assertEquals(1, st(vm).doc.rooms.size)
    }

    @Test
    fun suspiciousValueNeedsConfirmation() {
        val projectId = runBlocking { env.repo.createProject("Тест", "", LocalDate.of(2026, 1, 1), "") }
        val planId = runBlocking { env.repo.createPlan(projectId, "План") }
        val vm = env.editor(planId)
        for (p in listOf(Vec2(0.0, 0.0), Vec2(4000.0, 0.0), Vec2(4000.0, 3000.0), Vec2(0.0, 3000.0))) vm.placePoint(p, 100.0)
        vm.closeContour()
        val rid = st(vm).doc.rooms.single().id
        vm.startMeasuringRoom(rid)
        val s1 = (st(vm).sheet as Sheet.Length).s
        // первый размер — эскиз не в масштабе, сравнивать не с чем
        assertTrue(!vm.isSuspicious(s1, 400))
        vm.submitLength(4000, +1)
        val s2 = (st(vm).sheet as Sheet.Length).s
        assertTrue(vm.isSuspicious(s2, 300))   // вместо 3000
        assertTrue(!vm.isSuspicious(s2, 3100))
    }

    @Test
    fun dragVertexKeepsMeasurements() {
        val projectId = runBlocking { env.repo.createProject("Тест", "", LocalDate.of(2026, 1, 1), "") }
        val planId = runBlocking { env.repo.createPlan(projectId, "План") }
        val vm = env.editor(planId)
        for (p in listOf(Vec2(0.0, 0.0), Vec2(4000.0, 0.0), Vec2(4000.0, 3000.0), Vec2(0.0, 3000.0))) vm.placePoint(p, 100.0)
        vm.closeContour()
        val rid = st(vm).doc.rooms.single().id
        vm.startMeasuringRoom(rid)
        vm.submitLength(5000, +1)
        vm.closeSheet()
        vm.selectTool(Tool.EDIT)
        val v = st(vm).doc.rooms.single().vertexIds[2]
        val p = st(vm).doc.pos(v)
        vm.onTap(p, 100.0)
        assertTrue(st(vm).selection is Selection.Vertex)
        assertTrue(vm.canDragAt(p, 100.0))
        vm.dragStart(p)
        vm.dragTo(p + Vec2(500.0, 500.0), 50.0)
        assertNotNull(st(vm).preview)
        vm.dragEnd(p + Vec2(500.0, 500.0), 50.0)
        val doc = st(vm).doc
        val w0 = doc.roomWalls(doc.rooms.single())[0]
        assertEquals(5000.0, doc.wallLength(w0), 0.2)
    }
}
