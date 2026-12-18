package com.kurosu.ledgerexporter.parser

/**
 * 账单分页载荷里「是否还有下一页」的判断。
 *
 * 不同平台与版本的结束标记写法不一致，这里只做保守识别：
 * 无法判断时一律当作「可能还有」，由自动翻页器用「连续多页无新增」兜底熔断。
 */
object PageFlags {

    private val END_MARKERS = arrayOf(
        "\"is_over\":true",
        "\"is_over\": true",
        "\"isOver\":true",
        "\"is_over\":1",
        "\"has_more\":false",
        "\"has_more\": false",
        "\"hasMore\":false",
        "\"hasMore\": false",
        "\"hasNext\":false",
        "\"hasNext\": false",
    )

    fun hasMore(json: String): Boolean {
        val compact = json.filterNot { it.isWhitespace() }
        if (END_MARKERS.any { json.contains(it, ignoreCase = true) }) return false
        if (compact.contains("\"has_more\":false") || compact.contains("\"hasMore\":false")) return false
        return true
    }
}
