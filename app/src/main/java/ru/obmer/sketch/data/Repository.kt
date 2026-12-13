package ru.obmer.sketch.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import ru.obmer.geometry.IdGenerator
import ru.obmer.geometry.io.DecodedPlan
import ru.obmer.geometry.io.PlanJson
import ru.obmer.geometry.model.PlanDocument
import java.time.LocalDate

/** Доступ к объектам и планам. Все записи — локально, офлайн. */
class ObmerRepository(
    private val db: ObmerDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ids: IdGenerator = IdGenerator.Uuid,
) {
    private val projects = db.projects()
    private val plans = db.plans()

    fun observeProjects(): Flow<List<ProjectWithCount>> = projects.observeAll()
    fun observeProject(id: String): Flow<ProjectEntity?> = projects.observe(id)
    suspend fun getProject(id: String) = projects.get(id)
    fun observePlans(projectId: String): Flow<List<PlanSummary>> = plans.observeForProject(projectId)

    suspend fun createProject(name: String, address: String, date: LocalDate, note: String): String {
        val now = clock()
        val p = ProjectEntity(ids.next("p"), name.trim(), address.trim(), date.toEpochDay(), note.trim(), now, now)
        projects.insert(p)
        return p.id
    }

    suspend fun updateProject(id: String, name: String, address: String, date: LocalDate, note: String) {
        val old = projects.get(id) ?: return
        projects.update(old.copy(name = name.trim(), address = address.trim(), dateEpochDay = date.toEpochDay(), note = note.trim(), updatedAt = clock()))
    }

    suspend fun deleteProject(id: String) = projects.delete(id)

    /** Дублировать объект со всеми планами. */
    suspend fun duplicateProject(id: String): String? {
        val src = projects.get(id) ?: return null
        val now = clock()
        val copy = src.copy(id = ids.next("p"), name = src.name + " (копия)", createdAt = now, updatedAt = now)
        db.runInTransactionSuspend {
            projects.insert(copy)
            for (pl in plans.getForProject(id)) {
                plans.insert(pl.copy(id = ids.next("pl"), projectId = copy.id, createdAt = now, updatedAt = now))
            }
        }
        return copy.id
    }

    suspend fun createPlan(projectId: String, name: String, levelElevationMm: Double = 0.0): String {
        val now = clock()
        val doc = PlanDocument(levelElevationMm = levelElevationMm)
        val json = PlanJson.encodeVerified(doc)
        val p = PlanEntity(ids.next("pl"), projectId, name.trim(), plans.nextSortOrder(projectId), doc.schemaVersion, json, now, now)
        plans.insert(p)
        projects.touch(projectId, now)
        return p.id
    }

    suspend fun renamePlan(id: String, name: String) = plans.rename(id, name.trim(), clock())
    suspend fun deletePlan(id: String) = plans.delete(id)

    suspend fun duplicatePlan(id: String): String? {
        val src = plans.get(id) ?: return null
        val now = clock()
        val copy = src.copy(id = ids.next("pl"), name = src.name + " (копия)", sortOrder = plans.nextSortOrder(src.projectId), createdAt = now, updatedAt = now)
        plans.insert(copy)
        return copy.id
    }

    suspend fun getPlan(id: String): PlanEntity? = plans.get(id)

    data class LoadedPlan(val entity: PlanEntity, val decoded: DecodedPlan)

    suspend fun loadPlan(id: String): LoadedPlan? {
        val e = plans.get(id) ?: return null
        val decoded = runCatching { PlanJson.decode(e.documentJson) }.getOrElse {
            // документ повреждён — пробуем последнюю читаемую ревизию, только для чтения
            val rev = plans.revisions(id).firstNotNullOfOrNull { r -> runCatching { PlanJson.decode(r.documentJson) }.getOrNull() }
            rev?.copy(readOnly = true) ?: DecodedPlan(PlanDocument(), readOnly = true)
        }
        return LoadedPlan(e, decoded)
    }

    /**
     * Сохранить документ (проверка обратного чтения + транзакция).
     * [revision] — дополнительно записать резервный снимок (хранятся последние [KEEP_REVISIONS]).
     */
    suspend fun savePlan(planId: String, projectId: String, doc: PlanDocument, revision: Boolean) {
        val json = PlanJson.encodeVerified(doc)
        val now = clock()
        plans.saveWithRevision(planId, json, doc.schemaVersion, now, revision, KEEP_REVISIONS)
        projects.touch(projectId, now)
    }

    suspend fun revisionCount(planId: String) = plans.revisions(planId).size

    companion object {
        const val KEEP_REVISIONS = 20
    }
}

private suspend fun <T> ObmerDatabase.runInTransactionSuspend(block: suspend () -> T): T =
    withTransaction { block() }
