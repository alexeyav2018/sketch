package ru.obmer.sketch.ui.projects

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import ru.obmer.sketch.data.ObmerRepository
import ru.obmer.sketch.data.PlanSummary
import ru.obmer.sketch.data.ProjectEntity
import ru.obmer.sketch.data.ProjectWithCount
import java.time.LocalDate

class ProjectsViewModel(private val repo: ObmerRepository) : ViewModel() {
    val projects: StateFlow<List<ProjectWithCount>?> = repo.observeProjects()
        .map<List<ProjectWithCount>, List<ProjectWithCount>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun create(name: String, address: String, date: LocalDate, note: String, onCreated: (String) -> Unit) {
        viewModelScope.launch { onCreated(repo.createProject(name, address, date, note)) }
    }

    fun update(id: String, name: String, address: String, date: LocalDate, note: String) {
        viewModelScope.launch { repo.updateProject(id, name, address, date, note) }
    }

    fun delete(id: String) { viewModelScope.launch { repo.deleteProject(id) } }
    fun duplicate(id: String) { viewModelScope.launch { repo.duplicateProject(id) } }
}

class ProjectViewModel(private val projectId: String, private val repo: ObmerRepository) : ViewModel() {
    val project: StateFlow<ProjectEntity?> = repo.observeProject(projectId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val plans: StateFlow<List<PlanSummary>?> = repo.observePlans(projectId)
        .map<List<PlanSummary>, List<PlanSummary>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun createPlan(name: String, levelMm: Double, onCreated: (String) -> Unit) {
        viewModelScope.launch { onCreated(repo.createPlan(projectId, name, levelMm)) }
    }

    fun rename(id: String, name: String) { viewModelScope.launch { repo.renamePlan(id, name) } }
    fun delete(id: String) { viewModelScope.launch { repo.deletePlan(id) } }
    fun duplicate(id: String) { viewModelScope.launch { repo.duplicatePlan(id) } }
    fun updateProject(name: String, address: String, date: LocalDate, note: String) {
        viewModelScope.launch { repo.updateProject(projectId, name, address, date, note) }
    }
}
