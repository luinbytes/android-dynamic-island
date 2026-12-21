package dev.luinbytes.dynamicisland.sources.notification

import android.app.Notification
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.IslandUnread

/**
 * The conversations whose message pop up went by unread: not opened, not answered and not
 * swiped away. One row per notification, the most recent first, and at most [limit] of them;
 * the oldest goes first when there are more.
 *
 * A row keeps what its pop up showed, words and photo, for as long as the row is here. That is
 * never longer than its notification: the owner takes the row away when the notification is
 * removed, when it is opened and when the stack is cleared. Nothing here is written anywhere.
 */
internal class UnreadStack(private val limit: Int = MAX_ROWS) {
    /**
     * One conversation. [content] is its pop up as it was built for an unlocked phone. [facts]
     * are the notification's flags and visibility, without a word, for the lock screen rules.
     * [id] stays the same for as long as the row is here, also when the conversation moves to
     * the front or its words change.
     */
    class Row(val key: String, val packageName: String, val id: String, val content: IslandContent, val facts: NotificationFacts)

    /** By notification key, the oldest first. */
    private val rows = LinkedHashMap<String, Row>()
    private var serial = 0

    val size: Int get() = rows.size

    operator fun contains(key: String): Boolean = key in rows

    fun row(key: String): Row? = rows[key]

    fun byId(id: String): Row? = rows.values.firstOrNull { it.id == id }

    /** The rows, most recent first. */
    val newestFirst: List<Row> get() = rows.values.reversed()

    /** Puts the conversation [key] in front with what its pop up showed. One already here keeps its ID. */
    fun add(key: String, packageName: String, facts: NotificationFacts, content: IslandContent): Row {
        val known = rows.remove(key)
        val row = Row(key, packageName, known?.id ?: "$ROW_PREFIX${++serial}", content, facts)
        rows[key] = row
        while (rows.size > limit) rows.remove(rows.keys.first())
        return row
    }

    /** Gives the row of [key] newer words or facts, in its place. False when it is not here or nothing changed. */
    fun update(key: String, facts: NotificationFacts? = null, content: IslandContent? = null): Boolean {
        val row = rows[key] ?: return false
        val next = Row(key, row.packageName, row.id, content ?: row.content, facts ?: row.facts)
        if (next.facts == row.facts && next.content == row.content) return false
        rows[key] = next
        return true
    }

    fun remove(key: String): Boolean = rows.remove(key) != null

    fun removeIf(predicate: (Row) -> Boolean): Boolean = rows.values.removeAll(predicate)

    fun clear(): Boolean {
        if (rows.isEmpty()) return false
        rows.clear()
        return true
    }

    /**
     * The stack as the Island shows it: a pill of faces and a card that lists the
     * conversations, with Reply to the most recent and Clear. Only the rows [shows] lets
     * through are in it, each marked private as [sensitive] says. Null when none is left.
     */
    fun content(shows: (Row) -> Boolean = { true }, sensitive: (Row) -> Boolean = { it.content.sensitive }): IslandContent? {
        val shown = newestFirst.filter(shows)
        val first = shown.firstOrNull() ?: return null
        return IslandContent(
            template = IslandTemplate.UNREAD,
            icon = IslandIcon.Glyph(IslandGlyph.MESSAGE),
            accent = IslandPalette.INFO,
            title = "${shown.size} unread",
            actions = listOf(
                // It names someone, so it is left off a locked phone, where nothing is answered anyway.
                IslandAction(REPLY_PREFIX + first.id, "Reply to ${first.content.title.trim()}", role = IslandActionRole.PRIMARY, needsUnlock = true),
                IslandAction(ACTION_CLEAR, "Clear"),
            ),
            unread = shown.map { IslandUnread(it.id, it.content.copy(sensitive = sensitive(it))) },
        )
    }

    companion object {
        const val MAX_ROWS = 16

        /** How a row's ID starts. A tap on the row sends this ID as an action: it opens the conversation. */
        const val ROW_PREFIX = "unread:"

        /** The Reply button names the row it answers, so a stack that changed under the finger answers nobody else. */
        const val REPLY_PREFIX = "unread-reply:"
        const val ACTION_CLEAR = "unread-clear"

        /**
         * True for a pop up that is a message from someone: a conversation, a messaging style
         * notification or one in the message category. A code, a reminder or a sale is not.
         */
        fun isConversation(facts: NotificationFacts): Boolean =
            facts.isConversation || facts.isMessagingStyle || facts.category == Notification.CATEGORY_MESSAGE
    }
}
