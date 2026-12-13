package ru.obmer.sketch.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoorFront
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Hexagon
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Polyline
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.StickyNote2
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.obmer.geometry.Vec2
import ru.obmer.sketch.editor.EditorUiState
import ru.obmer.sketch.editor.EditorViewModel
import ru.obmer.sketch.editor.Selection
import ru.obmer.sketch.editor.Sheet
import ru.obmer.sketch.editor.Tool
import ru.obmer.sketch.render.Highlight
import ru.obmer.sketch.render.PlanRenderer
import ru.obmer.sketch.render.PlanStyle
import ru.obmer.sketch.render.ViewTransform
import ru.obmer.sketch.ui.settings.AppSettings
import ru.obmer.sketch.ui.settings.FieldTheme
import kotlin.math.max

/** Действия экрана редактора, не относящиеся к холсту. */
data class EditorCallbacks(
    val onBack: () -> Unit,
    val onExportPdf: () -> Unit,
    val onExportPng: () -> Unit,
    val onExportJson: () -> Unit,
    val onSettingsChange: ((AppSettings) -> AppSettings) -> Unit,
)

@Composable
fun EditorScreen(vm: EditorViewModel, state: EditorUiState, settings: AppSettings, callbacks: EditorCallbacks, exportBusy: Boolean = false) {
    val density = LocalDensity.current
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var vt by remember { mutableStateOf(ViewTransform()) }
    val snackbar = remember { SnackbarHostState() }
    val view = LocalView.current
    val fontScale = LocalConfiguration.current.fontScale.coerceIn(1f, 1.4f)
    val style = remember(settings.theme, density.density, fontScale) {
        if (settings.theme == FieldTheme.BASEMENT) PlanStyle.basement(density.density, fontScale) else PlanStyle.sun(density.density, fontScale)
    }

    // экран не гаснет, пока открыт редактор
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    fun fit() {
        val b = PlanRenderer.bounds(state.shownDoc)
        if (canvasSize.width == 0) return
        val pad = 64 * density.density
        vt = if (b == null) ViewTransform(canvasSize.width / 8000f, canvasSize.width / 2f, canvasSize.height / 2f)
        else ViewTransform.fit(b[0], b[1], b[2], b[3], canvasSize.width.toFloat(), canvasSize.height.toFloat(), pad)
    }

    LaunchedEffect(state.fitRequest, canvasSize) { fit() }

    // последовательный ввод: вид наводится на помещение текущей стены (холст уже уменьшен панелью),
    // сама стена подсвечена, остальные приглушены
    LaunchedEffect(state.focusWallId, canvasSize) {
        val id = state.focusWallId ?: return@LaunchedEffect
        val room = state.doc.roomOfWall(id) ?: return@LaunchedEffect
        if (canvasSize.width == 0) return@LaunchedEffect
        val poly = state.doc.roomPolygon(room)
        val t = state.doc.defaultWallThicknessMm
        val chip = 64 * density.density
        val pad = 48 * density.density
        val f = ViewTransform.fit(poly.minOf { it.x } - t, poly.minOf { it.y } - t, poly.maxOf { it.x } + t, poly.maxOf { it.y } + t,
            canvasSize.width.toFloat(), canvasSize.height - chip, pad)
        vt = f.copy(ty = f.ty + chip)
    }

    LaunchedEffect(state.message?.id) {
        val m = state.message ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(
            message = m.text,
            actionLabel = if (m.undoable) "Отменить" else null,
            duration = if (m.undoable || m.isError) SnackbarDuration.Long else SnackbarDuration.Short,
            withDismissAction = !m.undoable,
        )
        if (r == SnackbarResult.ActionPerformed) vm.undo()
        vm.messageShown(m.id)
    }

    BackHandler {
        when {
            state.sheet != null -> vm.closeSheet()
            state.selection != null || state.pendingVertexId != null -> vm.clearSelection()
            state.drawingRoomId != null -> vm.finishChain()
            else -> callbacks.onBack()
        }
    }

    val hl = Highlight(
        selectedVertexId = (state.selection as? Selection.Vertex)?.id,
        selectedWallId = (state.selection as? Selection.Wall)?.id,
        selectedRoomId = (state.selection as? Selection.Room)?.id,
        selectedOpeningId = (state.selection as? Selection.Opening)?.id,
        selectedDimensionId = (state.selection as? Selection.Dimension)?.id,
        selectedNoteId = (state.selection as? Selection.Note)?.id,
        currentWallId = state.focusWallId ?: (state.sheet as? Sheet.OpeningEdit)?.opening?.wallId,
        drawingRoomId = state.drawingRoomId,
        pendingVertexId = state.pendingVertexId,
        dimOthers = state.focusWallId != null,
    )

    val actions = remember(vm) {
        object : CanvasActions {
            override fun onTap(p: Vec2, tolMm: Double) = vm.onTap(p, tolMm)
            override fun onCursor(p: Vec2?, tolMm: Double) = vm.updateCursor(p, tolMm)
            override fun onPlace(p: Vec2, tolMm: Double) = vm.placePoint(p, tolMm)
            override fun canDrag(p: Vec2, tolMm: Double) = vm.canDragAt(p, tolMm)
            override fun dragUsesOffset() = vm.state.value.selection is Selection.Vertex
            override fun onDragStart(p: Vec2) = vm.dragStart(p)
            override fun onDrag(p: Vec2, tolMm: Double) = vm.dragTo(p, tolMm)
            override fun onDragEnd(p: Vec2, tolMm: Double) = vm.dragEnd(p, tolMm)
            override fun onDragCancel() = vm.dragCancel()
        }
    }

    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars)
    ) {
        TopBar(state, callbacks.onBack, onExport = { vm.openSheet(Sheet.Export) }, onSettings = { vm.openSheet(Sheet.Snaps) })
        Box(Modifier.weight(1f).fillMaxWidth()) {
            PlanCanvas(
                doc = state.shownDoc,
                vt = vt,
                onTransform = { vt = it },
                style = style,
                highlight = hl,
                reports = state.reports,
                mode = if (state.tool == Tool.WALLS && state.sheet == null && !state.readOnly) TouchMode.DRAW else TouchMode.EDIT,
                cursor = state.cursor,
                actions = actions,
                modifier = Modifier.fillMaxSize().onSizeChanged { canvasSize = it },
            )
            if (state.doc.isEmpty() && state.tool == Tool.WALLS && state.cursor == null) {
                EmptyHint(Modifier.align(Alignment.Center))
            }
            state.statusText()?.let { text ->
                StatusChip(text, state.statusIsConflict, Modifier.align(Alignment.TopStart).padding(8.dp)) {
                    state.statusRoomId?.let { vm.startMeasuringRoom(it) }
                }
            }
            if (state.sheet == null) {
                Column(Modifier.align(Alignment.BottomEnd).padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallFloatingActionButton(onClick = { val c = canvasSize; vt = vt.zoom(1.5f, c.width / 2f, c.height / 2f) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Add, "Крупнее") }
                    SmallFloatingActionButton(onClick = { val c = canvasSize; vt = vt.zoom(1 / 1.5f, c.width / 2f, c.height / 2f) }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Remove, "Мельче") }
                    SmallFloatingActionButton(onClick = { fit() }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.FitScreen, "Вписать в экран") }
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
        }
        when (val sh = state.sheet) {
            is Sheet.Length -> LengthInputPanel(
                sheet = sh.s,
                sourceName = "вручную",
                isSuspicious = { vm.isSuspicious(sh.s, it) },
                onSubmit = { v, next -> vm.submitLength(v, next) },
                onClose = { vm.closeSheet() },
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
            )
            is Sheet.OpeningEdit -> OpeningPanel(
                sh.opening, sh.isNew, sh.wallLengthMm,
                onSave = { t, o, w, h, s, fe, si, hf -> vm.saveOpening(sh.opening, sh.isNew, t, o, w, h, s, fe, si, hf) },
                onDelete = { vm.deleteOpening(sh.opening.id) },
                onClose = { vm.closeSheet() },
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
            )
            is Sheet.RoomProps -> RoomPropsPanel(sh.name, sh.heightMm,
                onSave = { n, h -> vm.saveRoomProps(sh.roomId, n, h) },
                onMeasure = { vm.closeSheet(); vm.startMeasuringRoom(sh.roomId) },
                onClose = { vm.closeSheet() },
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars))
            is Sheet.NoteEdit -> NotePanel(sh.noteId == null, sh.text,
                onSave = { vm.saveNote(sh.noteId, sh.x, sh.y, it) },
                onDelete = { vm.saveNote(sh.noteId, sh.x, sh.y, "") },
                onClose = { vm.closeSheet() },
                modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars))
            Sheet.Export -> ExportPanel(callbacks.onExportPdf, callbacks.onExportPng, callbacks.onExportJson, { vm.closeSheet() }, exportBusy,
                Modifier.windowInsetsPadding(WindowInsets.navigationBars))
            Sheet.Snaps -> SettingsPanel(settings, callbacks.onSettingsChange, { vm.closeSheet() }, Modifier.windowInsetsPadding(WindowInsets.navigationBars))
            null -> {
                ContextBar(state, vm)
                ToolBar(state.tool, state.readOnly) { vm.selectTool(it) }
            }
        }
    }
}

