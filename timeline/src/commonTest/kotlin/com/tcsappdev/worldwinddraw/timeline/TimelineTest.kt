package com.tcsappdev.worldwinddraw.timeline

import kotlin.test.Test
import kotlin.test.assertEquals

class TimelineTest {
    private data class Step(
        override val durationMs: Long,
        override val holdMs: Long = 0,
        override val together: Boolean = false,
        val replacesScene: Boolean = false,
    ) : TimelineStep

    private val clash: StepClash<Step> = { step, other -> step.replacesScene && other.replacesScene }

    @Test
    fun togetherStepsShareAGroupUnlessTheyClash() {
        val steps = listOf(
            Step(4_000, together = true),
            Step(1_000, 1_000, together = true, replacesScene = true),
            Step(1_000, 1_000, together = true, replacesScene = true),
            Step(4_000),
        )
        assertEquals(listOf(listOf(0, 1), listOf(2), listOf(3)), steps.groups(clash))
        assertEquals(listOf(listOf(0, 1, 2), listOf(3)), steps.groups())
        assertEquals(4_000L + 2_000L + 4_000L, steps.schedule(clash).totalMs)
        assertEquals(listOf(false, true, false, true), steps.indices.map { steps.canJoin(it, clash) })
    }

    @Test
    fun scheduleKnowsWhatPlaysWhen() {
        val schedule = listOf(Step(1_000, 500), Step(2_000, together = true), Step(1_000)).schedule()
        assertEquals(listOf(0L, 2_000L), schedule.groups.map { it.startMs })
        assertEquals(3_000L, schedule.totalMs)
        assertEquals(0, schedule.groupAt(-5))
        assertEquals(0, schedule.groupAt(1_999))
        assertEquals(1, schedule.groupAt(2_000))
    }

    @Test
    fun playerRunsToTheEndAndTellsEachGroup() {
        val schedule = listOf(Step(1_000), Step(1_000)).schedule()
        val frames = ArrayList<Long>()
        val started = ArrayList<Int>()
        var finished = 0
        val player = schedule.player(0, schedule.totalMs, onFrame = { ms, _ -> frames += ms }, onGroup = { started += it }, onFinished = { finished++ })
        repeat(5) { player.onTick(600) }
        assertEquals(listOf(600L, 1_200L, 1_800L, 2_000L), frames)
        assertEquals(listOf(0, 1), started)
        assertEquals(1, finished)
    }

    @Test
    fun loopingPlayerJumpsBack() {
        val schedule = listOf(Step(1_000)).schedule()
        val jumps = ArrayList<Long>()
        var finished = false
        val player = schedule.player(0, 1_000, loop = true, loopMs = 200, onFrame = { ms, jumped -> if (jumped) jumps += ms }, onFinished = { finished = true })
        repeat(4) { player.onTick(500) }
        assertEquals(listOf(200L, 200L), jumps)
        assertEquals(false, finished)
    }
}
