package com.tcsappdev.worldwinddraw.core.history.commands

import com.tcsappdev.worldwinddraw.core.geometry.DrawableEntity
import com.tcsappdev.worldwinddraw.core.geometry.EntityId
import com.tcsappdev.worldwinddraw.core.history.Command
import com.tcsappdev.worldwinddraw.core.repository.EntityRepository

/**
 * Puts [added] in, after the shapes there are, and takes the shapes [replacedIds] out, as ONE change of the repository
 * ([EntityRepository.replaceAll]). Undoing takes the added ones out again and puts the replaced ones back in their places in the drawing
 * order, leaving what else changed since alone. A shape is remembered as it was when it was taken out, so a look given to it after it was
 * added is not lost when the step is done again.
 */
internal class AddShapesCommand(
    private val repository: EntityRepository,
    private var added: List<DrawableEntity>,
    private val replacedIds: Set<EntityId> = emptySet(),
) : Command {
    private val addedIds = added.mapTo(HashSet()) { it.id }
    private var replaced: List<IndexedValue<DrawableEntity>> = emptyList()

    override fun execute() {
        val entities = repository.entities.value
        replaced = entities.withIndex().filter { it.value.id in replacedIds }
        repository.replaceAll(entities.filter { it.id !in replacedIds && it.id !in addedIds } + added)
    }

    override fun undo() {
        val entities = repository.entities.value
        added = entities.filter { it.id in addedIds }
        val rest = entities.filterTo(ArrayList()) { it.id !in addedIds }
        for ((index, entity) in replaced) rest.add(index.coerceAtMost(rest.size), entity)
        repository.replaceAll(rest)
    }
}
