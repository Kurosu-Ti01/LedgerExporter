package dev.kurosu.ledgerexporter

import dev.kurosu.ledgerexporter.export.ExportFilter
import dev.kurosu.ledgerexporter.model.ParsedTransaction
import dev.kurosu.ledgerexporter.model.Platform
import dev.kurosu.ledgerexporter.model.TxDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class ExportFilterTest {

    private fun tx(
        direction: TxDirection = TxDirection.EXPENSE,
        amountCents: Long,
        timeMillis: Long = 1_704_153_600_000L,
        counterparty: String = "",
        itemTitle: String = "美团外卖",
        status: String = "2",
        category: String = "餐饮美食",
        merchantOrderId: String = "",
        platformTxId: String = "",
    ) = ParsedTransaction(
        platform = Platform.ALIPAY,
        txTimeMillis = timeMillis,
        direction = direction,
        amountCents = amountCents,
        counterparty = counterparty,
        itemTitle = itemTitle,
        status = status,
        category = category,
        merchantOrderId = merchantOrderId,
        platformTxId = platformTxId,
    )

    @Test
    fun zeroAmountRowsAreKeptWhenOptionDisabled() {
        val zero = tx(amountCents = 0L, platformTxId = "z1")
        val normal = tx(amountCents = 500L, platformTxId = "n1")
        val result = ExportFilter.apply(listOf(zero, normal), ignoreZeroAmount = false, ignoreRefunded = false)
        assertEquals(listOf(zero, normal), result)
    }

    @Test
    fun zeroAmountRowsAreRemovedWhenOptionEnabled() {
        val zero = tx(amountCents = 0L, platformTxId = "z1")
        val normal = tx(amountCents = 500L, platformTxId = "n1")
        val result = ExportFilter.apply(listOf(zero, normal), ignoreZeroAmount = true, ignoreRefunded = false)
        assertEquals(listOf(normal), result)
    }

    @Test
    fun refundLinkedByPlatformTxIdPrefixIsRemoved() {
        val payment = tx(
            amountCents = 8639L,
            timeMillis = 1_704_153_600_000L,
            itemTitle = "德国蔡司镜片",
            platformTxId = "2026102623001125051410220426",
        )
        val refund = tx(
            amountCents = 8639L,
            timeMillis = 1_704_154_600_000L,
            itemTitle = "退款-不同说明",
            category = "退款",
            platformTxId = "2026102623001125051410220426_3316979137105026572_advance",
        )
        val other = tx(amountCents = 8639L, itemTitle = "其他商品", platformTxId = "other")
        val result = ExportFilter.apply(listOf(payment, refund, other), ignoreZeroAmount = false, ignoreRefunded = true)
        assertEquals(listOf(other), result)
    }

    @Test
    fun refundLinkedByTitlePrefixIsRemoved() {
        val payment = tx(
            amountCents = 1990L,
            timeMillis = 1_704_153_600_000L,
            itemTitle = "美团外卖",
            platformTxId = "p1",
        )
        val refund = tx(
            amountCents = 1990L,
            timeMillis = 1_704_154_600_000L,
            itemTitle = "退款-美团外卖",
            category = "退款",
            platformTxId = "r-store-12345",
        )
        val result = ExportFilter.apply(listOf(payment, refund), ignoreZeroAmount = false, ignoreRefunded = true)
        assertEquals(emptyList<ParsedTransaction>(), result)
    }

    @Test
    fun fundRefundWithSuffixTitleIsRemoved() {
        val payment = tx(
            amountCents = 200_000L,
            timeMillis = 1_704_153_600_000L,
            itemTitle = "蚂蚁财富-天弘半导体材料设备指数C-买入",
            platformTxId = "20260629001080012204050048555887",
        )
        val refund = tx(
            amountCents = 200_000L,
            timeMillis = 1_704_154_600_000L,
            itemTitle = "蚂蚁财富-天弘半导体材料设备指数C-买入退款",
            category = "退款",
            platformTxId = "20260629001080100004050082139973",
        )
        val result = ExportFilter.apply(listOf(payment, refund), ignoreZeroAmount = false, ignoreRefunded = true)
        assertEquals(emptyList<ParsedTransaction>(), result)
    }

    @Test
    fun refundKeywordRequiresSameCounterpartyWhenNoOtherLink() {
        val payment = tx(amountCents = 1990L, counterparty = "商户甲", platformTxId = "p1")
        val refund = tx(
            amountCents = 1990L,
            timeMillis = 1_704_154_600_000L,
            counterparty = "商户乙",
            itemTitle = "退款",
            category = "退款",
            platformTxId = "r1",
        )
        val result = ExportFilter.apply(listOf(payment, refund), ignoreZeroAmount = false, ignoreRefunded = true)
        assertEquals(listOf(payment, refund), result)
    }

    @Test
    fun partialRefundWithDifferentAmountIsKept() {
        val payment = tx(
            amountCents = 3349L,
            itemTitle = "高德打车订单",
            category = "交通出行",
            platformTxId = "2026082023001425051418376471",
        )
        val refund = tx(
            amountCents = 386L,
            timeMillis = 1_704_154_600_000L,
            itemTitle = "退款-高德打车订单",
            category = "交通出行",
            platformTxId = "2026082023001425051418376471_a_10173838009540079535379675_1_386",
        )
        val result = ExportFilter.apply(listOf(payment, refund), ignoreZeroAmount = false, ignoreRefunded = true)
        assertEquals(listOf(payment, refund), result)
    }

    @Test
    fun refundBeforePaymentIsNotPaired() {
        val refund = tx(
            amountCents = 1990L,
            timeMillis = 1_704_153_000_000L,
            itemTitle = "退款-美团外卖",
            category = "退款",
            platformTxId = "p1_refund",
        )
        val payment = tx(
            amountCents = 1990L,
            timeMillis = 1_704_154_000_000L,
            itemTitle = "美团外卖",
            platformTxId = "p1",
        )
        val result = ExportFilter.apply(listOf(refund, payment), ignoreZeroAmount = false, ignoreRefunded = true)
        assertEquals(listOf(refund, payment), result)
    }

    @Test
    fun sameMerchantOrderIdPairsRefund() {
        val payment = tx(
            amountCents = 1990L,
            itemTitle = "商品A",
            merchantOrderId = "m1",
            platformTxId = "p1",
        )
        val refund = tx(
            amountCents = 1990L,
            timeMillis = 1_704_154_600_000L,
            itemTitle = "退款-其他说明",
            category = "退款",
            merchantOrderId = "m1",
            platformTxId = "r1",
        )
        val result = ExportFilter.apply(listOf(payment, refund), ignoreZeroAmount = false, ignoreRefunded = true)
        assertEquals(emptyList<ParsedTransaction>(), result)
    }

    @Test
    fun zeroAndRefundOptionsWorkTogether() {
        val zero = tx(amountCents = 0L, platformTxId = "z1")
        val payment = tx(amountCents = 1990L, platformTxId = "p1")
        val refund = tx(
            amountCents = 1990L,
            timeMillis = 1_704_154_600_000L,
            itemTitle = "退款-美团外卖",
            category = "退款",
            platformTxId = "p1_refund",
        )
        val kept = tx(amountCents = 500L, platformTxId = "k1")
        val result = ExportFilter.apply(listOf(zero, payment, refund, kept), ignoreZeroAmount = true, ignoreRefunded = true)
        assertEquals(listOf(kept), result)
    }
}
