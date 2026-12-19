package dev.kurosu.ledgerexporter

import dev.kurosu.ledgerexporter.parser.AmountParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmountParserTest {

    @Test
    fun yuanTextWithSymbolsAndGrouping() {
        assertEquals(-1850L, AmountParser.yuanToCents("-¥18.50"))
        assertEquals(123456L, AmountParser.yuanToCents("￥1,234.56"))
        assertEquals(1200L, AmountParser.yuanToCents("12元"))
        assertEquals(1000L, AmountParser.yuanToCents("+10.00"))
    }

    @Test
    fun yuanRoundingKeepsTwoDecimals() {
        assertEquals(1L, AmountParser.yuanToCents("0.005"))
        assertEquals(999999999L, AmountParser.yuanToCents("9999999.99"))
    }

    @Test
    fun centsTextIsNotRescaled() {
        assertEquals(1250L, AmountParser.centsToCents("1250"))
        assertNull(AmountParser.centsToCents("12.50"))
    }

    @Test
    fun invalidTextReturnsNull() {
        assertNull(AmountParser.yuanToCents(null))
        assertNull(AmountParser.yuanToCents(""))
        assertNull(AmountParser.yuanToCents("--"))
        assertNull(AmountParser.yuanToCents("元"))
    }

    @Test
    fun directionFollowsExplicitSign() {
        assertEquals(true, AmountParser.directionOf("+10.00"))
        assertEquals(false, AmountParser.directionOf("-18.50"))
        assertNull(AmountParser.directionOf("18.50"))
    }

    @Test
    fun formatKeepsTrailingZeros() {
        assertEquals("12.50", AmountParser.formatYuan(1250L))
        assertEquals("0.05", AmountParser.formatYuan(5L))
        assertEquals("0.00", AmountParser.formatYuan(0L))
    }
}
