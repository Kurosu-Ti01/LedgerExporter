package dev.kurosu.ledgerexporter.parser

import dev.kurosu.ledgerexporter.model.TxDirection

/**
 * 收支方向判定。
 *
 * 优先级：显式方向关键字的文本值 → 金额文本自带的符号 → 显式的数字标记 → 调用方给出的兜底方向。
 * 金额符号最可靠（支付宝直接返回 `-18.50` / `+100.00`），但如果平台给了 `income` 这类明确字段则优先采信。
 */
internal object DirectionResolver {

    private val INCOME_WORDS = arrayOf("income", "in", "收入", "收钱", "收款", "已收钱", "转入")
    private val EXPENSE_WORDS = arrayOf("expense", "out", "支出", "付款", "消费", "转出")

    fun resolve(
        explicit: String,
        amountText: String?,
        fallback: TxDirection = TxDirection.EXPENSE,
    ): TxDirection {
        val keyword = explicit.trim().lowercase()
        if (keyword.isNotEmpty() && keyword.toDoubleOrNull() == null) {
            if (INCOME_WORDS.any { keyword.contains(it) }) return TxDirection.INCOME
            if (EXPENSE_WORDS.any { keyword.contains(it) }) return TxDirection.EXPENSE
        }
        AmountParser.directionOf(amountText)?.let { isIncome ->
            return if (isIncome) TxDirection.INCOME else TxDirection.EXPENSE
        }
        return when (keyword) {
            "1", "true", "in" -> TxDirection.INCOME
            "0", "-1", "false", "out" -> TxDirection.EXPENSE
            else -> fallback
        }
    }
}
