package com.ashrockd.motosilencer

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class GestureDetectorTest {

    private class FakeScheduler : KeyGestureDetector.TaskScheduler {
        private data class Entry(val runAt: Long, var canceled: Boolean = false, val task: () -> Unit)

        var nowMs: Long = 0L
        private val queue = mutableListOf<Entry>()

        override fun postDelayed(delayMs: Long, task: () -> Unit): KeyGestureDetector.Cancellable {
            val entry = Entry(nowMs + delayMs, task = task)
            queue.add(entry)
            return object : KeyGestureDetector.Cancellable {
                override fun cancel() {
                    entry.canceled = true
                }
            }
        }

        fun advanceBy(ms: Long) {
            val target = nowMs + ms
            while (true) {
                val next = queue.filter { !it.canceled && it.runAt <= target }.minByOrNull { it.runAt } ?: break
                nowMs = next.runAt
                next.canceled = true
                next.task()
            }
            nowMs = target
        }
    }

    private lateinit var scheduler: FakeScheduler
    private var singles = 0
    private var doubles = 0
    private var longs = 0
    private lateinit var detector: KeyGestureDetector

    @Before
    fun setUp() {
        scheduler = FakeScheduler()
        singles = 0
        doubles = 0
        longs = 0
        detector = KeyGestureDetector(
            scheduler = scheduler,
            onSinglePress = { singles++ },
            onDoublePress = { doubles++ },
            onLongPress = { longs++ }
        ).apply {
            longPressMs = 450L
            doublePressWindowMs = 300L
        }
    }

    @Test
    fun longPress_firesImmediatelyAtThresholdAndIgnoresRelease() {
        detector.onKeyDown(eventTimeMs = 0L, repeatCount = 0)
        scheduler.advanceBy(200L)
        detector.onKeyDown(eventTimeMs = 200L, repeatCount = 1)
        assertEquals(0, longs)

        scheduler.advanceBy(250L) // total 450ms
        assertEquals(1, longs)

        detector.onKeyUp(eventTimeMs = 600L)
        assertEquals(1, longs)
        assertEquals(0, singles)
        assertEquals(0, doubles)
    }

    @Test
    fun shortPress_doesNotTriggerLongPress() {
        detector.onKeyDown(eventTimeMs = 0L, repeatCount = 0)
        scheduler.advanceBy(150L)
        detector.onKeyUp(eventTimeMs = 150L)
        scheduler.advanceBy(1000L)
        assertEquals(0, longs)
        assertEquals(0, singles)
        assertEquals(0, doubles)
    }

    @Test
    fun doublePress_firesWhenEnabled() {
        detector.doublePressEnabled = true
        detector.singlePressEnabled = true

        detector.onKeyDown(0L, 0)
        scheduler.advanceBy(80L)
        detector.onKeyUp(80L)

        scheduler.advanceBy(100L)
        detector.onKeyDown(180L, 0)
        scheduler.advanceBy(70L)
        detector.onKeyUp(250L)

        scheduler.advanceBy(500L)
        assertEquals(1, doubles)
        assertEquals(0, singles)
        assertEquals(0, longs)
    }

    @Test
    fun singlePress_waitsForWindowWhenDoublePressEnabled() {
        detector.doublePressEnabled = true
        detector.singlePressEnabled = true

        detector.onKeyDown(0L, 0)
        scheduler.advanceBy(80L)
        detector.onKeyUp(80L)
        assertEquals(0, singles)

        scheduler.advanceBy(300L)
        assertEquals(1, singles)
        assertEquals(0, doubles)
    }

    @Test
    fun cancel_abortsPendingLongPress() {
        detector.onKeyDown(0L, 0)
        scheduler.advanceBy(200L)
        detector.onCancel()
        scheduler.advanceBy(600L)
        assertEquals(0, longs)
    }
}
