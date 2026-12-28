package dev.mycroblog.app.navigation

import androidx.compose.runtime.mutableStateOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import dev.mycroblog.core.model.FundingProgress
import dev.mycroblog.core.model.NavigationOrder
import dev.mycroblog.core.model.PublicTimeline
import dev.mycroblog.core.model.ServerNavigation
import dev.mycroblog.core.model.ShownContext
import dev.mycroblog.core.model.SignedInAccount
import dev.mycroblog.core.model.SocialKind
import dev.mycroblog.feature.profile.api.ProfileFeedKey
import dev.mycroblog.feature.settings.api.AppSettingsShortcutKey
import dev.mycroblog.feature.voice.api.VoiceKey
import dev.mycroblog.feature.voice.api.VoiceRoomKey
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationLayoutTest {
    private val order = Json.decodeFromString<NavigationOrder>(
        File(System.getProperty("mycroblog.navigation"), "order.json").readText(),
    )
    private val server = ServerNavigation(
        order,
        true,
        true,
        true,
        true,
        FundingProgress("2026-11", 74, false, false, null, null, false),
    )
    private val account = SignedInAccount(
        "https://example.social",
        "1",
        "first",
        "First",
        timelines = PublicTimeline.entries,
        navigation = server,
    )

    private fun resolve(order: NavigationOrder? = null) =
        NavigationLayout.resolve(ShownContext.SignedIn(account.copy(navigationOrder = order)), false)

    @Test
    fun mixedIsOptionalAndUsesTheConfiguredFlickOrder() {
        val initial = resolve()
        assertTrue(TopLevelDestination.MIXED in initial.menu)
        val chosen = resolve(NavigationOrder(listOf("local", "mixed", "notifications"), listOf("home")))
        assertEquals(listOf(TopLevelDestination.LOCAL, TopLevelDestination.MIXED, TopLevelDestination.NOTIFICATIONS), chosen.compact)
        val hidden = NavigationLayout.resolve(ShownContext.SignedIn(account.copy(timelines = emptyList(),
            navigationOrder = chosen.order())), false)
        assertFalse(TopLevelDestination.MIXED in hidden.bar + hidden.menu)
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(TopLevelDestination.LOCAL),
            mutableStateOf(false), mutableStateOf(null), mutableStateOf(true), mutableStateOf(chosen),
        )
        state.flick(1)
        assertEquals(TopLevelDestination.MIXED, state.selected)
        state.flick(1)
        assertEquals(TopLevelDestination.NOTIFICATIONS, state.selected)
        state.flick(-1)
        assertEquals(TopLevelDestination.MIXED, state.selected)
    }

    @Test
    fun theDefaultPhoneBoundaryAndCommonBoundaryAreDifferent() {
        val layout = resolve()
        assertEquals(order.bar.take(4), layout.compact.map { it.place })
        assertEquals(order.bar.drop(4) + order.menu + "mixed", layout.overflow.map { it.place })
        assertEquals(order.bar, layout.bar.map { it.place })
        assertEquals(order.menu + "mixed", layout.menu.map { it.place })
        assertEquals(17, (layout.bar + layout.menu).distinctBy { it.key }.size)
        assertEquals(TopLevelDestination.EVENTS, layout.start)
    }

    @Test
    fun twoMovableBoundariesKeepTheirOrderAndPersistAnIndependentPhoneThreshold() {
        val old = NavigationOrder(listOf("home", "local", "mixed", "notifications", "search"), listOf("lists"))
        val legacy = resolve(old)
        assertEquals(old.bar, legacy.compact.map { it.place })
        val phone = legacy.editorRows(emptyList()).single { it.phoneBoundary }
        val moved = legacy.moveEditorRow(phone, -2, emptyList())
        assertEquals(3, moved.phoneBarCount)
        assertEquals(old.bar, moved.bar)
        val reopened = resolve(Json.decodeFromString<NavigationOrder>(Json.encodeToString(NavigationOrder.serializer(), moved)))
        assertEquals(old.bar.take(3), reopened.compact.map { it.place })
        assertEquals(old.bar, reopened.bar.map { it.place })
        assertEquals(old.bar.drop(3) + reopened.menu.map { it.place }, reopened.overflow.map { it.place })
        val rows = reopened.editorRows(emptyList())
        val p = rows.single { it.phoneBoundary }
        val common = rows.single { it.place == null }
        assertEquals(2, reopened.editorMoveRange(p, emptyList()).last)
        val adjoining = resolve(reopened.moveEditorRow(p, 99, emptyList()))
        assertEquals(adjoining.bar, adjoining.compact)
        val pulled = resolve(reopened.moveEditorRow(common, -99, emptyList()))
        assertEquals(pulled.bar, pulled.compact)
        assertEquals(3, pulled.order().phoneBarCount)
    }

    @Test
    fun phoneAndWideTabsAndMoreRespectBothBoundariesIncludingPinnedLists() {
        val list = MiraListTab("a", "Friends")
        val navigation = resolve(NavigationOrder(
            listOf("home", "local", list.place, "search"), listOf("lists"), phoneBarCount = 2,
        ))
        val width = mutableStateOf(true)
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey), mutableStateOf(TopLevelDestination.HOME), mutableStateOf(false),
            mutableStateOf(null), width, mutableStateOf(navigation),
            mutableStateOf(listOf(list)), mutableStateOf(mapOf(list.id to NavBackStack<NavKey>(list.key))),
        )
        assertEquals(listOf("home", "local"), state.tabs.map { it.place })
        assertEquals(list.place, state.moreTabs.first().place)
        state.flick(1)
        state.flick(1)
        assertEquals(TopLevelDestination.LOCAL, state.selected)
        state.tap(state.moreTabs.first())
        assertTrue(state.moreSelected)
        assertFalse(state.canFlick)
        width.value = false
        state.reconcile()
        assertEquals(listOf("home", "local", list.place, "search"), state.tabs.map { it.place })
        assertFalse(state.moreSelected)
        assertTrue(state.canFlick)
        state.flick(1)
        assertEquals(TopLevelDestination.SEARCH, state.selected)
        width.value = true
        state.reconcile()
        assertTrue(state.moreSelected)
        assertNotNull(state.navigateUp(TopLevelDestination.SEARCH.key))
    }

    @Test
    fun requestsAndAppSettingsReturnToTheInboxWithoutReplacingTheProfileStack() {
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(TopLevelDestination.PROFILE),
            mutableStateOf(false),
            mutableStateOf(null),
            mutableStateOf(true),
            mutableStateOf(resolve()),
        )
        val profileDetail = ProfileFeedKey(SocialKind.FOLLOW_REQUESTS)
        state.navigate(profileDetail)
        state.select(TopLevelDestination.NOTIFICATIONS)
        val requests = ProfileFeedKey(SocialKind.NOTIFICATION_REQUESTS)
        state.openDetail(requests)
        state.navigate(ProfileFeedKey(SocialKind.REQUEST_ITEMS, "id"))
        state.back()
        assertEquals(requests, state.shownStacks.last().last())
        state.back()
        state.navigate(AppSettingsShortcutKey)
        state.back()
        assertEquals(TopLevelDestination.NOTIFICATIONS, state.selected)
        assertEquals(TopLevelDestination.NOTIFICATIONS.key, state.shownStacks.last().single())
        state.select(TopLevelDestination.PROFILE)
        assertEquals(profileDetail, state.shownStacks.last().last())
    }

    @Test
    fun aLaunchOpensTheFirstPlaceUnlessAScreenIsOpen() {
        fun restored(more: Boolean = false) = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(TopLevelDestination.HOME),
            mutableStateOf(more),
            mutableStateOf(null),
            mutableStateOf(true),
            mutableStateOf(resolve(NavigationOrder(listOf("local", "home"), listOf("settings")))),
        )
        for (more in listOf(false, true)) {
            val state = restored(more)
            state.launch()
            assertEquals(TopLevelDestination.LOCAL, state.selected)
            assertFalse(state.showingMore)
            assertFalse(state.switched)
        }
        val reading = restored()
        reading.navigate(ProfileFeedKey(SocialKind.FOLLOW_REQUESTS))
        reading.launch()
        assertEquals(TopLevelDestination.HOME, reading.selected)
        assertEquals(2, reading.shownStacks.last().size)
    }

    @Test
    fun movingBetweenDestinationsIsToldFromMovingInOneAndLeavesTheirBarsAsTheyAre() {
        val layout = resolve()
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(layout.compact[0]),
            mutableStateOf(false),
            mutableStateOf(null),
            mutableStateOf(true),
            mutableStateOf(layout),
        )
        state.tap(layout.compact[1])
        assertTrue(state.switched)
        assertNull(state.navigateUp(layout.compact[0].key))
        assertNull(state.navigateUp(layout.compact[1].key))
        val detail = ProfileFeedKey(SocialKind.FOLLOW_REQUESTS)
        state.navigate(detail)
        assertNotNull(state.navigateUp(detail))
        assertFalse(state.switched)
        state.back()
        assertFalse(state.switched)
        state.openMore()
        assertTrue(state.switched)
        state.select(layout.overflow[0])
        assertFalse(state.switched)
        state.back()
        assertTrue(state.showingMore)
        assertFalse(state.switched)
        state.back()
        assertTrue(state.switched)
        state.select(layout.overflow[0])
        assertNotNull(state.navigateUp(layout.overflow[0].key))
        state.select(layout.compact[0])
        assertNotNull(state.navigateUp(layout.overflow[0].key))
    }

    @Test
    fun namedRowsCrossTheRealDividerAndKeepTheirIdThroughRenameAndUnpin() {
        val first = MiraListTab("a", "Friends")
        val second = MiraListTab("b", "Art")
        val listed = listOf(first, second)
        val layout = resolve(NavigationOrder(
            listOf("mixed", "local", "home", "notifications", "search", first.place, "direct_messages"),
            listOf("lists", second.place, "settings"),
        ))
        val rows = layout.tabRows(listed)
        assertEquals(listOf("mixed", "local", "home", "notifications", "search", first.place, "direct_messages"),
            rows.takeWhile { it != null }.map { it!!.place })
        assertEquals(listOf("lists", second.place), rows.dropWhile { it != null }.drop(1).take(2).map { it!!.place })
        val moved = layout.moveTab(MiraNavigationTab(TopLevelDestination.LISTS, second), -2, listed)
        val reopened = resolve(moved)
        assertTrue(second.place in reopened.tabRows(listed).takeWhile { it != null }.map { it!!.place })
        assertFalse(first.place in reopened.tabRows(listOf(second)).mapNotNull { it?.place })
        assertTrue(first.place in reopened.order().bar)
        assertEquals("Renamed", reopened.tabRows(listOf(first.copy(name = "Renamed"), second))
            .first { it?.place == first.place }?.list?.name)
        // Unknown and unavailable list IDs survive saving another row.
        val missing = reopened.moveTab(MiraNavigationTab(TopLevelDestination.HOME), 1, listOf(second))
        assertTrue(first.place in missing.bar)
    }

    @Test
    fun namedListsBelowTheDividerOpenFromMoreButDoNotFlick() {
        val list = MiraListTab("a", "Friends")
        val stateLayout = mutableStateOf(resolve(NavigationOrder(
            listOf("home", "local", "mixed", "notifications", "search", "direct_messages"),
            listOf("lists", list.place, "settings"),
        )))
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey), mutableStateOf(TopLevelDestination.HOME), mutableStateOf(false),
            mutableStateOf(null), mutableStateOf(true), stateLayout,
            mutableStateOf(listOf(list)), mutableStateOf(mapOf(list.id to NavBackStack<NavKey>(list.key))),
        )
        assertEquals(6, state.tabs.size)
        assertTrue(state.moreTabs.any { it.key == TopLevelDestination.LISTS.key })
        state.openMore()
        state.tap(state.moreTabs.first { it.key == list.key })
        assertTrue(state.moreSelected)
        assertFalse(state.canFlick)
        assertNotNull(state.navigateUp(list.key))
        assertEquals(list.key, state.shownStacks.last().last())
        state.back()
        assertTrue(state.showingMore)
        state.tap(state.moreTabs.first { it.key == TopLevelDestination.LISTS.key })
        assertEquals(TopLevelDestination.LISTS, state.selected)
        state.navigate(ProfileFeedKey(SocialKind.LIST_POSTS, list.id))
        assertEquals(list.id, state.selectedListId)
        stateLayout.value = resolve(NavigationOrder(listOf(list.place, "home", "local"), listOf("lists")))
        state.reconcile()
        assertTrue(state.canFlick)
        assertFalse(state.moreSelected)
        assertEquals(1, state.shownStacks.size) // first tab may itself be a named list
        state.flick(1)
        assertEquals(TopLevelDestination.HOME, state.selected)
    }

    @Test
    fun namedListsHaveSeparateTabsAndStacksInTheFlickOrder() {
        val layout = resolve(NavigationOrder(listOf("home", "notifications", "lists"), listOf("settings")))
        val first = MiraListTab("a", "Friends")
        val second = MiraListTab("b", "Art")
        val lists = mutableStateOf(listOf(first, second))
        val listStacks = mutableStateOf(mapOf(
            first.id to NavBackStack<NavKey>(first.key),
            second.id to NavBackStack<NavKey>(second.key),
        ))
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(TopLevelDestination.NOTIFICATIONS),
            mutableStateOf(false),
            mutableStateOf(null),
            mutableStateOf(true),
            mutableStateOf(layout),
            lists, listStacks,
        )
        assertEquals(listOf(TopLevelDestination.HOME.key, TopLevelDestination.NOTIFICATIONS.key,
            TopLevelDestination.LISTS.key, first.key, second.key), state.tabs.map { it.key })
        state.flick(1)
        assertEquals(TopLevelDestination.LISTS, state.selected)
        assertNull(state.selectedListId)
        state.flick(1)
        assertEquals(first.id, state.selectedListId)
        assertEquals(first.key, state.shownStacks.last().last())
        assertNull(state.navigateUp(first.key))
        state.flick(1)
        assertEquals(second.id, state.selectedListId)
        state.navigate(NavigationEditorKey)
        assertFalse(state.canFlick)
        state.flick(-1)
        assertEquals(second.id, state.selectedListId)
        state.tap(state.tabs.first { it.list?.id == first.id })
        assertEquals(first.key, state.shownStacks.last().last())
        state.tap(state.tabs.first { it.list?.id == second.id })
        assertEquals(NavigationEditorKey, state.shownStacks.last().last())
        state.back()
        state.flick(-1)
        assertEquals(first.id, state.selectedListId)
        lists.value = listOf(first.copy(name = "Renamed"), second)
        assertEquals("Renamed", state.tabs.first { it.list?.id == first.id }.list?.name)
        lists.value = listOf(second)
        listStacks.value = listStacks.value - first.id
        state.reconcile()
        assertNull(state.selectedListId)
        assertEquals(TopLevelDestination.LISTS.key, state.shownStacks.last().last())
        state.navigate(ProfileFeedKey(SocialKind.LIST_POSTS, second.id))
        assertEquals(second.id, state.selectedListId)
        assertEquals(second.key, state.shownStacks.last().last())
    }

    @Test
    fun individualPinsDoNotDependOnTheOverviewTab() {
        val initial = resolve(NavigationOrder(listOf("home", "notifications", "lists"), listOf("settings")))
        val hiddenOverview = resolve(NavigationOrder(listOf("home", "notifications"), listOf("lists", "settings")))
        assertFalse(TopLevelDestination.LISTS in hiddenOverview.bar)
        assertTrue(TopLevelDestination.LISTS in hiddenOverview.menu)
        assertTrue(TopLevelDestination.LISTS in initial.compact)
        val first = MiraListTab("a", "Friends")
        val second = MiraListTab("b", "Art")
        val lists = mutableStateOf(listOf(first, second))
        val stacks = mutableStateOf(mapOf(
            first.id to NavBackStack<NavKey>(first.key),
            second.id to NavBackStack<NavKey>(second.key),
        ))
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(TopLevelDestination.NOTIFICATIONS),
            mutableStateOf(false),
            mutableStateOf(null),
            mutableStateOf(true),
            mutableStateOf(hiddenOverview),
            lists, stacks,
        )
        assertEquals(listOf(TopLevelDestination.HOME.key, TopLevelDestination.NOTIFICATIONS.key,
            first.key, second.key), state.tabs.map { it.key })
        state.flick(1)
        assertEquals(first.id, state.selectedListId)
        assertFalse(state.moreSelected)
        assertTrue(state.isSelected(state.tabs[2]))
        assertEquals(first.key, state.shownStacks.last().last())
        state.flick(1)
        assertEquals(second.id, state.selectedListId)
        lists.value = listOf(first)
        stacks.value = stacks.value - second.id
        state.reconcile()
        assertNull(state.selectedListId)
        assertTrue(state.moreSelected)
        assertEquals(TopLevelDestination.LISTS.key, state.shownStacks.last().last())
        val hiddenList = ProfileFeedKey(SocialKind.LIST_POSTS, second.id)
        state.navigate(hiddenList)
        assertEquals(hiddenList, state.activeStack.last())
        state.back()
        assertEquals(TopLevelDestination.LISTS.key, state.activeStack.last())
        state.tap(state.tabs.last())
        assertEquals(first.id, state.selectedListId)
        state.flick(-1)
        assertEquals(TopLevelDestination.NOTIFICATIONS, state.selected)
    }

    @Test
    fun pinsKeepIdentityAcrossRenamesAndAllowAnExplicitEmptySelection() {
        val first = MiraListTab("a", "Friends")
        val second = MiraListTab("b", "Art")
        val all = listOf(first, second)
        assertEquals(all, visibleListTabs(all, null))
        val one = changeListPin(all, null, second.id, false)
        assertEquals(setOf(first.id), one)
        val renamed = first.copy(name = "Renamed")
        val updated = listOf(renamed, second, MiraListTab("c", "New"))
        assertEquals(listOf(renamed), visibleListTabs(updated, one))
        val none = changeListPin(updated, one, first.id, false)
        assertTrue(visibleListTabs(updated, none).isEmpty())
        assertEquals(listOf(second), visibleListTabs(updated, changeListPin(updated, none, second.id, true)))
    }

    @Test
    fun flicksFollowTheTabOrderAndDoNotLeaveADetail() {
        val layout = resolve(NavigationOrder(listOf("home", "local", "federated"), listOf("settings")))
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(TopLevelDestination.HOME),
            mutableStateOf(false),
            mutableStateOf(null),
            mutableStateOf(true),
            mutableStateOf(layout),
        )
        state.flick(-1)
        assertEquals(TopLevelDestination.HOME, state.selected)
        state.flick(1)
        assertEquals(TopLevelDestination.LOCAL, state.selected)
        assertEquals(1, state.flickDirection)
        state.flick(1)
        assertEquals(TopLevelDestination.FEDERATED, state.selected)
        state.flick(1)
        assertEquals(TopLevelDestination.FEDERATED, state.selected)
        state.flick(-1)
        assertEquals(TopLevelDestination.LOCAL, state.selected)
        state.navigate(ProfileFeedKey(SocialKind.FOLLOW_REQUESTS))
        assertFalse(state.canFlick)
        state.flick(-1)
        assertEquals(TopLevelDestination.LOCAL, state.selected)
    }

    @Test
    fun plansAndTipsDoNotExposeAHiddenSupporterDirectory() {
        val shown = ShownContext.SignedIn(account.copy(navigation = server.copy(supporters = false)))
        val layout = NavigationLayout.resolve(shown, false)
        assertFalse(TopLevelDestination.SUPPORTERS in layout.bar + layout.menu)
    }

    @Test
    fun unavailablePlacesAreSkippedBeforeLimitingAndRetainedInTheSavedOrder() {
        val shown = ShownContext.SignedIn(
            account.copy(
                timelines = emptyList(),
                navigation = server.copy(
                    voice = false,
                    tips = false,
                    plans = false,
                    supporters = false,
                    funding = null,
                ),
            ),
        )
        val layout = NavigationLayout.resolve(shown, false)
        assertEquals(listOf("events", "home", "notifications", "lists"), layout.compact.map { it.place })
        assertEquals(11, layout.bar.size + layout.menu.size)
        assertEquals(order.bar.take(4), NavigationLayout.resolve(shown, true).compact.map { it.place })
        val moved = layout.move(TopLevelDestination.EVENTS, 1)
        assertEquals("home", NavigationLayout.resolve(shown, false, moved).start.place)
        assertEquals(17, (moved.bar + moved.menu).distinct().size)
    }

    @Test
    fun movingAcrossTheDividerWorksInBothDirectionsAndResetUsesTheCurrentServerOrder() {
        val down = resolve().move(TopLevelDestination.FAVOURITES, 1)
        assertEquals(order.bar.dropLast(1), down.bar)
        assertEquals("favourites", down.menu.first())
        assertEquals(order.copy(menu = order.menu + "mixed"), resolve(down).move(null, 1).copy(phoneBarCount = null))
        assertEquals(order.copy(menu = order.menu + "mixed"), resolve(down).move(TopLevelDestination.FAVOURITES, -1).copy(phoneBarCount = null))
        val custom = resolve().move(TopLevelDestination.HOME, -2)
        assertEquals(TopLevelDestination.HOME, resolve(custom).start)
        assertEquals(TopLevelDestination.EVENTS, resolve(null).start)
    }

    @Test
    fun aServerWithoutAnOrderOfItsOwnLeavesTheTabs() {
        val old = server.copy(order = NavigationOrder(emptyList(), emptyList()))
        val shown = ShownContext.SignedIn(account.copy(navigation = old))
        val bar = NavigationLayout.resolve(shown, inCall = false, override = null).bar
        assertEquals(TopLevelDestination.HOME, bar.first())
        assertTrue(TopLevelDestination.NOTIFICATIONS in bar)
    }

    @Test
    fun unknownAndRepeatedPlacesDoNotDisplaceKnownOnes() {
        val layout = resolve(NavigationOrder(listOf("unknown", "search", "search"), listOf("search")))
        assertEquals(listOf(TopLevelDestination.SEARCH), layout.bar)
        assertEquals(16, layout.menu.size)
    }

    @Test
    fun switchingPreservesTheStackAndOnlyReselectingItsRootRequestsTheTop() = runBlocking {
        val layout = resolve()
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(TopLevelDestination.HOME),
            mutableStateOf(false),
            mutableStateOf(null),
            mutableStateOf(true),
            mutableStateOf(layout),
        )
        val event = async(start = CoroutineStart.UNDISPATCHED) { state.reselections.first() }
        state.navigate(NavigationEditorKey)
        state.tap(TopLevelDestination.NOTIFICATIONS)
        state.tap(TopLevelDestination.HOME)
        assertEquals(NavigationEditorKey, state.shownStacks.last().last())
        state.tap(TopLevelDestination.HOME)
        assertEquals(1, state.shownStacks.last().size)
        kotlinx.coroutines.yield()
        assertFalse(event.isCompleted)
        state.tap(TopLevelDestination.HOME)
        withTimeout(1000) { event.await() }
    }

    @Test
    fun stacksSurviveMovingAnOpenDestinationIntoAndOutOfMoreAndSwitchingWidths() {
        val layout = mutableStateOf(resolve())
        val compact = mutableStateOf(true)
        val state = RootNavigationState(
            TopLevelDestination.entries.associateWith { NavBackStack<NavKey>(it.key) },
            NavBackStack<NavKey>(MoreKey),
            mutableStateOf(layout.value.start),
            mutableStateOf(false),
            mutableStateOf(null),
            compact,
            layout,
        )
        state.select(TopLevelDestination.SETTINGS)
        state.navigate(NavigationEditorKey)
        assertTrue(state.moreSelected)
        layout.value = resolve(layout.value.move(TopLevelDestination.SETTINGS, -1))
        compact.value = false
        state.reconcile()
        assertFalse(state.moreSelected)
        assertEquals(NavigationEditorKey, state.shownStacks.last().last())
        compact.value = true
        state.reconcile()
        assertTrue(state.moreSelected)
        layout.value = resolve(layout.value.move(TopLevelDestination.SETTINGS, 1))
        state.reconcile()
        assertTrue(state.moreSelected)
        state.back()
        state.back()
        assertTrue(state.showingMore)
        state.back()
        assertEquals(TopLevelDestination.EVENTS, state.selected)

        layout.value = resolve(NavigationOrder(emptyList(), order.bar + order.menu))
        state.reconcile()
        assertTrue(state.items.isEmpty())
        assertEquals(17, state.moreItems.size)
        state.showVoice("room")
        state.showVoice("room")
        assertEquals(TopLevelDestination.VOICE, state.selected)
        assertEquals(listOf(VoiceKey, VoiceRoomKey("room")), state.shownStacks.last().toList())
        state.back()
        assertEquals(listOf(VoiceKey), state.shownStacks.last().toList())
        state.back()
        assertEquals(listOf(state.moreStack), state.shownStacks)
        state.showNotifications()
        assertEquals(TopLevelDestination.NOTIFICATIONS, state.selected)
        state.back()
        compact.value = false
        layout.value = resolve(NavigationOrder(order.bar + order.menu + "mixed", emptyList()))
        state.reconcile()
        assertFalse(state.showingMore)
        assertFalse(state.moreSelected)
        assertTrue(state.moreItems.isEmpty())
        assertEquals(17, state.items.size)
        state.showVoice()
        layout.value =
            NavigationLayout.resolve(
                ShownContext.SignedIn(account.copy(navigation = server.copy(voice = false))),
                false,
            )
        state.reconcile()
        assertEquals(TopLevelDestination.EVENTS, state.selected)
    }
}
