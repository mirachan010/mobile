package dev.mycroblog.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.mycroblog.core.data.store.RelationshipEntity
import dev.mycroblog.core.data.store.StoreDatabase
import dev.mycroblog.core.data.store.TimelineDao
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoreMigrationTest {
    @get:Rule val folder = TemporaryFolder()

    /** A store of the [version] of its schema with [rows], as this version of the app opens it. */
    private fun opened(version: Int, rows: List<String>, test: suspend (TimelineDao) -> Unit) = runBlocking<Unit> {
        val file = folder.root.resolve("store.db")
        val schema = File("schemas/dev.mycroblog.core.data.store.StoreDatabase/$version.json").readText()
        val old = Json.parseToJsonElement(schema).jsonObject.getValue("database").jsonObject
        val connection = BundledSQLiteDriver().open(file.path)
        for (entity in old.getValue("entities").jsonArray.map { it.jsonObject }) {
            val table = entity.getValue("tableName").jsonPrimitive.content
            val indices = entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
            for (sql in (listOf(entity) + indices).map { it.getValue("createSql").jsonPrimitive.content }) {
                connection.execSQL(sql.replace("\${TABLE_NAME}", table))
            }
        }
        old.getValue("setupQueries").jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
        rows.forEach(connection::execSQL)
        connection.execSQL("PRAGMA user_version = $version")
        connection.close()

        val database = Room.databaseBuilder<StoreDatabase>(file.path).setDriver(BundledSQLiteDriver()).build()
        try {
            test(database.timelines())
        } finally {
            database.close()
        }
    }

    @Test
    fun theTimelinesOfTheLastVersionAreKept() =
        opened(8, listOf("INSERT INTO timeline_entries VALUES('me', 'home', 0, 'post')")) { dao ->
            assertEquals(listOf("post"), dao.ids("me", "home"))
            assertTrue(dao.relationships("me").first().isEmpty())
            val blocked = RelationshipEntity("me", "bob", true, false, null, null, 1)
            dao.saveRelationships(listOf(blocked))
            assertEquals(listOf(blocked), dao.relationships("me").first())
        }

    /** The records of version 10 had the marks in them, whichever list they were from. */
    @Test
    fun aPostWithTheMarksOfAnotherPlaceIsReadAgain() = opened(
        10,
        listOf(
            """INSERT INTO posts VALUES('me', 'marked', 'a', NULL, '{"filterTitles":["word"]}')""",
            """INSERT INTO posts VALUES('me', 'plain', 'a', NULL, '{}')""",
            "INSERT INTO timeline_entries VALUES('me', 'home', 0, 'marked')",
            "INSERT INTO timeline_entries VALUES('me', 'home', 1, 'plain')",
            "INSERT INTO timeline_entries VALUES('me', 'local', 0, 'plain')",
            "INSERT INTO timelines VALUES('me', 'home', 1, NULL, NULL, 0, 0)",
            "INSERT INTO timelines VALUES('me', 'local', 1, NULL, NULL, 0, 0)",
            social("bookmarks", "marked"),
            social("list", "plain"),
        ),
    ) { dao ->
        assertFalse(dao.hasPost("me", "marked"))
        assertTrue(dao.hasPost("me", "plain"))
        assertEquals(listOf(true, false), listOf("home", "local").map { dao.timeline("me", it)?.stale })
        assertTrue(dao.social("me", "bookmarks").isEmpty())
        assertEquals(1, dao.social("me", "list").size)
    }

    /** Version 11 kept the decisions on an account and the unsent appeal of a refused post, which no screen shows. */
    @Test
    fun theDecisionsAndTheUnsentAppealAreForgottenAndTheOtherListsStay() = opened(
        11,
        listOf(
            social("MODERATION", "decision"),
            social("REFUSAL_DRAFT", "appeal"),
            social("BOOKMARKS:", "post"),
            "INSERT INTO timeline_entries VALUES('me', 'home', 0, 'post')",
        ),
    ) { dao ->
        for (feed in listOf("MODERATION", "REFUSAL_DRAFT")) assertTrue(feed, dao.social("me", feed).isEmpty())
        assertEquals(1, dao.social("me", "BOOKMARKS:").size)
        assertEquals(listOf("post"), dao.ids("me", "home"))
    }

    private fun social(feed: String, post: String) =
        "INSERT INTO social (context, feed, position, id, post_id, unread, loaded_at) " +
            "VALUES('me', '$feed', 0, '$post', '$post', 0, 0)"
}