@Composable
private fun TopBar(state: EditorUiState, onBack: () -> Unit, onExport: () -> Unit, onSettings: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.size(56.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
            Column(Modifier.weight(1f)) {
                Text(state.planName.ifBlank { "План" }, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    state.projectName + if (state.readOnly) " · только просмотр" else "",
                    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f),
                )
            }
            if (state.saved) Icon(Icons.Filled.CloudDone, "Сохранено", Modifier.padding(horizontal = 4.dp).size(20.dp))
            IconButton(onClick = onSettings, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Tune, "Привязки и вид") }
            IconButton(onClick = onExport, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.IosShare, "Экспорт") }
        }
    }
}

@Composable
private fun EmptyHint(modifier: Modifier) {
    Surface(modifier.padding(32.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f), tonalElevation = 2.dp) {
        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Filled.TouchApp, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Рисуйте стены", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.padding(top = 8.dp))
            Text(
                "Коснитесь и ведите палец — точка встанет под перекрестием над пальцем. " +
                    "Короткий тап ставит точку прямо в месте касания. Масштаб — двумя пальцами.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun StatusChip(text: String, conflict: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (conflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        contentColor = if (conflict) Color.White else MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp, shadowElevation = 2.dp,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (conflict) { Icon(Icons.Filled.Warning, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)) }
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 2)
        }
    }
}

