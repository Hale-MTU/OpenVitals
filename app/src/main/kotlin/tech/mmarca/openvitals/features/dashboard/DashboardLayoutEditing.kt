package tech.mmarca.openvitals.features.dashboard

import tech.mmarca.openvitals.domain.preferences.DashboardWidgetSize

/**
 * The saved arrangement: the order the user gave the tiles and the sizes
 * they changed. Each edit returns the next arrangement, or this one when the
 * screen would look the same, so the caller knows there is nothing to save.
 *
 * Edits work on the order the screen draws, not the saved one: a small tile
 * can sit above a wide one it follows in the list, and a drag has to land
 * where the user sees the target.
 */
internal data class DashboardLayout(
    val order: List<DashboardWidgetId>,
    val sizes: Map<DashboardWidgetId, DashboardWidgetSize> = emptyMap(),
) {
    fun added(id: DashboardWidgetId): DashboardLayout =
        if (id in order) this else copy(order = order + id)

    /** A removed tile forgets its size: added back, it is the default again. */
    fun removed(id: DashboardWidgetId): DashboardLayout =
        if (id !in order && id !in sizes) this else copy(order = order - id, sizes = sizes - id)

    /**
     * Moves [from] to where [target] is. Within the top block or the pages
     * the others close up around it; across the two, the pair trade places.
     * [isLaidOut] tells the tiles on screen from the ones the grid leaves out.
     */
    fun movedToTarget(
        from: DashboardWidgetId,
        target: DashboardWidgetId,
        isLaidOut: (DashboardWidgetId) -> Boolean,
    ): DashboardLayout {
        val sections = dashboardWidgetSections(order.filter(isLaidOut), sizes)
        val laidOut = sections.laidOutItems
        val fromIndex = laidOut.indexOf(from)
        val targetIndex = laidOut.indexOf(target)
        if (fromIndex == -1 || targetIndex == -1 || fromIndex == targetIndex) return this

        val hero = sections.heroItems.toSet()
        val targetInHero = target in hero
        val moved = laidOut.toMutableList().apply {
            if ((from in hero) == targetInHero) {
                removeAt(fromIndex)
                add(targetIndex, from)
            } else {
                this[fromIndex] = target
                this[targetIndex] = from
            }
        }
        val next = if (targetInHero) moved.keptInHero(from) else moved
        if (dashboardWidgetSections(next, sizes).laidOutItems == laidOut) return this
        return withLaidOutOrder(next, isLaidOut)
    }

    /**
     * Gives [id] another size. A tile in the top block stays there, and the
     * others make room. The tiles drawn before it keep their cells: the order
     * saved is the one on screen, so a tile the packer had passed over for a
     * later page cannot shrink into an earlier one ahead of the tiles there.
     */
    fun resized(
        id: DashboardWidgetId,
        size: DashboardWidgetSize,
        isLaidOut: (DashboardWidgetId) -> Boolean,
    ): DashboardLayout {
        if (id !in order || size !in id.allowedSizes() || sizes.sizeOf(id) == size) return this
        val sections = dashboardWidgetSections(order.filter(isLaidOut), sizes)
        val resized = copy(sizes = if (size == id.defaultSize()) sizes - id else sizes + (id to size))
        val laidOut = if (id in sections.heroItems) {
            with(resized) { sections.laidOutItems.keptInHero(id) }
        } else {
            sections.laidOutItems
        }
        return resized.withLaidOutOrder(laidOut, isLaidOut)
    }

    /**
     * This order, with [id] moved up to the nearest slot that keeps it in the
     * top block. A ring dropped after two small tiles has no room left there,
     * but one slot earlier it takes the column beside the first.
     */
    private fun List<DashboardWidgetId>.keptInHero(id: DashboardWidgetId): List<DashboardWidgetId> {
        val others = this - id
        for (slot in indexOf(id) downTo 0) {
            val candidate = others.toMutableList().apply { add(slot, id) }
            if (id in dashboardWidgetSections(candidate, sizes).heroItems) return candidate
        }
        // Not reached: first in the order, a tile of any size fits the empty block.
        return this
    }

    /** Writes the on-screen order back, leaving the tiles the grid leaves out in their slots. */
    private fun withLaidOutOrder(
        laidOut: List<DashboardWidgetId>,
        isLaidOut: (DashboardWidgetId) -> Boolean,
    ): DashboardLayout {
        val next = laidOut.iterator()
        return copy(order = order.map { id -> if (isLaidOut(id) && next.hasNext()) next.next() else id })
    }
}
