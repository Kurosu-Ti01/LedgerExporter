package dev.kurosu.ledgerexporter

import dev.kurosu.ledgerexporter.model.Platform
import dev.kurosu.ledgerexporter.model.TxDirection
import dev.kurosu.ledgerexporter.parser.DedupKey
import dev.kurosu.ledgerexporter.parser.PageFlags
import dev.kurosu.ledgerexporter.parser.WeChatBillParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeChatBillParserTest {

    private val listPayload = """
        {"record":[
          {"transid":"4200001234202401021234567890","fee":"-18.50","timestamp":1704153600,
           "description":"美团外卖","counterparty":"美团","pay_method":"零钱","status":"支付成功",
           "category":"餐饮美食"},
          {"transid":"4200009999","total_fee":"2500","time":"2024-01-03 12:00:00","title":"转账",
           "income":"1","counterparty":"张三"}
        ],"has_more":true}
    """.trimIndent()

    @Test
    fun parsesYuanAndCentsFields() {
        val items = WeChatBillParser.parse("wechat_xweb_userroll", "userrolllist", listPayload)
        assertEquals(2, items.size)

        val expense = items[0]
        assertEquals(Platform.WECHAT, expense.platform)
        assertEquals(TxDirection.EXPENSE, expense.direction)
        assertEquals(1850L, expense.amountCents)
        assertEquals("4200001234202401021234567890", expense.platformTxId)
        assertEquals("美团", expense.counterparty)
        assertEquals("美团外卖", expense.itemTitle)
        assertEquals("零钱", expense.payMethod)
        assertEquals("支付成功", expense.status)
        assertEquals("餐饮美食", expense.category)
        assertEquals(1_704_153_600_000L, expense.txTimeMillis)

        val income = items[1]
        assertEquals(TxDirection.INCOME, income.direction)
        assertEquals(2500L, income.amountCents)
        assertEquals("wechat_xweb_userroll", income.rawSource)
    }

    @Test
    fun ignoresNodesWithoutTimeOrAmount() {
        val payload = """{"record":[{"transid":"1","description":"无金额"}],"other":{"fee":"1.00"}}"""
        assertTrue(WeChatBillParser.parse("s", "u", payload).isEmpty())
    }

    @Test
    fun collectsNestedBillArray() {
        val payload = """
            {"data":{"bill_list":[{"bill_id":"b1","total_fee":100,"create_time":1704153600}]}}
        """.trimIndent()
        val items = WeChatBillParser.parse("wechat_cgi", "nativeWXPayCgiTunnel", payload)
        assertEquals(1, items.size)
        assertEquals(100L, items.single().amountCents)
    }


    @Test
    fun dedupKeyPrefersPlatformTxId() {
        val first = WeChatBillParser.parse("s", "u", listPayload).first()
        val reordered = first.copy(itemTitle = "改了标题")
        assertEquals(DedupKey.of(first), DedupKey.of(reordered))
        assertTrue(DedupKey.of(first).startsWith("WECHAT:4200001234202401021234567890"))
    }

    @Test
    fun dedupKeyFallsBackToFingerprint() {
        val noId = WeChatBillParser.parse("s", "u", listPayload).first().copy(platformTxId = "")
        val same = noId.copy(status = "另一种状态")
        val different = noId.copy(amountCents = noId.amountCents + 1)
        assertEquals(DedupKey.of(noId), DedupKey.of(same))
        assertTrue(DedupKey.of(noId) != DedupKey.of(different))
        assertTrue(DedupKey.of(noId).startsWith("WECHAT:h:"))
    }

    @Test
    fun pageFlagsDetectEndOfList() {
        assertFalse(PageFlags.hasMore("""{"has_more":false}"""))
        assertFalse(PageFlags.hasMore("""{"is_over":true}"""))
        assertTrue(PageFlags.hasMore("""{"has_more":true}"""))
    }
}
