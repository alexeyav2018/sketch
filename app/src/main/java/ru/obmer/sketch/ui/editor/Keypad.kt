package ru.obmer.sketch.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.filled.Close
import ru.obmer.sketch.editor.LengthSheet
import ru.obmer.sketch.ui.theme.KeypadDigitStyle

/**
 * Ввод размера: собственная крупная цифровая клавиатура (работа в перчатках), только мм без запятой.
 * В последовательном режиме «Далее →» подтверждает ввод и переходит к следующей стене.
 */
@Composable
fun LengthInputPanel(
    sheet: LengthSheet,
    sourceName: String,
    isSuspicious: (Long) -> Boolean,
    onSubmit: (value: Long?, next: Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember(sheet) { mutableStateOf(sheet.initialMm?.toString() ?: "") }
    var warned by remember(sheet) { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(text) { warned = false }

    fun submit(next: Int) {
        val v = text.toLongOrNull()
        if (v == null) {
            // пустое поле: ничего не меняем (сброс — только явной кнопкой «Сбросить»)
            onSubmit(sheet.initialMm, next)
            return
        }
        if (v <= 0) return
        if (!warned && isSuspicious(v)) { warned = true; return }
        onSubmit(v, next)
    }

    Surface(modifier = modifier.fillMaxWidth(), tonalElevation = 3.dp, shadowElevation = 8.dp, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(sheet.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${sheet.hint} · $sourceName", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onClose, modifier = Modifier.height(48.dp)) { Icon(Icons.Filled.Close, "Закрыть") }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                Text(
                    text = if (text.isEmpty()) "—" else text,
                    fontSize = 36.sp, fontWeight = FontWeight.Bold,
                    color = if (text.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f), textAlign = TextAlign.End,
                )
                Text(" мм", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (warned) {
                Text(
                    "Значение сильно отличается от нарисованного. Проверьте и нажмите ещё раз.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("C", "0", "⌫"))
                    for (r in rows) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (k in r) {
                                KeyButton(k) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    text = when (k) {
                                        "C" -> ""
                                        "⌫" -> text.dropLast(1)
                                        else -> if (text.length >= 6) text else (text + k).trimStart('0')
                                    }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.weight(1.3f).height(58.dp * 4 + 6.dp * 3), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (sheet.sequence) {
                        OutlinedButton(onClick = { submit(-1) }, modifier = Modifier.fillMaxWidth().height(58.dp), contentPadding = ButtonDefaults.TextButtonContentPadding) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, null); Text(" Назад")
                        }
                        FilledTonalButton(onClick = { submit(0) }, modifier = Modifier.fillMaxWidth().height(58.dp), contentPadding = ButtonDefaults.TextButtonContentPadding) {
                            Text("Готово")
                        }
                        Button(
                            onClick = { submit(+1) },
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.AutoMirrored.Filled.ArrowForward, null)
                                Text(if (text.isEmpty()) "Пропустить" else "Далее", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        if (sheet.initialMm != null) {
                            OutlinedButton(onClick = { onSubmit(null, 0) }, modifier = Modifier.fillMaxWidth().height(58.dp), contentPadding = ButtonDefaults.TextButtonContentPadding) {
                                Text("Сбросить", color = MaterialTheme.colorScheme.error)
                            }
                        }
                        Button(onClick = { submit(0) }, modifier = Modifier.fillMaxWidth().weight(1f), shape = RoundedCornerShape(12.dp)) {
                            Text("Готово", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.KeyButton(label: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.weight(1f).height(58.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = ButtonDefaults.TextButtonContentPadding,
    ) {
        if (label == "⌫") Icon(Icons.AutoMirrored.Filled.Backspace, "Стереть")
        else Text(label, style = KeypadDigitStyle)
    }
}

@Suppress("unused")
private fun Modifier.fillHeight() = this.fillMaxHeight()
