package com.kurosu.ledgerexporter.parser

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 金额解析与格式化。
 *
 * 微信、支付宝账单中同一个金额字段既可能是「元」的字符串（如 `-18.50`、`¥1,234.56`），
 * 也可能是「分」的整数（如 `total_fee` 为 `1250`），因此不提供自动猜测，
 * 由各解析器按字段语义显式选择 [yuanToCents] 或 [centsToCents]。
 */
object AmountParser {

    /** 元文本转分，保留符号；`-18.50` → `-1850`。 */
    fun yuanToCents(text: String?): Long? {
        val cleaned = clean(text) ?: return null
        return runCatching {
            BigDecimal(cleaned).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        }.getOrNull()
    }

    /** 分文本转分，不做单位换算；`1250` → `1250`。带小数位直接视为非法，避免静默四舍五入。 */
    fun centsToCents(text: String?): Long? {
        val cleaned = clean(text) ?: return null
        return runCatching { BigDecimal(cleaned).setScale(0).longValueExact() }.getOrNull()
    }

    /** 分转元展示文本，固定两位小数：`1250` → `12.50`。 */
    fun formatYuan(cents: Long): String = BigDecimal.valueOf(cents, 2).toPlainString()

    /**
     * 从金额文本的前缀推断方向，返回 `null` 表示文本没有携带方向信息。
     *
     * 只认显式的 `+` / `-`：无符号正数在账单里同时表示支出和收入，不能当作收入。
     */
    fun directionOf(text: String?): Boolean? {
        val cleaned = clean(text) ?: return null
        return when {
            cleaned.startsWith("-") -> false
            cleaned.startsWith("+") -> true
            else -> null
        }
    }

    /** 保留数字、小数点与正负号，去掉货币符号、千分位逗号与「元」等单位。 */
    private fun clean(text: String?): String? {
        if (text == null) return null
        val filtered = text.filter { it.isDigit() || it == '.' || it == '-' || it == '+' }
        return when {
            filtered.isEmpty() -> null
            filtered == "-" || filtered == "+" || filtered == "." -> null
            else -> filtered
        }
    }
}
