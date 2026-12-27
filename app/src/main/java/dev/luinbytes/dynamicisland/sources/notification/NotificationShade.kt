package dev.luinbytes.dynamicisland.sources.notification

import android.graphics.Bitmap
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.core.IslandUnread

/**
 * The phone's notifications as the notifications card lists them. There is one only while the
 * card is open, and what the notifications say goes with it.
 *
 * Several notifications of one app share a row, at the place of the most important of them, with
 * the newest on it. [unfold] gives each its own row until the card closes.
 *
 * One of them at a time is expanded in its place, see [expand]: only that one has buttons and a reply.
 */
internal class NotificationShade {
    /** One notification. [app] is its package and user, [group] the group its app put it in. */
    class Item(
        val key: String,
        val app: String,
        val group: String,
        val summary: Boolean,
        val postedAt: Long,
        val clearable: Boolean,
        /** By the pop ups' rule, [NotificationCards.isSensitive]: shown whole only on an unlocked phone. */
        val private: Boolean,
        val content: IslandContent,
        /**
         * The same expanded: [content] with the notification's buttons and its reply, whose IDs are
         * the places the app gave them. Set on the [expanded] one alone.
         */
        val open: IslandContent? = null,
        /** A button or an answer of it was just sent, and its app has not answered: nothing more is sent to it until then. */
        val waits: Boolean = false,
    )

    /** The notifications behind one row, the newest first. */
    class Row(val id: String, val items: List<Item>) {
        val newest: Item get() = items.first()
    }

    /** A sender's photo and the post it came with. */
    class Photo(val postedAt: Long, val bitmap: Bitmap?)

    val photos = HashMap<String, Photo>()

    var rows: List<Row> = emptyList()
        private set
    var content: IslandContent? = null
        private set

    /** The summaries of groups whose notifications are listed themselves. */
    private var summaries: List<Item> = emptyList()
    private val unfolded = HashSet<String>()

    /** The key of the notification that is expanded. */
    var expanded: String? = null
        private set

    /** The key of the notification whose code was copied a moment ago, which its button says. */
    var copied: String? = null

    /** Numbers in place of notification keys and buttons, because an ID ends up in the debug report. */
    private val ids = HashMap<String, String>()

    /** The buttons on the card, by the ID they have there: the expanded notification and the ID its content gave the button. */
    private var buttons: Map<String, Pair<Item, String>> = emptyMap()

    /** The posts that were answered from the card. Their app says so in its own time, and until then they take no second answer. */
    private val answered = HashMap<String, Long>()

    /**
     * Lists [items], which come in the shade's order. With [locked] they are what a lock screen
     * may show, each private or not on its own. Any other list is private as a whole, so not a
     * word of it is drawn on a phone that has just locked.
     */
    fun show(items: List<Item>, locked: Boolean) {
        val groups = items.filterNot(Item::summary).mapTo(HashSet(), Item::group)
        val (covered, listed) = items.partition { it.summary && it.group in groups }
        summaries = covered
        photos.keys.retainAll(items.mapTo(HashSet(), Item::key))
        rows = listed.groupBy(Item::app).flatMap { (app, members) ->
            val newestFirst = members.sortedByDescending(Item::postedAt)
            if (members.size > 1 && app !in unfolded) {
                listOf(Row(idOf(app), newestFirst))
            } else {
                newestFirst.map { Row(idOf(it.key), listOf(it)) }
            }
        }
        answered.keys.retainAll(items.mapTo(HashSet(), Item::key))
        if (listed.none { it.key == expanded }) expanded = null
        val buttons = HashMap<String, Pair<Item, String>>()
        content = if (rows.isEmpty()) null else IslandContent(
            template = IslandTemplate.NOTIFICATIONS,
            icon = IslandIcon.Glyph(IslandGlyph.BELL),
            accent = IslandPalette.WHITE,
            title = if (listed.size == 1) "1 notification" else "${listed.size} notifications",
            actions = listOfNotNull(IslandAction(CLEAR_ALL, "Clear all").takeIf { listed.any(Item::clearable) }),
            sensitive = !locked,
            unread = rows.map { row ->
                val open = row.newest.takeIf { it.key == expanded }?.open?.let { withIds(row.newest, it, buttons) }
                IslandUnread(row.id, open ?: row.newest.content, count = row.items.size, clearable = row.items.any(Item::clearable), open = open != null)
            },
        )
        this.buttons = buttons
    }

    /** [open] with the IDs its buttons have on the card, which go into [buttons]. One that was answered offers no reply. While it [Item.waits] only the Island's own Copy can be pressed. */
    private fun withIds(item: Item, open: IslandContent, buttons: HashMap<String, Pair<Item, String>>): IslandContent {
        val reply = open.reply?.takeIf { answered[item.key] != item.postedAt }
        fun named(own: String, label: String): String {
            // The reply is named after its post too: an answer drawn for an older one goes nowhere.
            val post = if (own == open.reply?.actionId) item.postedAt else 0L
            return idOf("${item.key} $post $own $label").also { buttons[it] = item to own }
        }
        return open.copy(
            actions = open.actions.filter { reply != null || it.id != open.reply?.actionId }.map {
                it.copy(id = named(it.id, it.label), enabled = it.enabled && (!item.waits || it.id == NotificationCards.ACTION_COPY_CODE))
            },
            reply = reply?.takeUnless { item.waits }?.copy(actionId = named(reply.actionId, open.actions.firstOrNull { it.id == reply.actionId }?.label.orEmpty())),
        )
    }

    /** The notification the button [actionId] is on, and the ID its content gave the button. Null for one the card does not show. */
    fun button(actionId: String): Pair<Item, String>? = buttons[actionId]

    /** An answer to [item] was sent. */
    fun answered(item: Item) {
        answered[item.key] = item.postedAt
    }

    private fun idOf(name: String): String = ids.getOrPut(name) { "shade:${ids.size + 1}" }

    fun unfold(row: Row) {
        unfolded += row.newest.app
    }

    /** Expands [item] in its place, and folds the one that was. Its app's notifications keep a row each, so a new one does not cover it. */
    fun expand(item: Item) {
        expanded = item.key
        unfolded += item.app
    }

    fun fold() {
        expanded = null
    }

    /**
     * What to cancel so that [rows] go: every notification in them that may be cleared, and the
     * summary of a group nothing is left of, as the phone's own shade does.
     */
    fun clearing(rows: List<Row>): List<Item> {
        val cleared = rows.flatMap(Row::items).filter(Item::clearable)
        val left = this.rows.flatMap(Row::items).minus(cleared.toSet()).mapTo(HashSet(), Item::group)
        val groups = cleared.mapTo(HashSet(), Item::group)
        return cleared + summaries.filter { it.clearable && it.group in groups && it.group !in left }
    }

    companion object {
        const val CLEAR_ALL = "shade-clear"
    }
}
