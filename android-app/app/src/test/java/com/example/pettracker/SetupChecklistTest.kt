package com.example.pettracker

import com.example.pettracker.SetupChecklist.State
import com.example.pettracker.SetupChecklist.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupChecklistTest {

    @Test
    fun newAccount() {
        val state = State(pet = false, collar = false, feeder = false, schedule = false)
        assertEquals("0 of 4 done", SetupChecklist.progressText(state))
        assertEquals(Step.PET, SetupChecklist.nextStep(state))
        assertTrue(SetupChecklist.shouldShow(state, hidden = false))
    }

    @Test
    fun skippedTheFeeder() {
        val state = State(pet = true, collar = true, feeder = false, schedule = false)
        assertEquals("2 of 4 done", SetupChecklist.progressText(state))
        assertEquals(Step.FEEDER, SetupChecklist.nextStep(state))
        assertTrue(state.isDone(Step.COLLAR))
        assertFalse(state.isDone(Step.SCHEDULE))
    }

    @Test
    fun allDoneHidesTheCard() {
        val state = State(pet = true, collar = true, feeder = true, schedule = true)
        assertTrue(SetupChecklist.isComplete(state))
        assertNull(SetupChecklist.nextStep(state))
        assertFalse(SetupChecklist.shouldShow(state, hidden = false))
    }

    @Test
    fun hideButton() {
        val state = State(pet = true, collar = false, feeder = false, schedule = false)
        assertFalse(SetupChecklist.shouldShow(state, hidden = true))
    }
}
