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
 * The first row whose newest notification can be answered has its [Answer]s on it. No other row does.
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
        /** What it can be answered with from its row. Empty on a locked phone. */
        val answers: List<Answer> = emptyList(),
    )

    /** One way to answer a message: a [ready] answer, sent word for word on a tap, or the app's Reply button, which opens the field. */
    data class Answer(val label: String, val ready: Boolean)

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

    /** Numbers in place of notification keys and answers, because an ID ends up in the debug report. */
    private val ids = HashMap<String, String>()

    /** The answers on the card by the ID of their button, and the notification they are for. */
    private var offered: Pair<Item, Map<String, Answer>>? = null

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
        // One that was answered keeps the place, so the buttons do not jump to the next row under a finger.
        val first = rows.map(Row::newest).firstOrNull { it.answers.isNotEmpty() }?.takeIf { answered[it.key] != it.postedAt }
        // Named after the post too: a button drawn for an older one answers nothing.
        offered = first?.let { it to it.answers.associateBy { answer -> idOf("${first.key} ${first.postedAt} $answer") } }
        content = if (rows.isEmpty()) null else IslandContent(
            template = IslandTemplate.NOTIFICATIONS,
            icon = IslandIcon.Glyph(IslandGlyph.BELL),
            accent = IslandPalette.WHITE,
            title = if (listed.size == 1) "1 notification" else "${listed.size} notifications",
            actions = listOfNotNull(IslandAction(CLEAR_ALL, "Clear all").takeIf { listed.any(Item::clearable) }),
            sensitive = !locked,
            unread = rows.map { row ->
                val buttons = offered?.takeIf { it.first === row.newest }?.second.orEmpty().map { (id, answer) ->
                    IslandAction(id, answer.label, IslandGlyph.REPLY.takeUnless { answer.ready }, needsUnlock = true)
                }
                IslandUnread(row.id, row.newest.content.copy(actions = buttons), count = row.items.size, clearable = row.items.any(Item::clearable))
            },
        )
    }

    /** The answer behind the button [actionId], if the card shows it, and the notification it is for. */
    fun answer(actionId: String): Pair<Item, Answer>? = offered?.let { (item, buttons) -> buttons[actionId]?.let { item to it } }

    /** An answer to [item] was sent. */
    fun answered(item: Item) {
        answered[item.key] = item.postedAt
    }

    private fun idOf(name: String): String = ids.getOrPut(name) { "shade:${ids.size + 1}" }

    fun unfold(row: Row) {
        unfolded += row.newest.app
    }

    /**
     * What to cancel so that [rows] go: every notification in them that may be cleared, and the
     * summary of a group nothing is left of, as the phone's own shade does.
     */
    fun clearing(rows: List<Row>): List<String> {
        val cleared = rows.flatMap(Row::items).filter(Item::clearable)
        val left = this.rows.flatMap(Row::items).minus(cleared.toSet()).mapTo(HashSet(), Item::group)
        val groups = cleared.mapTo(HashSet(), Item::group)
        return (cleared + summaries.filter { it.clearable && it.group in groups && it.group !in left }).map(Item::key)
    }

    companion object {
        const val CLEAR_ALL = "shade-clear"
    }
}
