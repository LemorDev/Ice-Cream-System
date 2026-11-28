package com.icecreampost.pos.ui.screen.home

import com.icecreampost.pos.data.remote.dto.PosNetIncomeDayDto
import com.icecreampost.pos.ui.component.formatMoney
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class HomeNetIncomeTest {
    private val today = LocalDate.parse("2026-11-15")

    @Test
    fun `seven days keeps booked zero and loss amounts without inventing unsynced dates`() {
        val closings = listOf(
            PosNetIncomeDayDto("2026-11-15", 0),
            PosNetIncomeDayDto("2026-11-08", 4_000),
            PosNetIncomeDayDto("2026-11-09", -83),
            PosNetIncomeDayDto("2026-11-16", 5_000),
        )

        val visible = netIncomeDays(closings, today, days = 7)

        assertEquals(listOf(LocalDate.parse("2026-11-09"), today), visible.map { it.date })
        assertEquals(-83L, visible.sumOf { it.cents })
        assertEquals("-₱0.83", formatMoney(visible.sumOf { it.cents }))
        assertEquals("₱••••", formatMoney(visible.sumOf { it.cents }, visible = false))
    }

    @Test
    fun `thirty days includes the first calendar date and drops older cached records`() {
        val start = LocalDate.parse("2026-10-17")
        val closings = listOf(
            PosNetIncomeDayDto(start.minusDays(1).toString(), 200),
            PosNetIncomeDayDto(start.toString(), 125),
            PosNetIncomeDayDto("invalid", 500),
        )

        assertEquals(listOf(NetIncomeDay(start, 125)), netIncomeDays(closings, today, days = 30))
    }
}
