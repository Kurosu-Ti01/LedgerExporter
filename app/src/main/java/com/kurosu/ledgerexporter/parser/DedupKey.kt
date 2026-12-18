package com.kurosu.ledgerexporter.parser

import com.kurosu.ledgerexporter.model.ParsedTransaction
import java.security.MessageDigest

/**
 * 幂等去重键。
 *
 * 平台提供了交易单号时直接用单号，保证同一笔交易在列表页与详情页命中同一条记录；
 * 没有单号时退化为「时间 + 方向 + 金额 + 对方 + 标题」的 SHA-256 指纹。
 */
object DedupKey {

    fun of(tx: ParsedTransaction): String {
        val txId = tx.platformTxId.trim()
        if (txId.isNotEmpty()) return "${tx.platform.name}:$txId"
        val seed = listOf(
            tx.platform.name,
            tx.txTimeMillis.toString(),
            tx.direction.name,
            tx.amountCents.toString(),
            tx.counterparty,
            tx.itemTitle,
        ).joinToString("|")
        return "${tx.platform.name}:h:${sha256(seed)}"
    }

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (byte in digest) append(((byte.toInt() and 0xFF) + 0x100).toString(16).substring(1))
        }
    }
}
