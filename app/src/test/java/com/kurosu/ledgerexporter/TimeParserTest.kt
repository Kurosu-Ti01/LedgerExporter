package com.kurosu.ledgerexporter

import com.kurosu.ledgerexporter.parser.TimeParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class TimeParserTest {

    @Test
    fun secondsAreUpgradedToMillis() {
        assertEquals(1_700_000_000_000L, TimeParser.fromText("1700000000"))
    }

    @Test
    fun millisAreKeptAsIs() {
        assertEquals(1_700_000_000_000L, TimeParser.fromText("1700000000000"))
    }

    @Test
    fun dateTimeTextIsParsed() {
        val millis = TimeParser.fromText("2024-01-02 03:04:05")
        assertNotNull(millis)
        Calendar.getInstance().apply { timeInMillis = millis!! }
            .let { calendar ->
                assertEquals(2024, calendar.get(Calendar.YEAR))
                assertEquals(Calendar.JANUARY, calendar.get(Calendar.MONTH))
                assertEquals(2, calendar.get(Calendar.DAY_OF_MONTH))
                assertEquals(3, calendar.get(Calendar.HOUR_OF_DAY))
                assertEquals(4, calendar.get(Calendar.MINUTE))
                assertEquals(5, calendar.get(Calendar.SECOND))
            }
    }

    @Test
    fun dateOnlyTextIsParsed() {
        assertNotNull(TimeParser.fromText("2024/01/02"))
        assertNotNull(TimeParser.fromText("2024年01月02日"))
    }

    @Test
    fun invalidTextReturnsNull() {
        assertNull(TimeParser.fromText(null))
        assertNull(TimeParser.fromText(""))
        assertNull(TimeParser.fromText("null"))
        assertNull(TimeParser.fromText("昨天"))
        assertNull(TimeParser.fromText("0"))
    }

    @Test
    fun monthBoundaryUsesLocalMidnight() {
        val now = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2024, Calendar.MARCH, 15, 10, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val twoMonthsBefore = TimeParser.startOfMonth(monthsBefore = 2, nowMillis = now)
        Calendar.getInstance(TimeZone.getDefault()).apply { timeInMillis = twoMonthsBefore }
            .let { calendar ->
                assertEquals(2024, calendar.get(Calendar.YEAR))
                assertEquals(Calendar.JANUARY, calendar.get(Calendar.MONTH))
                assertEquals(1, calendar.get(Calendar.DAY_OF_MONTH))
                assertEquals(0, calendar.get(Calendar.HOUR_OF_DAY))
            }
    }
}
