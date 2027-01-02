package dev.mycroblog.core.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.migration.AutoMigrationSpec
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * What the list or thread [list] says of a post it shows: `PostMarks` as JSON, apart from the record of the post, which
 * every place shares (ADR-0008 §2). A post of which it says nothing has no row.
 */
@Entity(tableName = "marks", primaryKeys = ["context", "list", "post_id"])
data class MarksEntity(
    val context: String,
    val list: String,
    @ColumnInfo(name = "post_id") val postId: String,
    val data: String,
)

/** The entry of a [list] that shows a post. */
data class ListEntry(val list: String, @ColumnInfo(name = "post_id") val postId: String)

/**
 * The records of earlier versions had the marks of the list that was answered last, whichever it was. A post with any is
 * read again: its timelines from their newest page, and the feeds and notifications when they open.
 */
class MarksMigration : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) {
        val marked = """
            SELECT context, id FROM posts WHERE instr(data, '"filterTitles":') > 0
            OR instr(data, '"followedTags":') > 0 OR instr(data, '"filter":') > 0
        """
        connection.execSQL(
            """
            UPDATE timelines SET stale = 1 WHERE (context, timeline) IN (
                SELECT context, timeline FROM timeline_entries WHERE (context, post_id) IN ($marked))
            """,
        )
        connection.execSQL(
            """
            DELETE FROM social WHERE (context, feed) IN (
                SELECT context, feed FROM social WHERE (context, post_id) IN ($marked))
            """,
        )
        val inboxes = "SELECT context FROM notifications WHERE (context, post_id) IN ($marked)"
        connection.execSQL(
            "UPDATE notification_states SET loaded = 0, next_cursor = NULL WHERE context IN ($inboxes)",
        )
        connection.execSQL("DELETE FROM notifications WHERE context IN ($inboxes)")
        connection.execSQL("DELETE FROM posts WHERE (context, id) IN ($marked)")
    }
}

/** Earlier versions kept the moderators' decisions, and the unsent appeal that someone wrote, in feeds of their own. */
class AppealMigration : AutoMigrationSpec {
    override suspend fun onPostMigrate(connection: SQLiteConnection) =
        connection.execSQL("DELETE FROM social WHERE feed IN ('MODERATION', 'REFUSAL_DRAFT')")
}
