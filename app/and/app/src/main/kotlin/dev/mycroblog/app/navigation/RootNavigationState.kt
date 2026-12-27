package dev.mycroblog.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.feature.profile.api.ProfileFeedKey
import dev.mycroblog.feature.settings.api.ChooseServerKey
import dev.mycroblog.feature.voice.api.VoiceRoomKey

/** One named list owned by the current account. Identity is the server ID, not its editable title. */
data class MiraListTab(val id: String, val name: String) {
    val key get() = ProfileFeedKey(SocialKind.LIST_POSTS, id, topLevel = true)
    val place: String get() = "mira-list:$id"
}

/** Null is the legacy all-lists setting. Once customized, newly created lists are opt-in. */
fun visibleListTabs(lists: List<MiraListTab>, pins: Set<String>?): List<MiraListTab> =
    lists.filter { pins == null || it.id in pins }

fun changeListPin(lists: List<MiraListTab>, pins: Set<String>?, id: String, checked: Boolean): Set<String> {
    val current = pins ?: lists.map { it.id }.toSet()
    return if (checked) current + id else current - id
}

data class MiraNavigationTab(val destination: TopLevelDestination, val list: MiraListTab? = null) {
    val key: NavKey get() = list?.key ?: destination.key
    val place: String get() = list?.place ?: destination.place
}

