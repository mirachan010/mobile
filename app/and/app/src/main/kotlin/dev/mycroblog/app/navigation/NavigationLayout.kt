package dev.mycroblog.app.navigation

import dev.mycroblog.core.model.NavigationOrder
import dev.mycroblog.core.model.PublicTimeline
import dev.mycroblog.core.model.ShownContext
import dev.mycroblog.core.model.navigation

/** The divider is the only boundary on all widths. Named lists are persisted by stable ID, not their title. */
class NavigationLayout private constructor(
    private val rows: List<String?>,
    private val hidden: Set<TopLevelDestination>,
) {
    private val standardRows = rows.filter { it == null || places[it] != null }
    val visible = standardRows.map { it?.let(places::get) }.filterNot { it in hidden }
    val bar = visible.takeWhile { it != null }.filterNotNull()
    val menu = visible.drop(bar.size + 1).filterNotNull()
    val start = bar.firstOrNull() ?: menu.first()
    val compact = bar
    val overflow = menu

    fun order() = toOrder(rows)

    /** Old selected lists did not have an order. Keep them beside the overview if on the bar, otherwise at its end. */
    private fun withLists(lists: List<MiraListTab>): List<String?> {
        val result = rows.toMutableList()
        val added = lists.map { it.place }.filterNot { it in result }
        val divider = result.indexOf(null)
        val overview = result.indexOf(TopLevelDestination.LISTS.place)
        val at = if (overview in 0 until divider) overview + 1 else divider
        result.addAll(at, added)
        return result
    }

    fun tabRows(lists: List<MiraListTab>): List<MiraNavigationTab?> {
        val named = lists.associateBy { it.place }
        return withLists(lists).mapNotNullOrDivider { place ->
            val destination = places[place]
            when {
                destination != null && destination !in hidden -> MiraNavigationTab(destination)
                place in named -> MiraNavigationTab(TopLevelDestination.LISTS, named.getValue(place))
                else -> null
            }
        }
    }

    /** Moving a displayed item retains invisible rows, unavailable lists and their prior positions. */
    fun moveTab(row: MiraNavigationTab?, offset: Int, lists: List<MiraListTab>): NavigationOrder {
        val visible = tabRows(lists)
        val index = visible.indexOfFirst { it?.place == row?.place }
        if (index < 0) return toOrder(withLists(lists))
        val targetIndex = (index + offset).coerceIn(visible.indices)
        val reordered = withLists(lists).toMutableList()
        if (index != targetIndex) {
            val target = reordered.indexOf(visible[targetIndex]?.place)
            reordered.remove(row?.place)
            reordered.add(target, row?.place)
        }
        return toOrder(reordered)
    }

    fun move(row: TopLevelDestination?, offset: Int): NavigationOrder =
        moveTab(row?.let(::MiraNavigationTab), offset, emptyList())

    private fun toOrder(rows: List<String?>): NavigationOrder {
        val divider = rows.indexOf(null)
        return NavigationOrder(rows.take(divider).filterNotNull(), rows.drop(divider + 1).filterNotNull())
    }

    companion object {
        private val places = TopLevelDestination.entries.associateBy { it.place }
        private val fallback = NavigationOrder(
            listOf("home", "local", "federated", "notifications", "search", "direct_messages"),
            listOf("profile", "bookmarks", "settings"),
        )

        fun resolve(
            shown: ShownContext,
            inCall: Boolean,
            override: NavigationOrder? = (shown as? ShownContext.SignedIn)?.account?.navigationOrder,
        ): NavigationLayout {
            val server = shown.navigation
            val order = override ?: server?.order ?: fallback
            val remaining = places.keys.toMutableSet()
            val seenLists = mutableSetOf<String>()
            fun known(place: String): Boolean =
                remaining.remove(place) || (place.startsWith("mira-list:") && place.length > 10 && seenLists.add(place))
            val rows = buildList {
                addAll(order.bar.filter(::known))
                add(null)
                addAll(order.menu.filter(::known))
                addAll(remaining)
            }
            val hidden = buildSet {
                if (shown !is ShownContext.SignedIn) add(TopLevelDestination.SETTINGS)
                if (PublicTimeline.LOCAL !in shown.timelines) add(TopLevelDestination.LOCAL)
                if (shown !is ShownContext.SignedIn || PublicTimeline.LOCAL !in shown.timelines) add(TopLevelDestination.MIXED)
                if (PublicTimeline.FEDERATED !in shown.timelines) add(TopLevelDestination.FEDERATED)
                if (server?.voice != true && !inCall) add(TopLevelDestination.VOICE)
                if (server?.funding == null) add(TopLevelDestination.FUNDING)
                if (server?.supporters != true) add(TopLevelDestination.SUPPORTERS)
            }
            return NavigationLayout(rows, hidden)
        }
    }
}

private fun <T : Any> List<String?>.mapNotNullOrDivider(transform: (String) -> T?): List<T?> = buildList {
    for (place in this@mapNotNullOrDivider) {
        if (place == null) add(null) else transform(place)?.let(::add)
    }
}
