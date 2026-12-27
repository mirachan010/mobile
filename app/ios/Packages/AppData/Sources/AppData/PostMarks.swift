// What each list and thread says of the posts it shows, apart from the records of the posts, which every place shares
// (ADR-0008 §2).
import Domain
import Foundation
import GRDB

/// The table of the marks: a row for each post of which a list says something.
enum PostMarksTable {
    /// The records of earlier versions had the marks of the list that was answered last, whichever it was. A post with
    /// any is read again: its timelines from their newest page, and the feeds and notifications when they open.
    static func create(_ db: Database) throws {
        try db.execute(
            sql: """
                CREATE TABLE postMarks (
                    context TEXT NOT NULL, list TEXT NOT NULL, postID TEXT NOT NULL, marks BLOB NOT NULL,
                    PRIMARY KEY (context, list, postID));
                ALTER TABLE timelineState ADD COLUMN isStale INTEGER NOT NULL DEFAULT 0;
                CREATE TEMPORARY TABLE marked AS SELECT context, id FROM post
                WHERE instr(CAST(record AS TEXT), '"filterTitles":') > 0
                    OR instr(CAST(record AS TEXT), '"followedTags":') > 0
                    OR instr(CAST(record AS TEXT), '"filterLabel":') > 0;
                UPDATE timelineState SET isStale = 1 WHERE (context, timeline) IN (
                    SELECT e.context, e.timeline FROM timelineEntry e JOIN marked m
                    ON m.context = e.context AND m.id = e.postID);
                DELETE FROM socialState WHERE (context, feed) IN (
                    SELECT e.context, e.feed FROM socialEntry e JOIN marked m
                    ON m.context = e.context AND m.id = e.postID);
                DELETE FROM socialEntry WHERE (context, feed) NOT IN (SELECT context, feed FROM socialState);
                UPDATE notificationState SET olderCursor = NULL, wasLoaded = 0 WHERE context IN (
                    SELECT n.context FROM notification n JOIN marked m ON m.context = n.context AND m.id = n.postID);
                DELETE FROM notification WHERE context IN (
                    SELECT n.context FROM notification n JOIN marked m ON m.context = n.context AND m.id = n.postID);
                DELETE FROM post WHERE (context, id) IN (SELECT context, id FROM marked);
                DROP TABLE marked;
                """)
    }
}

extension TimelineItem {
    /// The item with the `marks` of the list that shows it.
    func marked(_ marks: PostMarks?) -> TimelineItem {
        guard let marks else { return self }
        var item = self
        item.post.marks = marks
        return item
    }
}

extension TimelineStore {
    /// What the list `name` says of its entries, by their IDs.
    static func marks(_ db: Database, of name: String, in context: ReaderContext) throws -> [String: PostMarks] {
        let decoder = JSONDecoder()
        let rows = try Row.fetchAll(
            db, sql: "SELECT postID, marks FROM postMarks WHERE context = ? AND list = ?",
            arguments: [context.key, name])
        return try Dictionary(
            rows.map { ($0["postID"], try decoder.decode(PostMarks.self, from: $0["marks"] as Data)) },
            uniquingKeysWith: { first, _ in first })
    }

    /// Writes what the list `name` said of `items` in an event, or with `asked` in the answer to a request made then.
    func writeMarks(
        _ db: Database, of items: [TimelineItem], in name: String, asked: Int? = nil, of context: ReaderContext
    ) throws {
        for item in items where takes(.marks(name, item.id), asked: asked, in: context) {
            try Self.set(db, item.post.marks, of: item.id, in: name, of: context)
        }
    }

    /// Writes how the stream of `timeline` says that the filters judge the post `item` now, for each stored list with
    /// the same filters and each entry of it that shows the post. What brought it there stays as it was.
    func judge(
        _ db: Database, _ item: TimelineItem, asTold timeline: PublicTimeline, in context: ReaderContext
    ) throws {
        let rows = try Row.fetchAll(
            db,
            sql: """
                SELECT e.list, e.postID FROM (
                    SELECT context, timeline AS list, postID, 0 AS isFeed FROM timelineEntry
                    UNION ALL SELECT context, feed, postID, 1 FROM socialEntry) e
                JOIN post p ON p.context = e.context AND p.id = e.postID
                WHERE e.context = ? AND (p.id = ? OR p.boostOf = ?) AND NOT (p.boostOf IS NOT NULL AND p.accountID IS ?)
                """, arguments: [context.key, item.post.id, item.post.id, context.accountID])
        for row in rows {
            let list: String = row["list"]
            let id: String = row["postID"]
            guard Self.sharesFilters(list, with: timeline) else { continue }
            var marks = try Self.marks(db, of: list, in: context)[id] ?? PostMarks()
            marks.filterTitles = item.post.marks.filterTitles
            marks.quoteFilter = item.post.marks.quoteFilter
            journal.wrote(.marks(list, id), in: context)
            try Self.set(db, marks, of: id, in: list, of: context)
        }
    }

    /// Whether the server applies the same filters to the list `name` as to `timeline`.
    private static func sharesFilters(_ name: String, with timeline: PublicTimeline) -> Bool {
        if let other = PublicTimeline(rawValue: name) { return (other == .home) == (timeline == .home) }
        switch try? JSONDecoder().decode(SocialFeed.self, from: Data(name.utf8)) {
        case .list: return timeline == .home
        case .hashtag: return timeline != .home
        default: return false
        }
    }

    private static func set(
        _ db: Database, _ marks: PostMarks, of id: String, in name: String, of context: ReaderContext
    ) throws {
        if marks.isEmpty {
            try db.execute(
                sql: "DELETE FROM postMarks WHERE context = ? AND list = ? AND postID = ?",
                arguments: [context.key, name, id])
        } else {
            try db.execute(
                sql: "INSERT OR REPLACE INTO postMarks (context, list, postID, marks) VALUES (?, ?, ?, ?)",
                arguments: [context.key, name, id, try JSONEncoder().encode(marks)])
        }
    }
}
