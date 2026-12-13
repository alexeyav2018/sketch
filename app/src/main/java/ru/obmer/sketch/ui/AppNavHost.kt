package ru.obmer.sketch.ui

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.obmer.sketch.AppContainer
import ru.obmer.sketch.editor.EditorViewModel
import ru.obmer.sketch.export.Exporter
import ru.obmer.sketch.export.SheetInfo
import ru.obmer.sketch.ui.editor.EditorCallbacks
import ru.obmer.sketch.ui.editor.EditorScreen
import ru.obmer.sketch.ui.projects.ProjectActions
import ru.obmer.sketch.ui.projects.ProjectScreen
import ru.obmer.sketch.ui.projects.ProjectViewModel
import ru.obmer.sketch.ui.projects.ProjectsActions
import ru.obmer.sketch.ui.projects.ProjectsScreen
import ru.obmer.sketch.ui.projects.ProjectsViewModel
import java.io.File
import java.time.LocalDate

@Composable
fun AppNavHost(c: AppContainer) {
    val nav = rememberNavController()
    NavHost(nav, startDestination = "projects") {
        composable("projects") {
            val vm: ProjectsViewModel = viewModel(factory = viewModelFactory { initializer { ProjectsViewModel(c.repository) } })
            val list by vm.projects.collectAsStateWithLifecycle()
            ProjectsScreen(list, ProjectsActions(
                onOpen = { nav.navigate("project/$it") },
                onCreate = { n, a, d, note -> vm.create(n, a, d, note) { id -> nav.navigate("project/$id") } },
                onUpdate = vm::update,
                onDuplicate = vm::duplicate,
                onDelete = vm::delete,
            ))
        }
        composable("project/{id}") { entry ->
            val id = entry.arguments?.getString("id") ?: return@composable
            val vm: ProjectViewModel = viewModel(factory = viewModelFactory { initializer { ProjectViewModel(id, c.repository) } })
            val project by vm.project.collectAsStateWithLifecycle()
            val plans by vm.plans.collectAsStateWithLifecycle()
            ProjectScreen(project, plans, ProjectActions(
                onBack = { nav.popBackStack() },
                onOpenPlan = { nav.navigate("editor/$it") },
                onCreatePlan = { n, l -> vm.createPlan(n, l) { pid -> nav.navigate("editor/$pid") } },
                onRename = vm::rename,
                onDuplicate = vm::duplicate,
                onDelete = vm::delete,
                onUpdateProject = vm::updateProject,
            ))
        }
        composable("editor/{planId}") { entry ->
            val planId = entry.arguments?.getString("planId") ?: return@composable
            val vm: EditorViewModel = viewModel(factory = viewModelFactory {
                initializer { EditorViewModel(planId, c.repository, { c.settings.state.value }, c.measurementSources.manual) }
            })
            val state by vm.state.collectAsStateWithLifecycle()
            val settings by c.settings.state.collectAsStateWithLifecycle()
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            var busy by remember { mutableStateOf(false) }
            DisposableEffect(vm) { onDispose { vm.flush() } }

            fun export(kind: String) {
                if (busy) return
                busy = true
                val s = vm.state.value
                val info = SheetInfo(s.projectName, s.projectAddress, LocalDate.ofEpochDay(s.projectDateEpochDay), s.planName)
                scope.launch {
                    try {
                        val (file: File, mime) = withContext(Dispatchers.IO) {
                            when (kind) {
                                "pdf" -> Exporter.exportPdf(context, s.doc, info) to "application/pdf"
                                "png" -> Exporter.exportPng(context, s.doc, info) to "image/png"
                                else -> Exporter.exportJson(context, s.doc, info) to "application/json"
                            }
                        }
                        vm.closeSheet()
                        Exporter.share(context, file, mime)
                    } catch (e: Exception) {
                        Toast.makeText(context, "Не удалось экспортировать: ${e.message}", Toast.LENGTH_LONG).show()
                    } finally {
                        busy = false
                    }
                }
            }

            EditorScreen(vm, state, settings, EditorCallbacks(
                onBack = { vm.flush(); nav.popBackStack() },
                onExportPdf = { export("pdf") },
                onExportPng = { export("png") },
                onExportJson = { export("json") },
                onSettingsChange = { f -> c.settings.update(f) },
            ), exportBusy = busy)
        }
    }
}