/** Every destination has one saved stack, independent of where it appears in the current layout. */
class RootNavigationState(
    /** The back stack of each top-level destination, whose root is the destination's key. */
    val stacks: Map<TopLevelDestination, NavBackStack<NavKey>>,
    /** The back stack of the "More" list. */
    val moreStack: NavBackStack<NavKey>,
    selected: MutableState<TopLevelDestination>,
    showingMore: MutableState<Boolean>,
    moreDestination: MutableState<TopLevelDestination?>,
    barLayout: State<Boolean>,
    layout: State<NavigationLayout>,
    listTabsState: State<List<MiraListTab>> = mutableStateOf(emptyList()),
    listStacksState: State<Map<String, NavBackStack<NavKey>>> = mutableStateOf(emptyMap()),
    private val listSelection: MutableState<String?> = mutableStateOf(null),
    private val moreListSelection: MutableState<String?> = mutableStateOf(null),
) {
    /** The top-level destination shown, or the one under the "More" list when [showingMore]. */
    var selected by selected
        private set

    /** Whether the "More" list is shown. */
    var showingMore by showingMore
        private set

    /** The destination the "More" item reopens, or null for the list: the one it showed last over the list. */
    var moreDestination by moreDestination
        private set

    /** Whether the navigation is the bar (compact width) rather than the rail (ADR-0010 §4). */
    val barLayout by barLayout

    val layout by layout
    private val availableLists by listTabsState
    private val listStacks by listStacksState

    /** List management remains its own destination, with named lists beside it. */
    val listTabs get() = availableLists
    val selectedListId: String?
        get() = listSelection.value?.takeIf { selected == TopLevelDestination.LISTS && listTabs.any { tab -> tab.id == it } && it in listStacks }
    val activeStack: NavBackStack<NavKey>
        get() = selectedListId?.let { listStacks[it] } ?: stacks.getValue(selected)
    val allStacks: List<NavBackStack<NavKey>>
        get() = stacks.values.toList() + listStacks.values + listOf(moreStack)

    val orderRows get() = layout.tabRows(listTabs, compact = barLayout)
    val tabs: List<MiraNavigationTab> get() = orderRows.takeWhile { it != null }.filterNotNull()
    val moreTabs: List<MiraNavigationTab> get() = orderRows.drop(tabs.size + 1).filterNotNull()
    private val flickTabs get() = tabs
    private val currentTab get() = MiraNavigationTab(selected, listTabs.firstOrNull { it.id == selectedListId })
    private val firstTab get() = tabs.firstOrNull() ?: moreTabs.first()
    private fun stackFor(tab: MiraNavigationTab): NavBackStack<NavKey> =
        tab.list?.let { listStacks[it.id] } ?: stacks.getValue(tab.destination)
    private fun selectTab(tab: MiraNavigationTab) {
        if (tab.list == null) select(tab.destination) else selectList(tab.list.id)
    }

    fun isSelected(tab: MiraNavigationTab): Boolean =
        !moreSelected && selected == tab.destination && selectedListId == tab.list?.id

    fun tap(tab: MiraNavigationTab) {
        val list = tab.list
        if (list == null) tap(tab.destination) else if (!isSelected(tab)) selectList(list.id) else reselect(activeStack)
    }

    private fun selectList(id: String): Boolean {
        if (listTabs.none { it.id == id } || id !in listStacks) return false
        flickDirection = 0
        switched = showingMore || selected != TopLevelDestination.LISTS || selectedListId != id
        selected = TopLevelDestination.LISTS
        listSelection.value = id
        showingMore = false
        if (currentTab in moreTabs) {
            moreDestination = TopLevelDestination.LISTS
            moreListSelection.value = id
        }
        return true
    }

    val items: List<TopLevelDestination>
        get() = tabs.filter { it.list == null }.map { it.destination }

    val moreItems: List<TopLevelDestination>
        get() = moreTabs.filter { it.list == null }.map { it.destination }

    val moreSelected: Boolean
        get() = showingMore || currentTab in moreTabs

    /** With an empty bar the list itself is the back root, so returning from its first item cannot loop. */
    val shownStacks: List<NavBackStack<NavKey>>
        get() = buildList {
            val first = tabs.firstOrNull()
            if (first != null) add(stackFor(first))
            if (moreSelected) add(moreStack)
            if (!showingMore && currentTab != first) add(activeStack)
        }

    /**
     * Whether the last move was to another destination of the navigation, rather than deeper into the one shown or back
     * in it. The "More" list and what it opens are one destination.
     */
    var switched by mutableStateOf(false)
        private set

    /** A nonzero step marks a horizontal flick rather than a tab-button selection. */
    var flickDirection by mutableStateOf(0)
        private set

    val canFlick: Boolean
        get() = !showingMore && currentTab in tabs && activeStack.size == 1

    /** Move among the ordered, available tab destinations without wrapping or dropping their saved stacks. */
    fun flick(step: Int) {
        if (!canFlick || step !in listOf(-1, 1)) return
        val ordered = flickTabs
        val index = ordered.indexOfFirst { it.destination == selected && it.list?.id == selectedListId }
        if (index < 0) return
        val target = ordered.getOrNull(index + step) ?: return
        if (target.list == null) select(target.destination) else selectList(target.list.id)
        flickDirection = step
    }

    val reselections = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun tap(destination: TopLevelDestination) {
        flickDirection = 0
        if (showingMore || selected != destination || selectedListId != null) {
            select(destination)
            return
        }
        reselect(stacks.getValue(destination))
    }

    private fun reselect(stack: NavBackStack<NavKey>) {
        flickDirection = 0
        if (stack.size == 1) {
            reselections.tryEmit(Unit)
        } else {
            switched = false
            while (stack.size > 1) stack.removeAt(stack.lastIndex)
        }
    }

    fun select(destination: TopLevelDestination) {
        flickDirection = 0
        switched = (showingMore || selected != destination || selectedListId != null) && !(moreSelected && destination in moreItems)
        listSelection.value = null
        selected = destination
        showingMore = false
        if (destination in moreItems) {
            moreDestination = destination
            moreListSelection.value = null
        }
    }

    /** The "More" item: back to what it showed last, or to the list when it is already selected. */
    fun openMore() {
        if (moreTabs.isEmpty()) return
        val destination = moreTabs.firstOrNull {
            it.destination == moreDestination && it.list?.id == moreListSelection.value
        }
        if (moreSelected || destination == null) showMoreList() else selectTab(destination)
    }

    /** Shows the "More" list, which the "More" item then reopens until a destination is opened from it. */
    private fun showMoreList() {
        flickDirection = 0
        switched = !moreSelected
        showingMore = true
        moreDestination = null
        moreListSelection.value = null
    }

    /**
     * What the Up button of the screen of [key] does, or null when it has none: a screen above the root of its
     * destination goes back, and so does the root of a destination opened from the "More" list. The answer does not
     * depend on what is selected, since a screen asks again while it leaves for another destination.
     */
    fun navigateUp(key: NavKey): (() -> Unit)? {
        if (listTabs.any { it.key == key }) return if (moreTabs.any { it.key == key }) ::back else null
        val root = TopLevelDestination.entries.firstOrNull { it.key == key }
        val hasUp = key != MoreKey && (root == null || root in moreItems)
        return if (hasUp) ::back else null
    }

    /** Opens [key] over the screen shown, on the back stack of the selected destination. */
    fun navigate(key: NavKey) {
        if (key is ProfileFeedKey && key.kind == SocialKind.LIST_POSTS && selectList(key.value)) return
        flickDirection = 0
        switched = false
        showingMore = false
        activeStack.add(key)
    }

    /**
     * Opens [key] over the root of the selected destination, such as a post's thread over a timeline: in place of what
     * is over the root already, so that two quick taps in the list open one screen, and back returns to the list.
     */
    fun openDetail(key: NavKey) {
        flickDirection = 0
        switched = false
        showingMore = false
        val stack = activeStack
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        stack.add(key)
    }

    /** Shows the top-level destination whose root is [key]; any other key opens over the screen shown. */
    fun selectKey(key: NavKey) {
        TopLevelDestination.entries.firstOrNull { it.key == key }?.let(::select) ?: navigate(key)
    }

    /** Returns to the lobby, or to [room] over it, keeping the other destinations in place. */
    fun showVoice(room: String? = null) {
        val destination = TopLevelDestination.VOICE
        select(destination)
        val stack = stacks.getValue(destination)
        val key = room?.let(::VoiceRoomKey)
        if (key != null && stack.last() == key) return
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        if (key != null) stack.add(key)
    }

    /** Back from a push detail returns to this account's list. Leave every other tab alone. */
    fun showNotifications() {
        select(TopLevelDestination.NOTIFICATIONS)
        val stack = activeStack
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    /**
     * Opens the first destination when the app starts, unless a screen that was open over another one is restored, which
     * the reader returns to.
     */
    fun launch() {
        if (showingMore || activeStack.size == 1) selectTab(firstTab)
        switched = false
    }

    /** Opens the first available destination after choosing a server or signing in. */
    fun showStart() {
        val stack = activeStack
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        stackFor(firstTab).let { home -> while (home.size > 1) home.removeAt(home.lastIndex) }
        selectTab(firstTab)
    }

    /**
     * Closes the server screen and what was opened over it, on every back stack, as after a sign-in started from it
     * finished: each stack is left as it was before the server screen opened, such as the settings.
     */
    fun closeServerChoice() {
        allStacks.forEach { stack ->
            val at = stack.indexOf(ChooseServerKey)
            if (at > 0) while (stack.size > at) stack.removeAt(stack.lastIndex)
        }
    }

    fun reconcile() {
        if (listSelection.value != null && selectedListId == null) listSelection.value = null
        if (selected !in layout.visible) {
            val list = showingMore
            selectTab(firstTab)
            showingMore = list
        }
        if (moreTabs.isEmpty()) showingMore = false
        if (moreTabs.none { it.destination == moreDestination && it.list?.id == moreListSelection.value }) {
            moreDestination = null
            moreListSelection.value = null
        }
        if (!showingMore && currentTab in moreTabs) {
            moreDestination = selected
            moreListSelection.value = selectedListId
        }
    }

    /** One step back, as the back gesture or button asks. */
    fun back() {
        flickDirection = 0
        switched = false
        val stack = activeStack
        when {
            !showingMore && stack.size > 1 -> stack.removeAt(stack.lastIndex)
            !showingMore && currentTab in moreTabs -> showMoreList()
            tabs.isNotEmpty() -> selectTab(firstTab)
        }
    }
}

/**
 * The root's navigation state, saved across configuration changes and process death as keys, for the navigation bar's
 * layout when [barLayout] and the rail's otherwise, using the resolved [layout]. The app starts with it when
 * [launching] says so, which is asked once.
 */
@Composable
fun rememberRootNavigationState(
    barLayout: Boolean,
    layout: NavigationLayout,
    launching: () -> Boolean,
    lists: List<MiraListTab> = emptyList(),
): RootNavigationState {
    val stacks = TopLevelDestination.entries.associateWith { rememberNavBackStack(it.key) }
    val moreStack = rememberNavBackStack(MoreKey)
    val namedStacks = lists.associate { tab ->
        tab.id to key(tab.id) { rememberNavBackStack(tab.key) }
    }
    val listTabsState = rememberUpdatedState(lists)
    val listStacksState = rememberUpdatedState(namedStacks)
    val listSelection = rememberSaveable { mutableStateOf<String?>(null) }
    val moreListSelection = rememberSaveable { mutableStateOf<String?>(null) }
    val selected = rememberSaveable { mutableStateOf(layout.start) }
    val showingMore = rememberSaveable { mutableStateOf(false) }
    val moreDestination = rememberSaveable { mutableStateOf<TopLevelDestination?>(null) }
    val bar = rememberUpdatedState(barLayout)
    val layoutState = rememberUpdatedState(layout)
    return remember {
        RootNavigationState(stacks, moreStack, selected, showingMore, moreDestination, bar, layoutState, listTabsState, listStacksState, listSelection, moreListSelection)
            .apply { if (launching()) launch() }
    }
}
