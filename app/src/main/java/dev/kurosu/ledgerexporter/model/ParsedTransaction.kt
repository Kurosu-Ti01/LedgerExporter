package dev.kurosu.ledgerexporter.model

/**
 * 归一化后的单笔交易，是解析层与存储层之间的唯一数据结构。
 *
 * 金额一律以「分」为非负长整数存储，避免浮点误差；方向单独由 [direction] 表达。
 * [id] 为 0 表示尚未入库。
 */
data class ParsedTransaction(
    val platform: Platform,
    val txTimeMillis: Long,
    val direction: TxDirection,
    val amountCents: Long,
    val currency: String = "CNY",
    val counterparty: String = "",
    val itemTitle: String = "",
    val payMethod: String = "",
    val status: String = "",
    val category: String = "",
    val platformTxId: String = "",
    val merchantOrderId: String = "",
    val remark: String = "",
    val rawSource: String = "",
    val id: Long = 0L,
)
