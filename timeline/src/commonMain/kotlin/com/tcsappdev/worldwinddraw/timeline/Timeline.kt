package com.tcsappdev.worldwinddraw.timeline

import com.tcsappdev.worldwinddraw.core.animation.Animatable

/**
 * One step of a timeline. Steps play one after another; when a step ends, the scene stays as it is for [holdMs]. A step that is
 * [together] starts at the same time as the step before it instead of after it.
 *
 * What a step does (a transition, a route, a camera flight) is the host's: it implements this on its own step types.
 */
public interface TimelineStep {
    /** How long the step moves, in milliseconds. */
    public val durationMs: Long

    /** How long the scene then stays still before the next step, in milliseconds. */
    public val holdMs: Long

    /** Whether the step starts with the step before it. */
    public val together: Boolean
}

/**
 * Says when [step] can't play in a group that already has [other] in it, even though [step] is [TimelineStep.together] (for example two
 * steps that both replace the whole drawing). Such a step starts a group of its own.
 */
public typealias StepClash<T> = (step: T, other: T) -> Boolean

/**
 * The steps that play at the same time, as groups of their indices, in order. A step joins the group before it if it is
 * [TimelineStep.together] and does not [clash] with a step already in it.
 */
public fun <T : TimelineStep> List<T>.groups(clash: StepClash<T> = { _, _ -> false }): List<List<Int>> = groupsOf(this, clash) { this[it].together }

/** Whether the step at [index] could start together with the step before it (see [groups]). */
public fun <T : TimelineStep> List<T>.canJoin(index: Int, clash: StepClash<T> = { _, _ -> false }): Boolean =
    index in 1..lastIndex && groupsOf(this, clash) { it == index || this[it].together }.none { it.first() == index }

/** When each group of steps starts and how long it lasts (see [Schedule]). */
public fun <T : TimelineStep> List<T>.schedule(clash: StepClash<T> = { _, _ -> false }): Schedule {
    var startMs = 0L
    return Schedule(
        groups(clash).map { group ->
            val length = group.maxOf { this[it].durationMs + this[it].holdMs }
            Schedule.Span(group, startMs, length).also { startMs += length }
        },
    )
}

private fun <T> groupsOf(steps: List<T>, clash: StepClash<T>, together: (Int) -> Boolean): List<List<Int>> {
    val groups = ArrayList<MutableList<Int>>()
    steps.forEachIndexed { index, step ->
        val last = groups.lastOrNull()
        if (last != null && together(index) && last.none { clash(step, steps[it]) }) last += index else groups += mutableListOf(index)
    }
    return groups
}

/**
 * The timing of a timeline: its groups of steps (see [groups]) one after another. A group lasts as long as its longest step, hold included.
 *
 * It does not draw anything: the host draws the moment it is given (see [player]), so it can also show any moment at once, for example while
 * the person drags along a time bar.
 */
public class Schedule(public val groups: List<Span>) {
    /** A group: the indices of its [steps], when it starts and how long it lasts (the longest step and its hold), in milliseconds. */
    public class Span(public val steps: List<Int>, public val startMs: Long, public val lengthMs: Long) {
        /** When the group ends: when the next one starts. */
        public val endMs: Long get() = startMs + lengthMs
    }

    /** How long the whole timeline lasts, holds included. */
    public val totalMs: Long = groups.lastOrNull()?.endMs ?: 0L

    /** The group that is playing at [ms]: the last one that has started (the first one before the start). */
    public fun groupAt(ms: Long): Int = groups.indexOfLast { it.startMs <= ms }.coerceAtLeast(0)

    /**
     * Plays from [fromMs] to [toMs]: an [Animatable] to play on the draw engine, which calls [onFrame] with the moment to draw on every
     * tick. [onGroup] is called when a group starts playing (with its index), [onFinished] once at the end. With [loop] it starts again
     * from [loopMs] at the end, and [onFrame] is told the moment jumped back; then it plays until it is stopped.
     */
    public fun player(
        fromMs: Long,
        toMs: Long,
        loop: Boolean = false,
        loopMs: Long = 0L,
        onFrame: (ms: Long, jumped: Boolean) -> Unit,
        onGroup: (group: Int) -> Unit = {},
        onFinished: () -> Unit = {},
    ): Animatable = object : Animatable {
        private var ms = fromMs
        private var group = -1
        private var finished = false

        override fun onTick(deltaMs: Long) {
            if (finished) return
            ms = (ms + deltaMs).coerceAtMost(toMs)
            onFrame(ms, false)
            val g = groupAt(ms)
            if (g != group && groups.isNotEmpty()) {
                group = g
                onGroup(g)
            }
            if (ms < toMs) return
            if (loop && toMs > loopMs) {
                ms = loopMs
                onFrame(ms, true)
            } else {
                finished = true
                onFinished()
            }
        }
    }
}
