package ru.obmer.sketch.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Объект обмера (здание, квартира). */
@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val address: String = "",
    /** Дата обмера, epoch day. */
    @ColumnInfo(name = "date_epoch_day") val dateEpochDay: Long,
    val note: String = "",
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** План (этаж/помещение). Геометрия — версионированный JSON-документ PlanDocument. */
@Entity(
    tableName = "plans",
    foreignKeys = [ForeignKey(entity = ProjectEntity::class, parentColumns = ["id"], childColumns = ["project_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("project_id")],
)
data class PlanEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "project_id") val projectId: String,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "schema_version") val schemaVersion: Int,
    @ColumnInfo(name = "document_json") val documentJson: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Резервные снимки документа плана (защита полевых данных от сбоев). */
@Entity(
    tableName = "plan_revisions",
    foreignKeys = [ForeignKey(entity = PlanEntity::class, parentColumns = ["id"], childColumns = ["plan_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("plan_id")],
)
data class PlanRevisionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "plan_id") val planId: String,
    @ColumnInfo(name = "schema_version") val schemaVersion: Int,
    @ColumnInfo(name = "document_json") val documentJson: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** Строка списка: проект + число планов. */
data class ProjectWithCount(
    val id: String,
    val name: String,
    val address: String,
    @ColumnInfo(name = "date_epoch_day") val dateEpochDay: Long,
    val note: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "plan_count") val planCount: Int,
)

@Dao
interface ProjectDao {
    @Query(
        "SELECT p.id, p.name, p.address, p.date_epoch_day, p.note, p.updated_at, " +
            "(SELECT COUNT(*) FROM plans WHERE project_id = p.id) AS plan_count " +
            "FROM projects p ORDER BY p.updated_at DESC"
    )
    fun observeAll(): Flow<List<ProjectWithCount>>

    @Query("SELECT * FROM projects WHERE id = :id")
    fun observe(id: String): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun get(id: String): ProjectEntity?

    @Insert suspend fun insert(p: ProjectEntity)
    @Update suspend fun update(p: ProjectEntity)
    @Query("DELETE FROM projects WHERE id = :id") suspend fun delete(id: String)
    @Query("UPDATE projects SET updated_at = :ts WHERE id = :id") suspend fun touch(id: String, ts: Long)
}

/** Строка списка планов без тяжёлого JSON. */
data class PlanSummary(
    val id: String,
    @ColumnInfo(name = "project_id") val projectId: String,
    val name: String,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Dao
interface PlanDao {
    @Query("SELECT id, project_id, name, sort_order, updated_at FROM plans WHERE project_id = :projectId ORDER BY sort_order, created_at")
    fun observeForProject(projectId: String): Flow<List<PlanSummary>>

    @Query("SELECT * FROM plans WHERE project_id = :projectId ORDER BY sort_order, created_at")
    suspend fun getForProject(projectId: String): List<PlanEntity>

    @Query("SELECT * FROM plans WHERE id = :id")
    suspend fun get(id: String): PlanEntity?

    @Query("SELECT COALESCE(MAX(sort_order), -1) + 1 FROM plans WHERE project_id = :projectId")
    suspend fun nextSortOrder(projectId: String): Int

    @Insert suspend fun insert(p: PlanEntity)
    @Query("UPDATE plans SET name = :name, updated_at = :ts WHERE id = :id") suspend fun rename(id: String, name: String, ts: Long)
    @Query("UPDATE plans SET document_json = :json, schema_version = :schema, updated_at = :ts WHERE id = :id")
    suspend fun updateDocument(id: String, json: String, schema: Int, ts: Long)
    @Query("DELETE FROM plans WHERE id = :id") suspend fun delete(id: String)

    @Insert suspend fun insertRevision(r: PlanRevisionEntity)
    @Query("SELECT * FROM plan_revisions WHERE plan_id = :planId ORDER BY created_at DESC, id DESC")
    suspend fun revisions(planId: String): List<PlanRevisionEntity>
    @Query("DELETE FROM plan_revisions WHERE plan_id = :planId AND id NOT IN (SELECT id FROM plan_revisions WHERE plan_id = :planId ORDER BY created_at DESC, id DESC LIMIT :keep)")
    suspend fun trimRevisions(planId: String, keep: Int)

    /** Сохранение документа и резервного снимка в одной транзакции. */
    @Transaction
    suspend fun saveWithRevision(id: String, json: String, schema: Int, ts: Long, revision: Boolean, keep: Int) {
        updateDocument(id, json, schema, ts)
        if (revision) {
            insertRevision(PlanRevisionEntity(planId = id, schemaVersion = schema, documentJson = json, createdAt = ts))
            trimRevisions(id, keep)
        }
    }
}

@Database(entities = [ProjectEntity::class, PlanEntity::class, PlanRevisionEntity::class], version = 1, exportSchema = true)
abstract class ObmerDatabase : RoomDatabase() {
    abstract fun projects(): ProjectDao
    abstract fun plans(): PlanDao

    companion object {
        fun create(context: Context): ObmerDatabase =
            Room.databaseBuilder(context, ObmerDatabase::class.java, "obmer.db").build()
    }
}
