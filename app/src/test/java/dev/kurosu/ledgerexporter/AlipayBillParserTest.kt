package dev.kurosu.ledgerexporter

import dev.kurosu.ledgerexporter.model.Platform
import dev.kurosu.ledgerexporter.model.TxDirection
import dev.kurosu.ledgerexporter.parser.AlipayBillParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlipayBillParserTest {

    private val listPayload = """
        {"result":{"billListItems":[
          {"bizInNo":"2024010222001234567890","consumeTitle":"盒马","oppositeName":"盒马鲜生",
           "consumeFee":"-58.80","gmtCreate":"2024-01-02 19:30:00","consumeStatus":"交易成功",
           "categoryName":"餐饮美食","fundTool":"花呗"},
          {"bizInNo":"2024010322009999","consumeTitle":"余额宝收益","oppositeName":"余额宝",
           "consumeFee":"+2.35","gmtCreate":"2024-01-03 08:00:00","consumeStatus":"已到账"}
        ]}}
    """.trimIndent()

    @Test
    fun parsesBillListItems() {
        val items = AlipayBillParser.parse("alipay_h5_rpc", "alipay.mobile.bill.queryBillList", listPayload)
        assertEquals(2, items.size)

        val expense = items[0]
        assertEquals(Platform.ALIPAY, expense.platform)
        assertEquals(TxDirection.EXPENSE, expense.direction)
        assertEquals(5880L, expense.amountCents)
        assertEquals("2024010222001234567890", expense.platformTxId)
        assertEquals("盒马鲜生", expense.counterparty)
        assertEquals("盒马", expense.itemTitle)
        assertEquals("花呗", expense.payMethod)
        assertEquals("餐饮美食", expense.category)

        val income = items[1]
        assertEquals(TxDirection.INCOME, income.direction)
        assertEquals(235L, income.amountCents)
    }

    @Test
    fun parsesTopLevelArrayPayload() {
        val payload = """[{"tradeNo":"t1","amount":"12.00","time":1704153600,"merchantName":"便利店"}]"""
        val items = AlipayBillParser.parse("alipay_sync", "syncMessage", payload)
        assertEquals(1, items.size)
        assertEquals(1200L, items.single().amountCents)
        assertEquals("便利店", items.single().counterparty)
    }

    @Test
    fun ignoresUnrelatedNodes() {
        val payload = """{"bizInNo":"x","consumeTitle":"没有金额和时间"}"""
        assertTrue(AlipayBillParser.parse("s", "u", payload).isEmpty())
    }

}
