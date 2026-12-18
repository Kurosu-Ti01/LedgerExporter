package com.kurosu.ledgerexporter.xposed

import com.kurosu.ledgerexporter.model.ParsedTransaction
import com.kurosu.ledgerexporter.parser.DedupKey
import com.kurosu.ledgerexporter.parser.PageFlags
import com.kurosu.ledgerexporter.parser.ParserRegistry

/**
 * 宿主进程内的内存账本。
 *
 * 解析器与 CSV 生成器都是纯 Kotlin + org.json 实现，可以直接在宿主进程中复用；
 * 数据只在当前宿主进程生命周期内按去重键合并，导出时再按用户选择的区间筛选。
 */
object HostLedger {

    data class IngestSummary(
        val parsedCount: Int,
        val insertedCount: Int,
        val earliestTxMillis: Long,
        val latestTxMillis: Long,
        val hasMore: Boolean,
        val totalCount: Int,
    )

    private val rows = LinkedHashMap<String, ParsedTransaction>()
    private var platform = ""

    @Synchronized
    fun prepare(platformName: String) {
        if (platform.isNotEmpty() && platform != platformName) rows.clear()
        platform = platformName
    }

    @Synchronized
    fun ingest(
        platformName: String,
        source: String,
        urlOrOp: String,
        payload: String,
    ): IngestSummary {
        prepare(platformName)
        val parsed = runCatching {
            ParserRegistry.parse(platformName, source, urlOrOp, payload)
        }.getOrElse { emptyList() }
        var inserted = 0
        var earliest = Long.MAX_VALUE
        var latest = Long.MIN_VALUE
        for (tx in parsed) {
            if (tx.txTimeMillis <= 0L || tx.amountCents < 0L) continue
            earliest = minOf(earliest, tx.txTimeMillis)
            latest = maxOf(latest, tx.txTimeMillis)
            val key = DedupKey.of(tx)
            val existing = rows[key]
            if (existing == null) {
                rows[key] = tx
                inserted++
            } else {
                rows[key] = merge(existing, tx)
            }
        }
        return IngestSummary(
            parsedCount = parsed.size,
            insertedCount = inserted,
            earliestTxMillis = if (earliest == Long.MAX_VALUE) 0L else earliest,
            latestTxMillis = if (latest == Long.MIN_VALUE) 0L else latest,
            hasMore = PageFlags.hasMore(payload),
            totalCount = rows.size,
        )
    }

    @Synchronized
    fun totalCount(): Int = rows.size

    @Synchronized
    fun exportRows(platformName: String, fromMillis: Long, toMillis: Long): List<ParsedTransaction> =
        rows.values
            .filter { tx ->
                tx.platform.name.equals(platformName, ignoreCase = true) &&
                    tx.txTimeMillis >= fromMillis &&
                    tx.txTimeMillis < toMillis
            }
            .sortedBy { it.txTimeMillis }

    private fun merge(old: ParsedTransaction, new: ParsedTransaction): ParsedTransaction = old.copy(
        counterparty = old.counterparty.ifEmpty { new.counterparty },
        itemTitle = old.itemTitle.ifEmpty { new.itemTitle },
        payMethod = old.payMethod.ifEmpty { new.payMethod },
        status = old.status.ifEmpty { new.status },
        category = old.category.ifEmpty { new.category },
        platformTxId = old.platformTxId.ifEmpty { new.platformTxId },
        merchantOrderId = old.merchantOrderId.ifEmpty { new.merchantOrderId },
        remark = old.remark.ifEmpty { new.remark },
    )
}
