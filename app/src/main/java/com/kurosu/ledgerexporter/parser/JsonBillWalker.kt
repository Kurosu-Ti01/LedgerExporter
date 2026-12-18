package com.kurosu.ledgerexporter.parser

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * 在任意层级的账单 JSON 中收集「像一笔交易」的对象。
 *
 * 微信与支付宝的账单载荷结构随版本变化，列表可能挂在 `record`、`billListItems`、`result.data`
 * 等不同位置，也可能直接把数组作为根节点。与其为每种结构写一遍路径，
 * 不如按对象特征递归筛选：只要某个对象既带金额字段又带时间字段，就认为它是一笔交易。
 */
internal object JsonBillWalker {

    private const val MAX_DEPTH = 5
    private const val MAX_ITEMS = 5000

    fun collect(json: String, looksLikeBill: (JSONObject) -> Boolean): List<JSONObject> {
        val root = runCatching { JSONTokener(json).nextValue() }.getOrNull() ?: return emptyList()
        val items = ArrayList<JSONObject>()
        walk(root, looksLikeBill, items, 0)
        return items
    }

    private fun walk(
        node: Any?,
        looksLikeBill: (JSONObject) -> Boolean,
        out: MutableList<JSONObject>,
        depth: Int,
    ) {
        if (node == null || depth > MAX_DEPTH || out.size >= MAX_ITEMS) return
        when (node) {
            is JSONArray -> for (index in 0 until node.length()) {
                walk(node.opt(index), looksLikeBill, out, depth + 1)
            }

            is JSONObject -> if (looksLikeBill(node)) {
                out.add(node)
            } else {
                val keys = node.keys()
                while (keys.hasNext()) {
                    walk(node.opt(keys.next()), looksLikeBill, out, depth + 1)
                }
            }
        }
    }
}
