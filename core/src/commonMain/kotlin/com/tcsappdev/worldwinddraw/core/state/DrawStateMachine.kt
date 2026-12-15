package com.tcsappdev.worldwinddraw.core.state

import com.tcsappdev.worldwinddraw.core.history.Command
import com.tcsappdev.worldwinddraw.core.history.CompositeCommand
import com.tcsappdev.worldwinddraw.core.history.HistoryManager
import com.tcsappdev.worldwinddraw.core.overlay.OverlayEngine
import com.tcsappdev.worldwinddraw.core.repository.EntityRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private val DRAWING_SESSION = Any()

/**
 * Holds the draw engine's live [DrawEngineState] and exposes it reactively via [state].
 *
 * [state] is deliberately exposed as [StateFlow] (via [asStateFlow]), never the
 * underlying [MutableStateFlow] — this is the only place state actually changes, and
 * only through [onEvent] routing into [DrawEngineReducer]. Exposing the mutable type
 * directly would let external code overwrite state without going through the reducer.
 *
 * **Undo/redo is scoped to a session**, not global: either drawing one new shape, or editing one
 * existing entity. Inside a session each step — placing, moving or inserting a point of the
 * draft ([ReduceResult.modeChange], applied through [SetModeCommand]), or moving/adding a
 * vertex of the entity being edited — is an undo step. When the session ends (finishing or
 * abandoning the drawing, leaving edit mode, or editing a different entity) the history is
 * cleared, and so is what could be undone: finishing a shape is not itself something undo can
 * take back, so undo can never delete a whole shape you just finished. (Deleting a shape is the
 * one thing that ends a session AND stays undoable — undo restores it.) Starting a session is
 * likewise not a step. A host that runs its own commands through the same [HistoryManager] loses
 * them at these boundaries too.
 *
 * [ReduceResult.commands] are handed to [historyManager], which both executes them
 * (mutating [entityRepository]) and makes them undoable. [ReduceResult.previewCommands]
 * are executed directly instead — see [ReduceResult]'s KDoc for why a live vertex drag
 * needs that distinction.
 */
public class DrawStateMachine(
    private val historyManager: HistoryManager,
    private val entityRepository: EntityRepository,
    /** What merges and cuts polygons; without one [DrawEvent.MergeWith] and [DrawEvent.CutBy] do nothing (see [OverlayEngine]). */
    private val overlay: OverlayEngine? = null,
) {
    private val _state = MutableStateFlow(DrawEngineState())
    /** What the engine is doing now (see [DrawEngineState]); collect it to follow every change. */
    public val state: StateFlow<DrawEngineState> = _state.asStateFlow()

    /** Gives the engine [event] (a tap, a drag, a mode change, an edit...): it changes the state and the shapes as the event asks, and records the undo steps. */
    public fun onEvent(event: DrawEvent) {
        val modeBefore = _state.value.mode
        val result = DrawEngineReducer.reduce(_state.value, event, entityRepository, overlay)
        _state.value = result.state
        result.previewCommands.forEach { it.execute() }

        if (sessionOf(modeBefore) != sessionOf(result.state.mode)) {
            // A session started or ended — see the class KDoc. Its effects still have to happen
            // (finishing a drawing adds the entity), but they are not an undo step: they are the
            // boundary itself. Then the history of the finished session is forgotten.
            historyManager.clear()
            if (event is DrawEvent.DeleteSelected || event is DrawEvent.CutBy) {
                // Deleting leaves the edit session, but unlike finishing a drawing it must stay
                // undoable: undo just brings the shape back, so there is nothing to protect the
                // user from, and an accidental delete needs a way out. A cut that takes all of the
                // shape is a delete too (and the only cut that leaves the session).
                result.commands.forEach { record(it) }
            } else {
                result.commands.forEach { it.execute() }
            }
            return
        }

        val modeChange = result.modeChange
        if (modeChange == null) {
            result.commands.forEach { record(it) }
        } else {
            val modeCommand = SetModeCommand(::applyMode, modeChange.before, modeChange.after)
            record(
                if (result.commands.isEmpty()) modeCommand else CompositeCommand(result.commands + modeCommand)
            )
        }
    }

    /**
     * Which undo/redo session [mode] belongs to, or `null` if it belongs to none. Drawing a new
     * shape is one session; editing a given entity is another (per entity); everything else —
     * idle, panning, merely selecting — has no history of its own.
     */
    private fun sessionOf(mode: DrawMode): Any? = when (mode) {
        is DrawMode.Draw -> DRAWING_SESSION
        is DrawMode.Edit -> mode.entityId
        else -> null
    }

    /**
     * Runs [command] as an undo step. Taking a step back (or doing it again) can remove the very shape that is selected, so each step ends by
     * letting go of a shape that is gone.
     */
    private fun record(command: Command) = historyManager.execute(object : Command {
        override fun execute() {
            command.execute()
            dropMissing()
        }

        override fun undo() {
            command.undo()
            dropMissing()
        }
    })

    private fun dropMissing() {
        val id = when (val mode = _state.value.mode) {
            is DrawMode.Select -> mode.entityId
            is DrawMode.Edit -> mode.entityId
            is DrawMode.Combine -> mode.entityId
            else -> return
        }
        if (entityRepository.entities.value.none { it.id == id }) applyMode(DrawMode.Idle)
    }

    /** Sets the live mode directly. Only [SetModeCommand] calls this, so that undo/redo can restore a draft. */
    private fun applyMode(mode: DrawMode) {
        _state.value = _state.value.copy(mode = mode)
    }
}
