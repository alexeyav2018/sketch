package ru.obmer.sketch

import android.app.Application
import android.content.Context
import ru.obmer.measure.ManualMeasurementSource
import ru.obmer.measure.MeasurementSourceRegistry
import ru.obmer.sketch.data.ObmerDatabase
import ru.obmer.sketch.data.ObmerRepository
import ru.obmer.sketch.ui.settings.SettingsStore

/** Ручной DI: зависимости приложения. */
class AppContainer(context: Context, db: ObmerDatabase = ObmerDatabase.create(context)) {
    val repository = ObmerRepository(db)
    val measurementSources = MeasurementSourceRegistry(ManualMeasurementSource())
    val settings = SettingsStore(context)
}

class ObmerApp : Application() {
    lateinit var container: AppContainer
    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

val Context.container: AppContainer get() = (applicationContext as ObmerApp).container
