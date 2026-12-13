package ru.obmer.geometry.io

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import ru.obmer.geometry.model.PlanDocument

/** Результат чтения документа. */
data class DecodedPlan(
    val doc: PlanDocument,
    /** Документ создан более новой версией приложения: открывать только для просмотра (иначе потеряем поля). */
    val readOnly: Boolean,
)

/**
 * Сериализация документа плана. Миграции — цепочка чистых функций над JsonObject (v → v+1).
 */
object PlanJson {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
        allowSpecialFloatingPointValues = false
    }
    val pretty = Json(json) { prettyPrint = true }

    /** Миграции: ключ — исходная версия. Пока схема одна. */
    private val migrations: Map<Int, (JsonObject) -> JsonObject> = emptyMap()

    fun encode(doc: PlanDocument): String = json.encodeToString(PlanDocument.serializer(), doc)

    fun decode(text: String): DecodedPlan {
        var obj = json.parseToJsonElement(text).jsonObject
        val version = obj["schemaVersion"]?.jsonPrimitive?.int ?: 1
        if (version > PlanDocument.CURRENT_SCHEMA) {
            return DecodedPlan(json.decodeFromJsonElement(PlanDocument.serializer(), obj), readOnly = true)
        }
        var v = version
        while (v < PlanDocument.CURRENT_SCHEMA) {
            val m = migrations[v] ?: error("Нет миграции схемы плана с версии $v")
            obj = m(obj)
            v++
        }
        val doc = json.decodeFromJsonElement(PlanDocument.serializer(), obj)
        return DecodedPlan(doc.copy(schemaVersion = PlanDocument.CURRENT_SCHEMA), readOnly = false)
    }

    /** Кодирование с проверкой обратного чтения (защита полевых данных от ошибок сериализации). */
    fun encodeVerified(doc: PlanDocument): String {
        val s = encode(doc)
        val back = decode(s).doc
        check(back == doc) { "Проверка сохранения не прошла: документ не читается обратно" }
        return s
    }
}
