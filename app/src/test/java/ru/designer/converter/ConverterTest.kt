package ru.designer.converter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConverterTest {

    private fun unit(category: Category, symbol: String) =
        category.units.single { it.symbol == symbol }

    private fun conv(category: Category, value: Double, from: String, to: String) =
        Converter.convert(value, unit(category, from), unit(category, to))

    private val eps = 1e-9

    // --- Сила ---
    @Test fun force_kN_to_N() = assertEquals(1000.0, conv(Category.FORCE, 1.0, "кН", "Н"), eps)
    @Test fun force_tf_to_kN() = assertEquals(9.80665, conv(Category.FORCE, 1.0, "тс", "кН"), eps)
    @Test fun force_kgf_to_N() = assertEquals(9.80665, conv(Category.FORCE, 1.0, "кгс", "Н"), eps)
    @Test fun force_tf_to_kgf() = assertEquals(1000.0, conv(Category.FORCE, 1.0, "тс", "кгс"), eps)
    @Test fun force_kN_to_tf() = assertEquals(10.0 / 9.80665, conv(Category.FORCE, 10.0, "кН", "тс"), eps)
    @Test fun force_kN_to_kgf() = assertEquals(101.971621297793, conv(Category.FORCE, 1.0, "кН", "кгс"), 1e-9)

    // --- Напряжение / давление ---
    @Test fun pressure_MPa_to_kPa() = assertEquals(1000.0, conv(Category.PRESSURE, 1.0, "МПа", "кПа"), eps)
    @Test fun pressure_MPa_to_Pa() = assertEquals(1e6, conv(Category.PRESSURE, 1.0, "МПа", "Па"), eps)
    @Test fun pressure_kgfcm2_to_kPa() = assertEquals(98.0665, conv(Category.PRESSURE, 1.0, "кгс/см²", "кПа"), eps)
    @Test fun pressure_MPa_to_kgfcm2() = assertEquals(10.1971621297793, conv(Category.PRESSURE, 1.0, "МПа", "кгс/см²"), 1e-9)
    @Test fun pressure_210MPa_to_kgfcm2() = assertEquals(2141.404, conv(Category.PRESSURE, 210.0, "МПа", "кгс/см²"), 0.001)

    // --- Распределённая нагрузка ---
    @Test fun load_tfm_to_kNm() = assertEquals(9.80665, conv(Category.DISTRIBUTED_LOAD, 1.0, "тс/м", "кН/м"), eps)
    @Test fun load_kNm_to_kgfm() = assertEquals(101.971621297793, conv(Category.DISTRIBUTED_LOAD, 1.0, "кН/м", "кгс/м"), 1e-9)
    @Test fun load_kgfm_to_tfm() = assertEquals(0.5, conv(Category.DISTRIBUTED_LOAD, 500.0, "кгс/м", "тс/м"), eps)

    // --- Момент ---
    @Test fun moment_tfm_to_kNm() = assertEquals(98.0665, conv(Category.MOMENT, 10.0, "тс·м", "кН·м"), eps)
    @Test fun moment_kNm_to_kgfm() = assertEquals(101.971621297793, conv(Category.MOMENT, 1.0, "кН·м", "кгс·м"), 1e-9)

    @Test
    fun roundTrip_allCategoriesAllUnits() {
        for (c in Category.entries) for (a in c.units) for (b in c.units) {
            val back = Converter.convert(Converter.convert(123.456, a, b), b, a)
            assertEquals("${c.title}: ${a.symbol} -> ${b.symbol}", 123.456, back, 1e-9)
        }
    }

    @Test
    fun sameUnit_isIdentity() {
        for (c in Category.entries) for (u in c.units) {
            assertEquals(42.0, Converter.convert(42.0, u, u), eps)
        }
    }

    @Test
    fun convertAll_returnsEveryUnit() {
        val res = Converter.convertAll(1.0, unit(Category.FORCE, "тс"), Category.FORCE)
        assertEquals(Category.FORCE.units.size, res.size)
        assertEquals(1.0, res.single { it.first.symbol == "тс" }.second, eps)
    }

    // --- Разбор ввода ---
    @Test fun parse_comma() = assertEquals(12.5, Converter.parse("12,5")!!, eps)
    @Test fun parse_dot() = assertEquals(12.5, Converter.parse("12.5")!!, eps)
    @Test fun parse_spaces() = assertEquals(1500.0, Converter.parse("1 500")!!, eps)
    @Test fun parse_negative() = assertEquals(-3.0, Converter.parse("-3")!!, eps)
    @Test fun parse_invalid() = assertNull(Converter.parse("abc"))
    @Test fun parse_empty() = assertNull(Converter.parse(""))

    // --- Форматирование ---
    @Test fun format_integer() = assertEquals("1 000", Converter.format(1000.0))
    @Test fun format_fraction() = assertEquals("9,80665", Converter.format(9.80665))
    @Test fun format_rounds() = assertEquals("101,972", Converter.format(101.971621297793))
    @Test fun format_large() = assertEquals("1 000 000", Converter.format(1e6))
    @Test fun format_small() = assertEquals("0,000101972", Converter.format(0.000101971621297793))
    @Test fun format_negative() = assertEquals("−2,5", Converter.format(-2.5))
    @Test fun format_zero() = assertEquals("0", Converter.format(0.0))
}
