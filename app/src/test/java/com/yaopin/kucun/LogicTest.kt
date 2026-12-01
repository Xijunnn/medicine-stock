package com.yaopin.kucun

import com.yaopin.kucun.data.Fefo
import com.yaopin.kucun.data.Lot
import com.yaopin.kucun.io.Csv
import com.yaopin.kucun.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class LogicTest {
    private fun lot(id: Long, exp: Long, qty: Int) = Lot(id = id, productId = 1, expiryEpochDay = exp, qtyIn = qty, qtyRemaining = qty)

    @Test fun fefoTakesNearestExpiryFirst() {
        val plan = Fefo.plan(listOf(lot(1, 300, 5), lot(2, 100, 3), lot(3, 200, 10)), 6)
        assertEquals(listOf(2L to 3, 3L to 3), plan.picks.map { it.first.id to it.second })
        assertEquals(0, plan.shortage)
    }

    @Test fun fefoReportsShortage() {
        val plan = Fefo.plan(listOf(lot(1, 100, 2), lot(2, 50, 0)), 5)
        assertEquals(3, plan.shortage)
        assertEquals(1, plan.picks.size)
    }

    @Test fun versionCompare() {
        assert(Updater.compareVersions("1.0.12", "1.0.9") > 0)
        assertEquals(0, Updater.compareVersions("1.0.3", "1.0.3"))
        assert(Updater.compareVersions("1.0.3", "1.1.0") < 0)
    }

    @Test fun csvTemplateParses() {
        val r = Csv.parseImport(Csv.decode(Csv.template().toByteArray()))
        assertEquals(0, r.errors.size)
        assertEquals(LocalDate.of(2027, 5, 31), r.rows[0].expiry)
    }
}
