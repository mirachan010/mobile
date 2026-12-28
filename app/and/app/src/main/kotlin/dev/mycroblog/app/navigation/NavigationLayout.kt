package dev.mycroblog.app.navigation

import dev.mycroblog.core.model.NavigationOrder
import dev.mycroblog.core.model.PublicTimeline
import dev.mycroblog.core.model.ShownContext
import dev.mycroblog.core.model.navigation

/** An editor row has a stable key, including each of the two distinct boundaries. */
data class NavigationEditorRow(val place: String?, val tab: MiraNavigationTab?, val phoneBoundary: Boolean = false)

/** Two movable boundaries divide a single stable order into phone, wide-only, and More. */
class NavigationLayout private constructor(
    private val rows: List<String?>,
    private val hidden: Set<TopLevelDestination>,
) {
    val visible = tabRows(emptyList()).map { it?.destination }
    val bar = visible.takeWhile { it != null }.filterNotNull()
    val menu = visible.drop(bar.size + 1).filterNotNull()
    val start = bar.firstOrNull() ?: menu.first()
    private val phoneRows = tabRows(emptyList(), compact = true)
    val compact = phoneRows.takeWhile { it != null }.filterNotNull().map { it.destination }
    val overflow = phoneRows.drop(compact.size + 1).filterNotNull().map { it.destination }

    fun order() = toOrder(rows)

    /** New pins appear beside the overview if visible on phones, otherwise at the phone boundary. */
    private fun withLists(lists: List<MiraListTab>): List<String?> {
        val result = rows.toMutableList()
        val added = lists.map { it.place }.filterNot { it in result }
        val phone = result.indexOf(PHONE_BOUNDARY)
        val overview = result.indexOf(TopLevelDestination.LISTS.place)
        val at = if (overview in 0 until phone) overview + 1 else phone
        result.addAll(at, added)
        return result
    }

    fun editorRows(lists: List<MiraListTab>): List<NavigationEditorRow> {
        val named = lists.associateBy { it.place }
        return withLists(lists).mapNotNull { place ->
            val destination = places[place]
            when {
                place == PHONE_BOUNDARY -> NavigationEditorRow(place, null, phoneBoundary = true)
                place == null -> NavigationEditorRow(null, null)
                destination != null && destination !in hidden -> NavigationEditorRow(place, MiraNavigationTab(destination))
                place in named -> NavigationEditorRow(place, MiraNavigationTab(TopLevelDestination.LISTS, named.getValue(place)))
                else -> null
            }
        }
    }

    /** The unused boundary is omitted. Each width has exactly one More separator. */
    fun tabRows(lists: List<MiraListTab>, compact: Boolean = false): List<MiraNavigationTab?> =
        editorRows(lists).filterNot { row ->
            if (compact) row.place == null else row.phoneBoundary
        }.map { it.tab }

    fun editorMoveRange(row: NavigationEditorRow, lists: List<MiraListTab>): IntRange {
        val visible = editorRows(lists)
        val index = visible.indexOfFirst { it.place == row.place }
        if (index < 0) return 0..0
        val phone = visible.indexOfFirst { it.phoneBoundary }
        val common = visible.indexOfFirst { it.place == null }
        val first = if (row.place == null) phone + 1 else 0
        val last = if (row.phoneBoundary) common - 1 else visible.lastIndex
        return (first - index)..(last - index)
    }

    /** Boundaries cannot cross; hidden rows and unavailable lists keep their stored places. */
    fun moveEditorRow(row: NavigationEditorRow, offset: Int, lists: List<MiraListTab>): NavigationOrder {
        val visible = editorRows(lists)
        val index = visible.indexOfFirst { it.place == row.place }
        if (index < 0) return toOrder(withLists(lists))
        val targetIndex = index + offset.coerceIn(editorMoveRange(row, lists))
        return reorder(row.place, visible[targetIndex].place, withLists(lists))
    }

    /** Existing wide-order callers operate on the common divider. */
    fun moveTab(row: MiraNavigationTab?, offset: Int, lists: List<MiraListTab>): NavigationOrder {
        val visible = tabRows(lists)
        val index = visible.indexOfFirst { it?.place == row?.place }
        if (index < 0) return toOrder(withLists(lists))
        val targetIndex = (index + offset).coerceIn(visible.indices)
        return reorder(row?.place, visible[targetIndex]?.place, withLists(lists))
    }

    fun move(row: TopLevelDestination?, offset: Int): NavigationOrder =
        moveTab(row?.let(::MiraNavigationTab), offset, emptyList())

    private fun reorder(place: String?, target: String?, original: List<String?>): NavigationOrder {
        val reordered = original.toMutableList()
        if (place != target) {
            val at = reordered.indexOf(target)
            reordered.remove(place)
            reordered.add(at, place)
        }
        // A common divider moved by an older caller still cannot overtake the phone divider.
        if (reordered.indexOf(PHONE_BOUNDARY) > reordered.indexOf(null)) {
            reordered.remove(PHONE_BOUNDARY)
            reordered.add(reordered.indexOf(null), PHONE_BOUNDARY)
        }
        return toOrder(reordered)
    }

    private fun toOrder(rows: List<String?>): NavigationOrder {
        val divider = rows.indexOf(null)
        val phone = rows.indexOf(PHONE_BOUNDARY)
        return NavigationOrder(
            rows.take(divider).filterNotNull().filterNot { it == PHONE_BOUNDARY },
            rows.drop(divider + 1).filterNotNull(),
            phoneBarCount = phone,
        )
    }

    companion object {
        private const val PHONE_BOUNDARY = "mira:phone-boundary"
        private const val DEFAULT_PHONE_COUNT = 4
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
            val order = override ?: server?.order?.takeUnless { it.bar.isEmpty() && it.menu.isEmpty() } ?: fallback
            val hidden = buildSet {
                if (shown !is ShownContext.SignedIn) add(TopLevelDestination.SETTINGS)
                if (PublicTimeline.LOCAL !in shown.timelines) add(TopLevelDestination.LOCAL)
                if (shown !is ShownContext.SignedIn || PublicTimeline.LOCAL !in shown.timelines) add(TopLevelDestination.MIXED)
                if (PublicTimeline.FEDERATED !in shown.timelines) add(TopLevelDestination.FEDERATED)
                if (server?.voice != true && !inCall) add(TopLevelDestination.VOICE)
                if (server?.funding == null) add(TopLevelDestination.FUNDING)
                if (server?.supporters != true) add(TopLevelDestination.SUPPORTERS)
            }
            val remaining = places.keys.toMutableSet()
            val seenLists = mutableSetOf<String>()
            fun known(place: String): Boolean =
                remaining.remove(place) || (place.startsWith("mira-list:") && place.length > 10 && seenLists.add(place))
            val count = order.phoneBarCount?.coerceIn(0, order.bar.size)
            val first = order.bar.take(count ?: order.bar.size).filter(::known)
            val second = order.bar.drop(count ?: order.bar.size).filter(::known)
            val bar = first + second
            // Preserve existing customized 1.2.11 orders; server/default orders retain the familiar four visible slots.
            val phone = when {
                count != null -> first.size
                override != null -> bar.size
                else -> {
                    val visible = bar.indices.filter { places[bar[it]] !in hidden }
                    if (visible.size > DEFAULT_PHONE_COUNT) visible[DEFAULT_PHONE_COUNT] else bar.size
                }
            }
            val rows = buildList {
                addAll(bar.take(phone))
                add(PHONE_BOUNDARY)
                addAll(bar.drop(phone))
                add(null)
                addAll(order.menu.filter(::known))
                addAll(remaining)
            }
            return NavigationLayout(rows, hidden)
        }
    }
}
