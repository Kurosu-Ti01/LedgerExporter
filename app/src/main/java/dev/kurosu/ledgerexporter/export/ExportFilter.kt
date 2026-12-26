package dev.kurosu.ledgerexporter.export

import dev.kurosu.ledgerexporter.model.ParsedTransaction
import dev.kurosu.ledgerexporter.model.TxDirection

/**
 * 导出前的记录过滤。
 *
 * 支付宝退款记录也会被解析成支出，且交易对方可能为空，因此配对依据是：
 * 同金额、退款时间不早于原付款，并且满足以下任一条件：
 * 退款单号以「原单号_」开头、退款商品说明去掉「退款-」前缀或「退款」后缀后与原商品说明一致、
 * 商户单号一致，或交易对方非空且一致。部分退款金额不一致时不配对，避免误删。
 */
object ExportFilter {

    private val REFUND_KEYWORDS = listOf("退款", "退回", "refund")

    fun apply(
        rows: List<ParsedTransaction>,
        ignoreZeroAmount: Boolean,
        ignoreRefunded: Boolean,
    ): List<ParsedTransaction> {
        val remaining = if (ignoreZeroAmount) rows.filter { it.amountCents != 0L } else rows
        if (!ignoreRefunded) return remaining
        return filterRefundedPairs(remaining)
    }

    private fun filterRefundedPairs(rows: List<ParsedTransaction>): List<ParsedTransaction> {
        val order = rows.indices.sortedBy { rows[it].txTimeMillis }
        val removed = BooleanArray(rows.size)
        val matchedPayments = BooleanArray(rows.size)
        for (refundPos in order.indices) {
            val refundIndex = order[refundPos]
            val refund = rows[refundIndex]
            if (refund.amountCents <= 0L || !looksLikeRefund(refund)) continue
            val paymentIndex = findMatchingPayment(
                rows = rows,
                order = order,
                refundPos = refundPos,
                refund = refund,
                matchedPayments = matchedPayments,
            ) ?: continue
            matchedPayments[paymentIndex] = true
            removed[paymentIndex] = true
            removed[refundIndex] = true
        }
        if (removed.none { it }) return rows
        return rows.filterIndexed { index, _ -> !removed[index] }
    }

    private fun findMatchingPayment(
        rows: List<ParsedTransaction>,
        order: List<Int>,
        refundPos: Int,
        refund: ParsedTransaction,
        matchedPayments: BooleanArray,
    ): Int? {
        val refundTitle = originalTitleOfRefund(refund)
        for (pos in refundPos - 1 downTo 0) {
            val paymentIndex = order[pos]
            if (matchedPayments[paymentIndex]) continue
            val payment = rows[paymentIndex]
            if (payment.direction != TxDirection.EXPENSE) continue
            if (payment.amountCents <= 0L || payment.amountCents != refund.amountCents) continue
            if (payment.txTimeMillis > refund.txTimeMillis) continue
            if (looksLikeRefund(payment)) continue
            val sameOrder = payment.merchantOrderId.isNotBlank() &&
                payment.merchantOrderId == refund.merchantOrderId
            val linkedById = payment.platformTxId.trim().let { paymentId ->
                paymentId.isNotEmpty() && refund.platformTxId.trim().startsWith("${paymentId}_")
            }
            val sameTitle = refundTitle.isNotEmpty() && payment.itemTitle.trim() == refundTitle
            val sameCounterparty = payment.counterparty.trim().let {
                it.isNotEmpty() && it == refund.counterparty.trim()
            }
            if (sameOrder || linkedById || sameTitle || sameCounterparty) return paymentIndex
        }
        return null
    }

    private fun originalTitleOfRefund(refund: ParsedTransaction): String {
        val title = refund.itemTitle.trim()
        if (title.startsWith("退款-")) return title.removePrefix("退款-").trim()
        if (title.endsWith("退款")) return title.removeSuffix("退款").trim()
        return ""
    }

    private fun looksLikeRefund(tx: ParsedTransaction): Boolean {
        val fields = listOf(tx.itemTitle, tx.status, tx.remark, tx.category)
        return fields.any { field ->
            val lower = field.lowercase()
            REFUND_KEYWORDS.any { lower.contains(it) }
        }
    }
}
