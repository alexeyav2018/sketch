package ru.obmer.geometry.solver

import kotlin.math.abs
import kotlin.math.sqrt

/** Небольшие плотные операции линейной алгебры (размеры задач — сотни переменных). */
internal object LinAlg {

    /** Решает A·x = b для симметричной положительно определённой A (Холецкий). null — если A не SPD. */
    fun choleskySolve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val l = Array(n) { DoubleArray(n) }
        for (i in 0 until n) {
            for (j in 0..i) {
                var s = a[i][j]
                for (k in 0 until j) s -= l[i][k] * l[j][k]
                if (i == j) {
                    if (s <= 0.0 || s.isNaN()) return null
                    l[i][i] = sqrt(s)
                } else {
                    l[i][j] = s / l[j][j]
                }
            }
        }
        val y = DoubleArray(n)
        for (i in 0 until n) {
            var s = b[i]
            for (k in 0 until i) s -= l[i][k] * y[k]
            y[i] = s / l[i][i]
        }
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var s = y[i]
            for (k in i + 1 until n) s -= l[k][i] * x[k]
            x[i] = s / l[i][i]
        }
        return x
    }

    /**
     * Ранг матрицы (строки — уравнения) методом Гаусса с выбором ведущего элемента.
     * Столбцы предварительно нормируются, допуск относительный.
     */
    fun rank(rows: List<DoubleArray>, cols: Int, relTol: Double = 1e-9): Int {
        if (rows.isEmpty() || cols == 0) return 0
        val m = rows.map { it.copyOf() }.toTypedArray()
        // нормировка строк
        for (r in m) {
            val norm = sqrt(r.sumOf { it * it })
            if (norm > 0) for (j in r.indices) r[j] /= norm
        }
        var rank = 0
        val rowCount = m.size
        for (c in 0 until cols) {
            if (rank == rowCount) break
            var piv = rank
            var best = abs(m[rank][c])
            for (r in rank + 1 until rowCount) {
                if (abs(m[r][c]) > best) { best = abs(m[r][c]); piv = r }
            }
            if (best <= relTol) continue
            val tmp = m[piv]; m[piv] = m[rank]; m[rank] = tmp
            for (r in rank + 1 until rowCount) {
                val f = m[r][c] / m[rank][c]
                if (f != 0.0) for (k in c until cols) m[r][k] -= f * m[rank][k]
            }
            rank++
        }
        return rank
    }
}
