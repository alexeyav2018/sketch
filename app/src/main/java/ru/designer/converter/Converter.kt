package ru.designer.converter

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

object Converter {

    /** Пересчёт значения [value] из единицы [from] в единицу [to]. */
    fun convert(value: Double, from: MeasureUnit, to: MeasureUnit): Double =
        value * from.toBase / to.toBase

    /** Значения во всех единицах категории (включая исходную). */
    fun convertAll(value: Double, from: MeasureUnit, category: Category): List<Pair<MeasureUnit, Double>> =
        category.units.map { it to convert(value, from, it) }

    /**
     * Разбор пользовательского ввода: допускаются запятая и точка как
     * десятичный разделитель, пробелы игнорируются. null — если не число.
     */
    fun parse(input: String): Double? {
        val normalized = input
            .replace(" ", "")
            .replace(" ", "")
            .replace(',', '.')
        if (normalized.isEmpty()) return null
        return normalized.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /**
     * Форматирование результата по-русски: до [significant] значащих цифр,
     * без лишних нулей, десятичная запятая, разряды разделены пробелом.
     */
    fun format(value: Double, significant: Int = 6): String {
        if (value == 0.0) return "0"
        val rounded = BigDecimal(value)
            .round(MathContext(significant, RoundingMode.HALF_UP))
            .stripTrailingZeros()
        val plain = rounded.abs().toPlainString()
        val intPart = plain.substringBefore('.')
        val fracPart = plain.substringAfter('.', "")
        val grouped = intPart.reversed().chunked(3).joinToString(" ").reversed()
        val sign = if (rounded.signum() < 0) "−" else ""
        return sign + grouped + if (fracPart.isNotEmpty()) ",$fracPart" else ""
    }
}
