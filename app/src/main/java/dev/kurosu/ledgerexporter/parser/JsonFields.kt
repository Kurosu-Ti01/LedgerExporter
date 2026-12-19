package dev.kurosu.ledgerexporter.parser

import org.json.JSONObject

/** 按候选字段名顺序读取 JSON 值，屏蔽各平台/各版本之间的命名差异。 */
internal object JsonFields {

    /** 返回第一个非空文本值，全部缺失返回空串。 */
    fun text(obj: JSONObject, keys: Array<String>): String {
        for (key in keys) {
            val value = obj.opt(key) ?: continue
            if (value === JSONObject.NULL) continue
            val text = value.toString().trim()
            if (text.isNotEmpty() && text != "null") return text
        }
        return ""
    }

    fun raw(obj: JSONObject, keys: Array<String>): Any? {
        for (key in keys) {
            val value = obj.opt(key) ?: continue
            if (value === JSONObject.NULL) continue
            if (value is String && value.isBlank()) continue
            return value
        }
        return null
    }

    fun has(obj: JSONObject, keys: Array<String>): Boolean =
        keys.any { key ->
            val value = obj.opt(key)
            value != null && value !== JSONObject.NULL && value.toString().isNotBlank()
        }
}
