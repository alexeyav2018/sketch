package ru.designer.converter.ui

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import ru.designer.converter.Category
import ru.designer.converter.Converter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConverterScreen() {
    var categoryIndex by rememberSaveable { mutableIntStateOf(0) }
    var unitIndex by rememberSaveable { mutableIntStateOf(0) }
    var input by rememberSaveable { mutableStateOf("1") }

    val category = Category.entries[categoryIndex]
    val unit = category.units[unitIndex.coerceIn(category.units.indices)]
    val value = Converter.parse(input)

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Конвертер единиц для проектировщика") })
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            PrimaryScrollableTabRow(selectedTabIndex = categoryIndex, edgePadding = 16.dp) {
                Category.entries.forEachIndexed { i, c ->
                    Tab(
                        selected = i == categoryIndex,
                        onClick = {
                            categoryIndex = i
                            unitIndex = 0
                        },
                        text = { Text(c.title) },
                    )
                }
            }

            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("Значение") },
                    suffix = { Text(unit.symbol) },
                    singleLine = true,
                    isError = input.isNotBlank() && value == null,
                    supportingText = {
                        if (input.isNotBlank() && value == null) Text("Введите число, например 12,5")
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Исходная единица", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    category.units.forEachIndexed { i, u ->
                        FilterChip(
                            selected = u == unit,
                            onClick = { unitIndex = i },
                            label = { Text(u.symbol) },
                        )
                    }
                }

                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        Text(
                            "Результат",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        val others = category.units.filter { it != unit }
                        others.forEachIndexed { i, target ->
                            if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = value?.let { Converter.format(Converter.convert(it, unit, target)) } ?: "—",
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    target.symbol,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }

                if (value != null) {
                    TextButton(
                        onClick = { input = "" },
                        modifier = Modifier.align(Alignment.End),
                    ) { Text("Очистить") }
                }

                Text(
                    "Принято: 1 кгс = 9,80665 Н (стандартное ускорение свободного падения).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Preview(showBackground = true, locale = "ru")
@Composable
private fun ConverterScreenPreview() {
    ConverterTheme { ConverterScreen() }
}
