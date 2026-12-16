package com.liquorbee.mobile.carts

import com.liquorbee.mobile.core.network.Top20RankDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScannerForecastTest {
    @Test fun coversSelectedWeeksInUnits() {
        for (weeks in 1..8) {
            assertEquals(StockForecast(66 * weeks, 66 * weeks - 16), stockForecast(66.0, weeks, 16))
        }
        assertEquals(StockForecast(3, 0), stockForecast(3.0, 1, 3))
        assertEquals(StockForecast(4, 4), stockForecast(3.5, 1, 0))
        assertEquals(StockForecast(0, 0), stockForecast(-2.0, 2, -1))
        assertEquals(StockForecast(12, 0), stockForecast(6.0, 2, 18))
    }

    @Test fun categoryRanksNeverCrossMatchASharedSku() {
        val state = ItemInsightsState(top20 = mapOf(
            "POS-A" to Top20RankDto(rank = 33), "POS-B" to Top20RankDto(rank = 71),
            "SHARED" to Top20RankDto(rank = 3)
        ))
        assertEquals(33, state.top20For("pos-a", "shared", true)?.rank)
        assertEquals(71, state.top20For("pos-b", "shared", true)?.rank)
        assertNull(state.top20For("pos-c", "shared", true))
        assertNull(state.top20For(null, "shared", true))
        assertEquals(3, state.top20For("pos-a", " shared ", false)?.rank)
    }
}