/** Контекстная строка: undo/redo всегда слева внизу (досягаемость большим пальцем) + действия режима. */
@Composable
private fun ContextBar(state: EditorUiState, vm: EditorViewModel) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
        Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::undo, enabled = state.canUndo, modifier = Modifier.size(56.dp)) { Icon(Icons.AutoMirrored.Filled.Undo, "Отменить", Modifier.size(28.dp)) }
            IconButton(onClick = vm::redo, enabled = state.canRedo, modifier = Modifier.size(56.dp)) { Icon(Icons.AutoMirrored.Filled.Redo, "Повторить", Modifier.size(28.dp)) }
            Spacer(Modifier.width(8.dp))
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ContextActions(state, vm)
            }
        }
    }
}

@Composable
private fun ContextActions(state: EditorUiState, vm: EditorViewModel) {
    val offer = state.offerMeasureRoomId
    when {
        state.readOnly -> Hint("Только просмотр")
        offer != null && state.tool == Tool.WALLS && state.drawingRoomId == null ->
            Button(onClick = { vm.startMeasuringRoom(offer) }, modifier = Modifier.height(48.dp)) { Icon(Icons.Filled.Straighten, null); Text(" Ввести размеры") }
        state.tool == Tool.WALLS -> {
            val room = state.drawingRoomId?.let { state.doc.room(it) }
            if (room == null) Hint("Поставьте первую точку")
            else {
                if (room.vertexIds.size >= 3) Button(onClick = vm::closeContour, modifier = Modifier.height(48.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Icon(Icons.Filled.Hexagon, null); Text(" Замкнуть") }
                OutlinedButton(onClick = vm::finishChain, modifier = Modifier.height(48.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Icon(Icons.Filled.Check, null); Text(" Готово") }
                OutlinedButton(onClick = vm::removeLastPoint, modifier = Modifier.height(48.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp)) { Icon(Icons.AutoMirrored.Filled.Backspace, "Убрать последнюю точку") }
            }
        }
        state.tool == Tool.EDIT -> when (val sel = state.selection) {
            null -> Hint("Коснитесь элемента, чтобы выбрать")
            is Selection.Wall -> {
                Button(onClick = vm::editSelection, modifier = Modifier.height(48.dp)) { Icon(Icons.Filled.Straighten, null); Text(" Размер") }
                OutlinedButton(onClick = vm::splitSelectedWall, modifier = Modifier.height(48.dp)) { Icon(Icons.Filled.CallSplit, null); Text(" Точка") }
                Spacer(Modifier.width(12.dp))
                DeleteButton(vm)
            }
            is Selection.Vertex -> {
                Hint("Тяните точку")
                val room = state.doc.roomOfVertex(sel.id)
                if (room != null && !room.closed && room.vertexIds.last() == sel.id) OutlinedButton(onClick = vm::continueChain, modifier = Modifier.height(48.dp)) { Text("Продолжить") }
                Spacer(Modifier.width(12.dp))
                DeleteButton(vm)
            }
            is Selection.Room -> {
                Button(onClick = vm::editSelection, modifier = Modifier.height(48.dp)) { Icon(Icons.Filled.Edit, null); Text(" Свойства") }
                OutlinedButton(onClick = { vm.startMeasuringRoom(sel.id) }, modifier = Modifier.height(48.dp)) { Text("Размеры") }
                Spacer(Modifier.width(12.dp))
                DeleteButton(vm)
            }
            else -> {
                Button(onClick = vm::editSelection, modifier = Modifier.height(48.dp)) { Icon(Icons.Filled.Edit, null); Text(" Изменить") }
                Spacer(Modifier.width(12.dp))
                DeleteButton(vm)
            }
        }
        state.tool == Tool.MEASURE -> Hint(if (state.pendingVertexId != null) "Выберите вторую точку диагонали" else "Стена — длина · две точки — диагональ · внутри — высота")
        state.tool == Tool.OPENING -> Hint("Коснитесь стены, чтобы добавить дверь или окно")
        state.tool == Tool.NOTE -> Hint("Коснитесь места для заметки")
    }
}

@Composable
private fun DeleteButton(vm: EditorViewModel) {
    OutlinedButton(onClick = vm::deleteSelection, modifier = Modifier.height(48.dp)) {
        Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error); Text(" Удалить", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
}

@Composable
private fun ToolBar(tool: Tool, readOnly: Boolean, onSelect: (Tool) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).height(76.dp).padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ToolButton(Tool.EDIT, Icons.Filled.TouchApp, tool, true, onSelect)
            ToolButton(Tool.WALLS, Icons.Filled.Polyline, tool, !readOnly, onSelect)
            ToolButton(Tool.MEASURE, Icons.Filled.Straighten, tool, !readOnly, onSelect)
            ToolButton(Tool.OPENING, Icons.Filled.DoorFront, tool, !readOnly, onSelect)
            ToolButton(Tool.NOTE, Icons.Filled.StickyNote2, tool, !readOnly, onSelect)
        }
    }
}

@Composable
private fun RowScope.ToolButton(t: Tool, icon: ImageVector, current: Tool, enabled: Boolean, onSelect: (Tool) -> Unit) {
    val selected = t == current
    val colors = if (selected) androidx.compose.material3.ButtonDefaults.buttonColors() else androidx.compose.material3.ButtonDefaults.filledTonalButtonColors()
    FilledTonalButton(
        onClick = { onSelect(t) }, enabled = enabled, colors = colors,
        modifier = Modifier.weight(1f).fillMaxSize(), shape = RoundedCornerShape(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(26.dp))
            Text(t.title, fontSize = 12.sp, maxLines = 1)
        }
    }
}
