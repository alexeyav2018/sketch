package ru.obmer.measure

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import ru.obmer.geometry.model.Measurement
import ru.obmer.geometry.model.MeasurementKind
import ru.obmer.geometry.model.MeasurementOrigin

/** Что измерил прибор. */
enum class ReadingType { DISTANCE, INCLINATION, ANGLE }

/** Точка отсчёта прибора (передний/задний торец, штатив, упор). */
enum class Reference { FRONT, REAR, TRIPOD, PIN }

/** Один отсчёт от источника измерений (push-модель: значение приходит, когда нажали кнопку на приборе). */
data class MeasurementReading(
    val valueMm: Double,
    val type: ReadingType = ReadingType.DISTANCE,
    val reference: Reference = Reference.REAR,
    val timestampMs: Long,
    val deviceId: String? = null,
    val deviceModel: String? = null,
    val sigmaMm: Double? = null,
) {
    fun toMeasurement(kind: MeasurementKind): Measurement = Measurement(
        valueMm = valueMm,
        origin = MeasurementOrigin(kind, deviceId, deviceModel, timestampMs),
        sigmaMm = sigmaMm,
    )
}

enum class SourceState { READY, CONNECTING, CONNECTED, DISCONNECTED, UNAVAILABLE }

/**
 * Источник измерений. Ручной ввод — первая реализация; дальше Bluetooth LE дальномеры
 * (Leica DISTO, Bosch GLM, …): они присылают значения сами ([readings]), по желанию
 * измерение можно запустить из приложения ([trigger]).
 */
interface MeasurementSource {
    val id: String
    val displayName: String
    val kind: MeasurementKind
    val state: StateFlow<SourceState>
    /** Поток отсчётов, приходящих от прибора. */
    val readings: Flow<MeasurementReading>
    /** Может ли приложение само запустить измерение. */
    val canTrigger: Boolean get() = false
    suspend fun trigger() {}
}

/** Ручной ввод с цифровой клавиатуры: значение вводит пользователь, прибор не нужен. */
class ManualMeasurementSource(private val clock: () -> Long = System::currentTimeMillis) : MeasurementSource {
    override val id: String = "manual"
    override val displayName: String = "Вручную (рулетка)"
    override val kind: MeasurementKind = MeasurementKind.MANUAL
    override val state: StateFlow<SourceState> = MutableStateFlow(SourceState.READY)
    override val readings: Flow<MeasurementReading> = emptyFlow()

    /** Превратить введённое пользователем значение в измерение. */
    fun fromInput(valueMm: Double): Measurement =
        MeasurementReading(valueMm, timestampMs = clock()).toMeasurement(MeasurementKind.MANUAL)
}

/** Реестр доступных источников (в будущем — найденные по Bluetooth приборы). */
class MeasurementSourceRegistry(val manual: ManualMeasurementSource) {
    private val _sources = MutableStateFlow<List<MeasurementSource>>(listOf(manual))
    val sources: StateFlow<List<MeasurementSource>> = _sources
    fun register(source: MeasurementSource) { _sources.value = _sources.value + source }
    fun unregister(id: String) { _sources.value = _sources.value.filterNot { it.id == id } }
}
