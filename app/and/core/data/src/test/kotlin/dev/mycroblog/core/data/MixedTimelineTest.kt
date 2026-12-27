package dev.mycroblog.core.data

import dev.mycroblog.core.model.HomeTimeline
import dev.mycroblog.core.model.PublicTimeline
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.ServerAddress
import dev.mycroblog.core.model.TimelineLoad
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercise the actual Room store and source endpoints without browser sign-in or writing account preferences. */
class MixedTimelineTest {
    @get:Rule val folder = TemporaryFolder()
    private val my = FakeMy()
    private val database = inMemoryStore()
    private lateinit var preferences: ReaderPreferences
    private lateinit var launch: Launch
    private val address = ServerAddress.parse("example.social")!!
    private val local = PublicTimeline.LOCAL

    private fun <T> test(block: suspend () -> T): T = runBlocking {
        preferences = ReaderPreferences(folder.newFolder())
        launch = Launch(my.engine, database, preferences)
        block()
    }

    @After
    fun close() {
        runBlocking { if (::preferences.isInitialized) preferences.close() }
        database.close()
    }

    private fun ids(numbers: List<Int>): List<String> = numbers.map(FakeMy::id)

    @Test
    fun mixedRefreshAndOlderUseIndependentRealSourceCursors() = test {
        val reader = ReaderContext(address.origin, "reader")
        val mixed = dev.mycroblog.core.model.MixedTimeline
        my.timelines.getValue("home").addAll(listOf(9, 7, 5, 3, 1))
        my.timelines.getValue("local").addAll(listOf(8, 7, 6, 4, 2))
        assertEquals(TimelineLoad.Loaded, launch.sync.refresh(reader, mixed))
        assertEquals(listOf("home" to null, "local" to null), my.timelineRequests)
        assertEquals(ids(listOf(9, 8, 7, 6, 5)), launch.timelines.posts(reader, mixed).first().map { it.id })
        assertTrue(launch.timelines.state(reader, mixed).first().loaded)
        assertTrue(launch.timelines.state(reader, mixed).first().hasOlder)
        assertEquals(TimelineLoad.Loaded, launch.sync.loadOlder(reader, mixed))
        assertEquals(ids((9 downTo 1).toList()), launch.timelines.posts(reader, mixed).first().map { it.id })
        assertFalse(launch.timelines.state(reader, mixed).first().hasOlder)
        assertEquals(listOf("home", "local", "home", "local"), my.timelineRequests.map { it.first })
        assertTrue(my.timelineRequests.drop(2).all { it.second != null })
    }

    @Test
    fun mixedMergesLiveUpdatesInTimeOrderWithActualSourceMembershipAndKeepsAccountsSeparate() = test {
        val reader = ReaderContext(address.origin, "reader")
        val other = ReaderContext(address.origin, "other")
        suspend fun insert(timeline: dev.mycroblog.core.model.Timeline, number: Int, who: ReaderContext = reader) {
            launch.sync.applyEvent(who, timeline, StreamEvent("update", my.answered(number).toString()))
        }
        insert(HomeTimeline, 1)
        insert(HomeTimeline, 3)
        insert(local, 2)
        insert(local, 3)
        insert(local, 4, other)
        val mixed = dev.mycroblog.core.model.MixedTimeline
        // A late older stream entry is stored but is not inserted ahead of newer entries.
        insert(HomeTimeline, 0)
        val merged = launch.timelines.posts(reader, mixed).first()
        val row = merged.first()
        val folded = dev.mycroblog.core.model.mergeMixedPosts(
            listOf(row.copy(post = row.post.copy(filterTitles = listOf("home filter")))),
            listOf(row.copy(post = row.post.copy(filterTitles = listOf("local filter")))),
        ).single()
        assertTrue(folded.contentHidden)
        assertEquals(listOf("home filter", "local filter"), folded.post.filterTitles)
        assertEquals(ids(listOf(3, 2, 1)), merged.map { it.id })
        assertEquals(listOf(
            dev.mycroblog.core.model.MixedSource.BOTH,
            dev.mycroblog.core.model.MixedSource.LOCAL,
            dev.mycroblog.core.model.MixedSource.HOME,
        ), merged.map { it.mixedSource })
        assertEquals(ids(listOf(4)), launch.timelines.posts(other, mixed).first().map { it.id })
        launch.timelines.savePosition(reader, mixed, dev.mycroblog.core.model.TimelinePosition(FakeMy.id(2), 8))
        assertEquals(FakeMy.id(2), launch.timelines.position(reader, mixed)?.anchorId)
        assertEquals(null, launch.timelines.position(reader, HomeTimeline))
        launch.sync.applyEvent(reader, HomeTimeline, StreamEvent("delete", """{"id":"${FakeMy.id(3)}"}"""))
        assertEquals(ids(listOf(2, 1)), launch.timelines.posts(reader, mixed).first().map { it.id })
    }

}
