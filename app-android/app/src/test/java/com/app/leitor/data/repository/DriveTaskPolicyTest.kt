package com.app.leitor.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriveTaskPolicyTest {

    @Test
    fun `backoff segue a escada 15s 45s 2min 5min 15min sem jitter`() {
        assertEquals(15_000L, DriveTaskPolicy.backoffMs(1, random = 0.5))
        assertEquals(45_000L, DriveTaskPolicy.backoffMs(2, random = 0.5))
        assertEquals(120_000L, DriveTaskPolicy.backoffMs(3, random = 0.5))
        assertEquals(300_000L, DriveTaskPolicy.backoffMs(4, random = 0.5))
        assertEquals(900_000L, DriveTaskPolicy.backoffMs(5, random = 0.5))
    }

    @Test
    fun `jitter fica dentro de 20 por cento`() {
        val low = DriveTaskPolicy.backoffMs(2, random = 0.0)
        val high = DriveTaskPolicy.backoffMs(2, random = 0.999)
        assertTrue(low in 36_000L..36_000L + 1)   // 45s * 0.8
        assertTrue(high in 53_900L..54_000L)  // 45s * ~1.2
    }

    @Test
    fun `disjuntor abre no terceiro bloqueio seguido e esfria por 15 minutos`() {
        assertTrue(DriveTaskPolicy.pauseMs(1, random = 0.5) < 60_000L)
        assertTrue(DriveTaskPolicy.pauseMs(2, random = 0.5) < 60_000L)
        assertEquals(15 * 60_000L, DriveTaskPolicy.pauseMs(3, random = 0.5))
    }

    @Test
    fun `primeiros 20 visiveis sao P1 e o restante P2`() {
        assertEquals(1, DriveTaskPolicy.priorityFor(0))
        assertEquals(1, DriveTaskPolicy.priorityFor(19))
        assertEquals(2, DriveTaskPolicy.priorityFor(20))
    }
}
