package com.kurosu.ledgerexporter

import com.kurosu.ledgerexporter.export.CsvExportOptions
import com.kurosu.ledgerexporter.export.CsvExporter
import com.kurosu.ledgerexporter.model.ParsedTransaction
import com.kurosu.ledgerexporter.model.Platform
import com.kurosu.ledgerexporter.model.TxDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class CsvExporterTest {

    private fun transaction(
        counterparty: String = "美团",
        itemTitle: String = "美团外卖",
        platformTxId: String = "4200001234202401021234567890",
        remark: String = "",
    ) = ParsedTransaction(
        platform = Platform.WECHAT,
        txTimeMillis = 1_704_153_600_000L,
        direction = TxDirection.EXPENSE,
        amountCents = 1850L,
        counterparty = counterparty,
        itemTitle = itemTitle,
        payMethod = "零钱",
        status = "支付成功",
        category = "餐饮美食",
        platformTxId = platformTxId,
        merchantOrderId = "",
        remark = remark,
    )

    @Test
    fun headerHasTwelveStandardColumns() {
        val csv = CsvExporter.toCsv(emptyList(), CsvExportOptions(includeBom = false))
        val lines = csv.split("\r\n")
        assertEquals(
            "交易时间,来源平台,收支类型,金额,交易对方,商品说明,支付方式,交易状态,分类,平台单号,商户单号,备注",
            lines.first(),
        )
        assertEquals(12, CsvExporter.HEADER.size)
    }

    @Test
    fun bomIsWrittenAsUtf8Bytes() {
        val output = ByteArrayOutputStream()
        CsvExporter.write(output, listOf(transaction()))
        val bytes = output.toByteArray()
        assertEquals(0xEF, bytes[0].toInt() and 0xFF)
        assertEquals(0xBB, bytes[1].toInt() and 0xFF)
        assertEquals(0xBF, bytes[2].toInt() and 0xFF)
    }

    @Test
    fun bomCanBeDisabled() {
        val output = ByteArrayOutputStream()
        CsvExporter.write(output, listOf(transaction()), CsvExportOptions(includeBom = false))
        val text = output.toString(Charsets.UTF_8.name())
        assertFalse(text.startsWith("\uFEFF"))
        assertTrue(text.startsWith("交易时间,"))
    }

    @Test
    fun rowKeepsStandardFieldOrder() {
        val csv = CsvExporter.toCsv(listOf(transaction()), CsvExportOptions(includeBom = false, guardLongNumbers = false))
        val row = csv.split("\r\n")[1].split(",")
        assertTrue(row[0].matches(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")))
        assertEquals("微信", row[1])
        assertEquals("支出", row[2])
        assertEquals("18.50", row[3])
        assertEquals("美团", row[4])
        assertEquals("美团外卖", row[5])
        assertEquals("零钱", row[6])
        assertEquals("支付成功", row[7])
        assertEquals("餐饮美食", row[8])
        assertEquals("4200001234202401021234567890", row[9])
    }

    @Test
    fun longNumbersAreGuardedAgainstScientificNotation() {
        val csv = CsvExporter.toCsv(listOf(transaction()), CsvExportOptions(includeBom = false))
        assertTrue(csv.contains("\t4200001234202401021234567890"))
    }

    @Test
    fun shortNumbersAreNotGuarded() {
        val csv = CsvExporter.toCsv(
            listOf(transaction(platformTxId = "123456")),
            CsvExportOptions(includeBom = false),
        )
        assertTrue(csv.contains(",123456,"))
        assertFalse(csv.contains("\t123456"))
    }

    @Test
    fun fieldsWithDelimitersAreQuotedAndEscaped() {
        val csv = CsvExporter.toCsv(
            listOf(
                transaction(
                    counterparty = "张三,李四",
                    itemTitle = "他说\"好\"",
                    platformTxId = "abc",
                    remark = "第一行\n第二行",
                ),
            ),
            CsvExportOptions(includeBom = false),
        )
        assertTrue(csv.contains("\"张三,李四\""))
        assertTrue(csv.contains("\"他说\"\"好\"\"\""))
        assertTrue(csv.contains("\"第一行\n第二行\""))
    }

    @Test
    fun exportKeepsInputOrder() {
        val early = transaction(counterparty = "早", platformTxId = "a1").copy(txTimeMillis = 1_700_000_000_000L)
        val late = transaction(counterparty = "晚", platformTxId = "a2").copy(txTimeMillis = 1_710_000_000_000L)
        val csv = CsvExporter.toCsv(listOf(early, late), CsvExportOptions(includeBom = false))
        val lines = csv.split("\r\n")
        assertTrue(lines[1].contains("早"))
        assertTrue(lines[2].contains("晚"))
    }
}
