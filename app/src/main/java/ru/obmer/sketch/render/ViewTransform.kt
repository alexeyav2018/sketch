package ru.obmer.sketch.render

import ru.obmer.geometry.Vec2
import kotlin.math.max
import kotlin.math.min

/**
 * Преобразование мир (мм, Y вверх) → экран (px, Y вниз): sx = x·scale + tx, sy = −y·scale + ty.
 */
data class ViewTransform(val scale: Float = 0.1f, val tx: Float = 0f, val ty: Float = 0f) {
    fun toScreenX(x: Double) = (x * scale + tx).toFloat()
    fun toScreenY(y: Double) = (-y * scale + ty).toFloat()
    fun toScreen(p: Vec2) = Vec2(p.x * scale + tx, -p.y * scale + ty)
    fun toWorld(sx: Float, sy: Float) = Vec2(((sx - tx) / scale).toDouble(), (-(sy - ty) / scale).toDouble())
    /** Перевести расстояние на экране (px) в мм. */
    fun pxToMm(px: Float) = (px / scale).toDouble()

    /** Масштабирование вокруг экранной точки (cx, cy). */
    fun zoom(factor: Float, cx: Float, cy: Float): ViewTransform {
        val ns = (scale * factor).coerceIn(MIN_SCALE, MAX_SCALE)
        val f = ns / scale
        return ViewTransform(ns, cx - (cx - tx) * f, cy - (cy - ty) * f)
    }

    fun pan(dx: Float, dy: Float) = copy(tx = tx + dx, ty = ty + dy)

    companion object {
        const val MIN_SCALE = 0.002f   // 1 px = 500 мм
        const val MAX_SCALE = 2f       // 1 px = 0.5 мм

        /** Вписать прямоугольник мира в экран с полями (px). */
        fun fit(minX: Double, minY: Double, maxX: Double, maxY: Double, w: Float, h: Float, padding: Float): ViewTransform {
            val ww = max(maxX - minX, 500.0)
            val hh = max(maxY - minY, 500.0)
            val aw = max(w - 2 * padding, 10f)
            val ah = max(h - 2 * padding, 10f)
            val s = min(aw / ww, ah / hh).toFloat().coerceIn(MIN_SCALE, MAX_SCALE)
            val cx = (minX + maxX) / 2
            val cy = (minY + maxY) / 2
            return ViewTransform(s, (w / 2 - cx * s).toFloat(), (h / 2 + cy * s).toFloat())
        }
    }
}
