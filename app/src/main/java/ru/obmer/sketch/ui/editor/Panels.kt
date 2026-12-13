package ru.obmer.sketch.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ru.obmer.geometry.model.Opening
import ru.obmer.geometry.model.OpeningType
import ru.obmer.sketch.ui.settings.AppSettings
import ru.obmer.sketch.ui.settings.FieldTheme
import kotlin.math.roundToLong

/** Общая обёртка нижней панели. */
@Composable
fun BottomPanel(title: String, onClose: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Закрыть") }
            }
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { content() }
        }
    }
}

@Composable
fun MmField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(6)) },
        label = { Text(label) },
        suffix = { Text("мм") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = modifier,
    )
}

private fun Long?.str() = this?.toString() ?: ""

/** Параметры проёма. */
@Composable
fun OpeningPanel(
    opening: Opening,
    isNew: Boolean,
    wallLengthMm: Double,
    onSave: (type: OpeningType, offset: Long?, width: Long?, height: Long?, sill: Long?, fromEnd: Boolean, swingInside: Boolean, hingeAtFar: Boolean) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var type by remember(opening) { mutableStateOf(opening.type) }
    var offset by remember(opening) { mutableStateOf(opening.offset?.valueMm?.roundToLong().str()) }
    var width by remember(opening) { mutableStateOf(opening.width?.valueMm?.roundToLong().str()) }
    var height by remember(opening) { mutableStateOf(opening.height?.valueMm?.roundToLong().str()) }
    var sill by remember(opening) { mutableStateOf(opening.sill?.valueMm?.roundToLong().str()) }
    var fromEnd by remember(opening) { mutableStateOf(opening.fromEnd) }
    var swingInside by remember(opening) { mutableStateOf(opening.swingInside) }
    var hingeAtFar by remember(opening) { mutableStateOf(opening.hingeAtFar) }
    BottomPanel(if (isNew) "Новый проём" else "Проём", onClose, modifier) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val types = listOf(OpeningType.DOOR to "Дверь", OpeningType.WINDOW to "Окно", OpeningType.OPENING to "Проём")
            types.forEachIndexed { i, (t, label) ->
                SegmentedButton(selected = type == t, onClick = { type = t }, shape = SegmentedButtonDefaults.itemShape(i, types.size)) { Text(label) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MmField("Ширина", width, { width = it }, Modifier.weight(1f))
            MmField("Высота", height, { height = it }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            val presets = if (type == OpeningType.WINDOW) listOf(600L, 900L, 1200L, 1500L) else listOf(700L, 800L, 900L, 1200L)
            for (p in presets) FilterChip(selected = width == p.toString(), onClick = { width = p.toString() }, label = { Text("$p") })
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            MmField("Отступ от угла", offset, { offset = it }, Modifier.weight(1f))
            if (type != OpeningType.DOOR) MmField("Подоконник", sill, { sill = it }, Modifier.weight(1f))
        }
        Text("Отступ отсчитывается от:", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = !fromEnd, onClick = { fromEnd = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("начала стены") }
            SegmentedButton(selected = fromEnd, onClick = { fromEnd = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("конца стены") }
        }
        val o = offset.toLongOrNull(); val w = width.toLongOrNull()
        if (o != null && w != null) {
            val other = wallLengthMm - o - w
            Text(
                "Длина стены ${wallLengthMm.roundToLong()} мм · до другого угла ${other.roundToLong()} мм",
                color = if (other < -3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (type == OpeningType.DOOR) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                Text("Открывается внутрь помещения", Modifier.weight(1f))
                Switch(checked = swingInside, onCheckedChange = { swingInside = it })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Петли у дальнего края", Modifier.weight(1f))
                Switch(checked = hingeAtFar, onCheckedChange = { hingeAtFar = it })
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!isNew) {
                TextButton(onClick = onDelete) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.width(16.dp))
            Button(onClick = {
                onSave(type, offset.toLongOrNull(), width.toLongOrNull(), height.toLongOrNull(), sill.toLongOrNull(), fromEnd, swingInside, hingeAtFar)
            }, modifier = Modifier.height(52.dp)) { Text("Сохранить") }
        }
    }
}

@Composable
fun RoomPropsPanel(name: String, heightMm: Long?, onSave: (String, Long?) -> Unit, onMeasure: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var n by remember(name) { mutableStateOf(name) }
    var h by remember(heightMm) { mutableStateOf(heightMm.str()) }
    BottomPanel("Помещение", onClose, modifier) {
        OutlinedTextField(n, { n = it }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        MmField("Высота (пол — потолок)", h, { h = it }, Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onMeasure, modifier = Modifier.height(52.dp)) { Text("Ввести размеры стен") }
            Spacer(Modifier.weight(1f))
            Button(onClick = { onSave(n, h.toLongOrNull()) }, modifier = Modifier.height(52.dp)) { Text("Сохранить") }
        }
    }
}

@Composable
fun NotePanel(isNew: Boolean, text: String, onSave: (String) -> Unit, onDelete: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var t by remember(text) { mutableStateOf(text) }
    BottomPanel(if (isNew) "Новая заметка" else "Заметка", onClose, modifier) {
        OutlinedTextField(t, { t = it }, label = { Text("Текст") }, minLines = 2, maxLines = 5, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!isNew) TextButton(onClick = onDelete) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.weight(1f))
            Button(onClick = { onSave(t) }, modifier = Modifier.height(52.dp)) { Text("Сохранить") }
        }
    }
}

@Composable
fun ExportPanel(onPdf: () -> Unit, onPng: () -> Unit, onJson: () -> Unit, onClose: () -> Unit, busy: Boolean, modifier: Modifier = Modifier) {
    BottomPanel("Экспорт и отправка", onClose, modifier) {
        Text("Файл будет создан и открыто меню «Поделиться».", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        ExportButton(Icons.Filled.PictureAsPdf, "PDF — чертёж A4 с размерами", !busy, onPdf)
        ExportButton(Icons.Filled.Image, "PNG — изображение чертежа", !busy, onPng)
        ExportButton(Icons.Filled.DataObject, "JSON — данные плана", !busy, onJson)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ExportButton(icon: ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().height(60.dp).padding(vertical = 4.dp)) {
        Icon(icon, null); Spacer(Modifier.width(12.dp)); Text(text, Modifier.weight(1f))
    }
}

@Composable
fun SettingsPanel(settings: AppSettings, onChange: ((AppSettings) -> AppSettings) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    BottomPanel("Привязки и вид", onClose, modifier) {
        SwitchRow("К существующим точкам и выравнивание", settings.snapPoints) { v -> onChange { it.copy(snapPoints = v) } }
        SwitchRow("К углам 0° / 45° / 90°", settings.snapAngles) { v -> onChange { it.copy(snapAngles = v) } }
        SwitchRow("К сетке ${settings.gridStepMm} мм", settings.snapGrid) { v -> onChange { it.copy(snapGrid = v) } }
        Text("Тема", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            SegmentedButton(selected = settings.theme == FieldTheme.SUN, onClick = { onChange { it.copy(theme = FieldTheme.SUN) } }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("☀ Солнце") }
            SegmentedButton(selected = settings.theme == FieldTheme.BASEMENT, onClick = { onChange { it.copy(theme = FieldTheme.BASEMENT) } }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("☾ Подвал") }
        }
    }
}

@Composable
private fun SwitchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Text(text, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
