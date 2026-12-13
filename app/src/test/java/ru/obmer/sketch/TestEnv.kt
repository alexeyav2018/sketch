package ru.obmer.sketch

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.robolectric.Shadows.shadowOf
import ru.obmer.geometry.IdGenerator
import ru.obmer.geometry.PlanOps
import ru.obmer.sketch.data.ObmerDatabase
import ru.obmer.sketch.data.ObmerRepository
import ru.obmer.sketch.editor.EditorViewModel
import ru.obmer.sketch.ui.settings.AppSettings
import java.io.File
import java.util.concurrent.Executor

/** Тестовое окружение: in-memory Room с синхронными исполнителями. */
class TestEnv {
    val context: Context = ApplicationProvider.getApplicationContext()
    private val direct = Executor { it.run() }
    val db: ObmerDatabase = Room.inMemoryDatabaseBuilder(context, ObmerDatabase::class.java)
        .allowMainThreadQueries()
        .setQueryExecutor(direct)
        .setTransactionExecutor(direct)
        .build()
    val repo = ObmerRepository(db, clock = { 1_765_600_000_000L }, ids = IdGenerator.sequential())
    var settings = AppSettings()

    fun editor(planId: String, autosave: Boolean = true) =
        EditorViewModel(planId, repo, { settings }, ops = PlanOps(IdGenerator.sequential()), autosave = autosave).also { idle() }

    fun idle() {
        repeat(5) { shadowOf(Looper.getMainLooper()).idle() }
    }

    companion object {
        /** Папка для артефактов, которые просматриваются глазами (скриншоты, PDF). */
        val outDir: File = File(System.getProperty("user.dir"), "screenshots").apply { mkdirs() }
    }
}
