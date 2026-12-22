package com.ashrockd.motosilencer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CycleLogicTest {

    @Test
    fun threeWayOnePlusCycle_loopsRingVibrateSilent() {
        assertEquals(AlertMode.VIBRATE, CycleLogic.nextCycleMode(AlertMode.RING, includeDnd = false))
        assertEquals(AlertMode.SILENT, CycleLogic.nextCycleMode(AlertMode.VIBRATE, includeDnd = false))
        assertEquals(AlertMode.RING, CycleLogic.nextCycleMode(AlertMode.SILENT, includeDnd = false))
        assertEquals(AlertMode.RING, CycleLogic.nextCycleMode(AlertMode.DND, includeDnd = false))
    }

    @Test
    fun fourWayCycle_includesDnd() {
        assertEquals(AlertMode.VIBRATE, CycleLogic.nextCycleMode(AlertMode.RING, includeDnd = true))
        assertEquals(AlertMode.SILENT, CycleLogic.nextCycleMode(AlertMode.VIBRATE, includeDnd = true))
        assertEquals(AlertMode.DND, CycleLogic.nextCycleMode(AlertMode.SILENT, includeDnd = true))
        assertEquals(AlertMode.RING, CycleLogic.nextCycleMode(AlertMode.DND, includeDnd = true))
    }

    @Test
    fun resolveTargetMode_noneReturnsNull() {
        assertNull(CycleLogic.resolveTargetMode(KeyAction.NONE, AlertMode.RING, includeDndInCycle = false))
    }

    @Test
    fun resolveTargetMode_toggleDndRestoresPreviousMode() {
        assertEquals(
            AlertMode.DND,
            CycleLogic.resolveTargetMode(KeyAction.TOGGLE_DND, AlertMode.VIBRATE, includeDndInCycle = false, previousNonDndMode = AlertMode.VIBRATE)
        )
        assertEquals(
            AlertMode.VIBRATE,
            CycleLogic.resolveTargetMode(KeyAction.TOGGLE_DND, AlertMode.DND, includeDndInCycle = false, previousNonDndMode = AlertMode.VIBRATE)
        )
    }

    @Test
    fun resolveTargetMode_toggleRingSilent() {
        assertEquals(AlertMode.SILENT, CycleLogic.resolveTargetMode(KeyAction.TOGGLE_RING_SILENT, AlertMode.RING, false))
        assertEquals(AlertMode.SILENT, CycleLogic.resolveTargetMode(KeyAction.TOGGLE_RING_SILENT, AlertMode.VIBRATE, false))
        assertEquals(AlertMode.RING, CycleLogic.resolveTargetMode(KeyAction.TOGGLE_RING_SILENT, AlertMode.SILENT, false))
        assertEquals(AlertMode.RING, CycleLogic.resolveTargetMode(KeyAction.TOGGLE_RING_SILENT, AlertMode.DND, false))
    }
}
