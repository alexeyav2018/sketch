package ru.designer.converter

/** Ускорение свободного падения (стандартное), м/с². 1 кгс = 9,80665 Н. */
const val G = 9.80665

/**
 * Единица измерения.
 * @param symbol обозначение (как показывается пользователю)
 * @param toBase множитель для перевода в базовую единицу СИ категории
 *               (Н, Па, Н/м или Н·м): base = value * toBase
 */
data class MeasureUnit(val symbol: String, val toBase: Double)

/** Категория величин с набором взаимно пересчитываемых единиц. */
enum class Category(val title: String, val units: List<MeasureUnit>) {
    FORCE(
        "Сила",
        listOf(
            MeasureUnit("кН", 1_000.0),
            MeasureUnit("тс", 1_000.0 * G),
            MeasureUnit("кгс", G),
            MeasureUnit("Н", 1.0),
        ),
    ),
    PRESSURE(
        "Напряжение / давление",
        listOf(
            MeasureUnit("МПа", 1_000_000.0),
            MeasureUnit("кПа", 1_000.0),
            MeasureUnit("кгс/см²", G * 10_000.0),
            MeasureUnit("Па", 1.0),
        ),
    ),
    DISTRIBUTED_LOAD(
        "Распределённая нагрузка",
        listOf(
            MeasureUnit("кН/м", 1_000.0),
            MeasureUnit("тс/м", 1_000.0 * G),
            MeasureUnit("кгс/м", G),
        ),
    ),
    MOMENT(
        "Момент",
        listOf(
            MeasureUnit("кН·м", 1_000.0),
            MeasureUnit("тс·м", 1_000.0 * G),
            MeasureUnit("кгс·м", G),
        ),
    ),
}
