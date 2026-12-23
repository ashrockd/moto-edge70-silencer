package com.ashrockd.motosilencer

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class PttGestureAdapterTest {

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
    private var filterGhostUp = true
    private lateinit var detector: KeyGestureDetector
    private lateinit var adapter: PttGestureAdapter

    @Before
    fun setUp() {
        scheduler = FakeScheduler()
        singles = 0
        doubles = 0
        longs = 0
        filterGhostUp = true
        detector = KeyGestureDetector(
            scheduler = scheduler,
            onSinglePress = { singles++ },
            onDoublePress = { doubles++ },
            onLongPress = { longs++ }
        ).apply {
            longPressMs = 350L
            doublePressWindowMs = 300L
        }
        adapter = PttGestureAdapter(
            detector = detector,
            isGhostUpFilterEnabled = { filterGhostUp }
        )
    }

    @Test
    fun android17GhostUp_doesNotCancelLongPress() {
        adapter.onPttDown(0L)
        // Android 17 MykeyGestureManager emits instant PTT.up in same millisecond
        adapter.onPttUp(1L)

        scheduler.advanceBy(350L)
        assertEquals(1, longs)

        // Real physical release arrives later
        adapter.onPttUp(700L)
        assertEquals(1, longs)
        assertEquals(0, singles)
    }

    @Test
    fun android17ShortTapInForeground_doesNotTriggerLongPress() {
        adapter.onPttDown(0L)
        adapter.onPttUp(1L) // ghost UP
        scheduler.advanceBy(120L)
        adapter.onPttUp(121L) // real release

        scheduler.advanceBy(500L)
        assertEquals(0, longs)
    }

    @Test
    fun android17ShortTapBatchedInBackground_secondUpStillCancelsHold() {
        // Simulate BroadcastQueueModernImpl flushing PTT.down + ghost UP + real UP in a tight burst
        adapter.onPttDown(500L)
        adapter.onPttUp(502L) // 1st UP skipped as ghost
        adapter.onPttUp(505L) // 2nd UP treated as real release

        scheduler.advanceBy(500L)
        assertEquals(0, longs)
    }

    @Test
    fun ghostFilterOff_everyUpCancelsHold() {
        filterGhostUp = false
        adapter.onPttDown(0L)
        adapter.onPttUp(2L)

        scheduler.advanceBy(500L)
        assertEquals(0, longs)
    }

    @Test
    fun android16CleanPtt_longPressFiresAndReleaseIsClean() {
        filterGhostUp = false
        adapter.onPttDown(100L)
        scheduler.advanceBy(350L)
        assertEquals(1, longs)

        adapter.onPttUp(650L)
        assertEquals(1, longs)
    }
}
