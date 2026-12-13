package ru.obmer.sketch.ui.projects

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.obmer.sketch.data.PlanSummary
import ru.obmer.sketch.data.ProjectEntity
import ru.obmer.sketch.data.ProjectWithCount
import java.time.LocalDate

private fun plansWord(n: Int): String {
    val m10 = n % 10; val m100 = n % 100
    return when {
        m10 == 1 && m100 != 11 -> "план"
        m10 in 2..4 && m100 !in 12..14 -> "плана"
        else -> "планов"
    }
}

/** Действия списка объектов. */
data class ProjectsActions(
    val onOpen: (String) -> Unit,
    val onCreate: (String, String, LocalDate, String) -> Unit,
    val onUpdate: (String, String, String, LocalDate, String) -> Unit,
    val onDuplicate: (String) -> Unit,
    val onDelete: (String) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectsScreen(projects: List<ProjectWithCount>?, actions: ProjectsActions) {
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ProjectWithCount?>(null) }
    var deleting by remember { mutableStateOf<ProjectWithCount?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Объекты обмера", fontWeight = FontWeight.Bold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.primary, titleContentColor = MaterialTheme.colorScheme.onPrimary),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Новый объект") },
                modifier = Modifier.height(64.dp))
        },
    ) { pad ->
        when {
            projects == null -> Box(Modifier.fillMaxSize().padding(pad))
            projects.isEmpty() -> EmptyState(Modifier.padding(pad), Icons.Filled.Apartment, "Пока нет объектов",
                "Создайте объект — например, квартиру или здание, — затем добавьте в него планы этажей или помещений.")
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(projects, key = { it.id }) { p ->
                    ItemCard(
                        title = p.name,
                        lines = listOfNotNull(
                            p.address.takeIf { it.isNotBlank() },
                            LocalDate.ofEpochDay(p.dateEpochDay).format(RU_DATE) + " · ${p.planCount} ${plansWord(p.planCount)}",
                            p.note.takeIf { it.isNotBlank() },
                        ),
                        icon = Icons.Filled.Apartment,
                        onClick = { actions.onOpen(p.id) },
                        menu = listOf("Изменить" to { editing = p }, "Дублировать" to { actions.onDuplicate(p.id) }, "Удалить" to { deleting = p }),
                    )
                }
            }
        }
    }
    if (creating) ProjectDialog("Новый объект", onConfirm = { n, a, d, note -> creating = false; actions.onCreate(n, a, d, note) }, onDismiss = { creating = false })
    editing?.let { p ->
        ProjectDialog("Объект", p.name, p.address, LocalDate.ofEpochDay(p.dateEpochDay), p.note,
            onConfirm = { n, a, d, note -> editing = null; actions.onUpdate(p.id, n, a, d, note) }, onDismiss = { editing = null })
    }
    deleting?.let { p ->
        ConfirmDeleteDialog("Объект «${p.name}» и все его планы (${p.planCount}) будут удалены без возможности восстановления.",
            onConfirm = { deleting = null; actions.onDelete(p.id) }, onDismiss = { deleting = null })
    }
}

data class ProjectActions(
    val onBack: () -> Unit,
    val onOpenPlan: (String) -> Unit,
    val onCreatePlan: (String, Double) -> Unit,
    val onRename: (String, String) -> Unit,
    val onDuplicate: (String) -> Unit,
    val onDelete: (String) -> Unit,
    val onUpdateProject: (String, String, LocalDate, String) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectScreen(project: ProjectEntity?, plans: List<PlanSummary>?, actions: ProjectActions) {
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<PlanSummary?>(null) }
    var deleting by remember { mutableStateOf<PlanSummary?>(null) }
    var editingProject by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(project?.name ?: "", fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!project?.address.isNullOrBlank()) Text(project!!.address, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } },
                actions = { IconButton(onClick = { editingProject = true }) { Icon(Icons.Filled.Edit, "Изменить объект") } },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary, titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary, actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Новый план") },
                modifier = Modifier.height(64.dp))
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (project != null) {
                val info = listOfNotNull(
                    "Дата обмера: " + LocalDate.ofEpochDay(project.dateEpochDay).format(RU_DATE),
                    project.note.takeIf { it.isNotBlank() },
                ).joinToString("\n")
                Text(info, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when {
                plans == null -> {}
                plans.isEmpty() -> EmptyState(Modifier, Icons.Filled.GridOn, "Нет планов", "Добавьте план этажа или помещения и нарисуйте стены.")
                else -> LazyColumn(
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(plans, key = { it.id }) { pl ->
                        ItemCard(
                            title = pl.name, lines = emptyList(), icon = Icons.Filled.GridOn,
                            onClick = { actions.onOpenPlan(pl.id) },
                            menu = listOf("Переименовать" to { renaming = pl }, "Дублировать" to { actions.onDuplicate(pl.id) }, "Удалить" to { deleting = pl }),
                        )
                    }
                }
            }
        }
    }
    if (creating) PlanDialog("Новый план", "План ${(plans?.size ?: 0) + 1}", showLevel = true,
        onConfirm = { n, l -> creating = false; actions.onCreatePlan(n, l) }, onDismiss = { creating = false })
    renaming?.let { pl ->
        PlanDialog("Переименовать план", pl.name, showLevel = false, onConfirm = { n, _ -> renaming = null; actions.onRename(pl.id, n) }, onDismiss = { renaming = null })
    }
    deleting?.let { pl ->
        ConfirmDeleteDialog("План «${pl.name}» будет удалён.", onConfirm = { deleting = null; actions.onDelete(pl.id) }, onDismiss = { deleting = null })
    }
    if (editingProject && project != null) {
        ProjectDialog("Объект", project.name, project.address, LocalDate.ofEpochDay(project.dateEpochDay), project.note,
            onConfirm = { n, a, d, note -> editingProject = false; actions.onUpdateProject(n, a, d, note) }, onDismiss = { editingProject = false })
    }
}

@Composable
private fun ItemCard(title: String, lines: List<String>, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit, menu: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            Box {
                IconButton(onClick = { open = true }, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.MoreVert, "Действия") }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    menu.forEach { (label, action) ->
                        DropdownMenuItem(text = { Text(label, color = if (label == "Удалить") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface) },
                            onClick = { open = false; action() })
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, text: String) {
    Column(modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.padding(top = 12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}
