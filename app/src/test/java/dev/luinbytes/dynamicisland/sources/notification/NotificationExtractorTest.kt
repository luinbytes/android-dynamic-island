package dev.luinbytes.dynamicisland.sources.notification

import android.app.Application
import android.app.Notification
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.Process
import android.service.notification.StatusBarNotification
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.notification.NotificationAdmission.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Reads real bundles. Notification.ProgressStyle only exists from API 36, so its extras are
 * written here by hand, under the names and types the platform's own addExtras uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationExtractorTest {
    private val pkg = "com.example.app"

    private fun builder(): Notification.Builder =
        Notification.Builder(RuntimeEnvironment.getApplication(), "channel")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Title")
            .setContentText("Text")

    private fun extract(notification: Notification): ExtractedNotification {
        val sbn = StatusBarNotification(pkg, pkg, 1, null, 10_001, 0, 0, notification, Process.myUserHandle(), 1_000L)
        return NotificationExtractor.extract(sbn, RankingFacts())!!
    }

    private fun segment(length: Int, color: Int? = null) = Bundle().apply {
        putInt("length", length)
        putInt("id", 0)
        if (color != null) putInt("colorInt", color)
    }

    private fun point(position: Int, color: Int? = null) = Bundle().apply {
        putInt("position", position)
        putInt("id", 0)
        if (color != null) putInt("colorInt", color)
    }

    private fun progressStyle(
        segments: List<Bundle> = emptyList(),
        points: List<Bundle> = emptyList(),
        extra: Bundle.() -> Unit = {},
    ): Notification = builder().build().apply {
        extras.putString(Notification.EXTRA_TEMPLATE, NotificationFacts.TEMPLATE_PROGRESS)
        extras.putParcelableArrayList("android.progressSegments", ArrayList(segments))
        extras.putParcelableArrayList("android.progressPoints", ArrayList(points))
        extras.extra()
    }

    @Test
    fun readsTheBasicsOfALiveNotification() {
        val notification = builder()
            .setSubText("Account")
            .setColor(0xFF2196F3.toInt())
            .setUsesChronometer(true)
            .setChronometerCountDown(true)
            .setWhen(123_456L)
            .setProgress(200, 50, false)
            .setStyle(Notification.BigTextStyle().bigText("Text, and the rest of it"))
            .build()
        notification.extras.putCharSequence("android.shortCriticalText", "5 min")
        val (facts, parts) = extract(notification).let { it.facts to it.parts }
        assertEquals("Title", facts.title)
        assertEquals("Text", facts.text)
        assertEquals("Account", facts.subText)
        assertEquals("Text, and the rest of it", facts.bigText)
        assertEquals("5 min", facts.shortCriticalText)
        assertEquals(0xFF2196F3.toInt(), facts.color)
        assertTrue(facts.hasChronometer)
        assertTrue(facts.chronometerCountDown)
        assertEquals(123_456L, facts.whenMillis)
        assertEquals(50, facts.progress)
        assertEquals(200, facts.progressMax)
        assertFalse(facts.indeterminate)
        assertNull(facts.progressStyle)
        assertNotNull(parts.smallIcon)
        assertNull(parts.largeIcon)
        assertNull(parts.progressTrackerIcon)
    }

    @Test
    fun readsAProgressStyleBar() {
        val tracker = Icon.createWithBitmap(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        val start = Icon.createWithResource(pkg, 11)
        val end = Icon.createWithResource(pkg, 12)
        val notification = progressStyle(
            segments = listOf(segment(30, 0xFFFF0000.toInt()), segment(0), segment(70)),
            points = listOf(point(30, 0xFF00FF00.toInt()), point(-1), point(60)),
        ) {
            putInt(Notification.EXTRA_PROGRESS, 45)
            putInt(Notification.EXTRA_PROGRESS_MAX, 100)
            putBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
            putBoolean("android.styledByProgress", false)
            putParcelable("android.progressTrackerIcon", tracker)
            putParcelable("android.progressStartIcon", start)
            putParcelable("android.progressEndIcon", end)
        }
        val extracted = extract(notification)
        val facts = extracted.facts
        assertEquals(
            ProgressStyleFacts(
                segments = listOf(ProgressSegmentFacts(30, 0xFFFF0000.toInt()), ProgressSegmentFacts(70, 0)),
                points = listOf(ProgressPointFacts(30, 0xFF00FF00.toInt()), ProgressPointFacts(60, 0)),
                styledByProgress = false,
            ),
            facts.progressStyle,
        )
        assertEquals(45, facts.progress)
        assertEquals(100, facts.progressMax)
        assertTrue(facts.hasProgress)
        assertSame(tracker, extracted.parts.progressTrackerIcon)
        assertSame(start, extracted.parts.progressStartIcon)
        assertSame(end, extracted.parts.progressEndIcon)
    }

    @Test
    fun theBarIsAsLongAsItsSegmentsWhateverTheAppWroteBesideThem() {
        val facts = extract(
            progressStyle(listOf(segment(10), segment(15))) { putInt(Notification.EXTRA_PROGRESS_MAX, 9_000) },
        ).facts
        assertEquals(25, facts.progressMax)
    }

    @Test
    fun aProgressStyleWithNothingInItIsAPlainBarOfAHundred() {
        val bare = builder().build().apply {
            extras.putString(Notification.EXTRA_TEMPLATE, NotificationFacts.TEMPLATE_PROGRESS)
            extras.putInt(Notification.EXTRA_PROGRESS, 40)
        }
        val facts = extract(bare).facts
        assertEquals(ProgressStyleFacts(), facts.progressStyle)
        assertEquals(100, facts.progressMax)
        assertEquals(40, facts.progress)
        assertTrue(facts.progressStyle!!.styledByProgress)
    }

    @Test
    fun valuesOfTheWrongTypeAreIgnoredOneByOne() {
        val odd = Bundle().apply {
            putString("length", "40")
            putInt("colorInt", 5)
        }
        val wrongColour = Bundle().apply {
            putInt("length", 20)
            putString("colorInt", "red")
        }
        val notification = progressStyle {
            putParcelableArrayList("android.progressSegments", arrayListOf(odd, wrongColour, segment(5, 7)))
            putString("android.progressPoints", "none")
            putString("android.progressTrackerIcon", "not an icon")
            putInt(Notification.EXTRA_PROGRESS, 10)
        }
        // A list that holds something other than bundles keeps only the bundles.
        @Suppress("UNCHECKED_CAST")
        (notification.extras.getParcelableArrayList<Bundle>("android.progressSegments") as ArrayList<Any>).add("junk")
        val extracted = extract(notification)
        assertEquals(
            ProgressStyleFacts(segments = listOf(ProgressSegmentFacts(20, 0), ProgressSegmentFacts(5, 7))),
            extracted.facts.progressStyle,
        )
        assertEquals(25, extracted.facts.progressMax)
        assertNull(extracted.parts.progressTrackerIcon)
    }

    @Test
    fun aSegmentListOfTheWrongTypeLeavesAnUndividedBar() {
        val facts = extract(progressStyle { putInt("android.progressSegments", 3) }).facts
        assertEquals(ProgressStyleFacts(), facts.progressStyle)
        assertEquals(100, facts.progressMax)
    }

    @Test
    fun aTotalPastAnIntIsAnUndividedBar() {
        val facts = extract(progressStyle(listOf(segment(Int.MAX_VALUE), segment(Int.MAX_VALUE)))).facts
        assertTrue(facts.progressStyle!!.segments.isEmpty())
        assertEquals(100, facts.progressMax)
    }

    @Test
    fun aVeryLongSegmentListIsBoundedButStillCounted() {
        val facts = extract(progressStyle(List(500) { segment(2) }, List(500) { point(it + 1) })).facts
        assertEquals(1_000, facts.progressMax)
        assertEquals(32, facts.progressStyle!!.segments.size)
        assertEquals(32, facts.progressStyle!!.points.size)
        // More than the platform draws, so the card shows one segment as long as the whole bar.
        val bar = NotificationCards.segmentedProgressOf(facts, 0xFFFFFFFF.toInt())!!
        assertEquals(1, bar.segments.size)
        assertEquals(1_000, bar.max)
    }

    @Test
    fun otherStylesNeverReadProgressStyleExtras() {
        val notification = builder().setProgress(10, 5, false).build().apply {
            extras.putParcelableArrayList("android.progressSegments", arrayListOf(segment(50)))
            extras.putParcelable("android.progressTrackerIcon", Icon.createWithResource(pkg, 11))
        }
        val extracted = extract(notification)
        assertNull(extracted.facts.progressStyle)
        assertEquals(10, extracted.facts.progressMax)
        assertNull(extracted.parts.progressTrackerIcon)
    }

    @Test
    fun actionsKeepTheAppsOrderAndSkipTheOnesThatNeedTyping() {
        val context = RuntimeEnvironment.getApplication()
        val intent = android.app.PendingIntent.getBroadcast(
            context,
            0,
            android.content.Intent("x"),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        fun action(title: String) = Notification.Action.Builder(null, title, intent)
        val notification = builder()
            .addAction(action("Pause").build())
            .addAction(action("Reply").addRemoteInput(android.app.RemoteInput.Builder("key").build()).build())
            .addAction(action("Cancel").build())
            .addAction(action("Share").build())
            .addAction(action("More").build())
            .build()
        val parts = extract(notification).parts
        assertEquals(
            listOf(NotificationButton(0, "Pause"), NotificationButton(2, "Cancel"), NotificationButton(3, "Share"), NotificationButton(4, "More")),
            parts.buttons,
        )
        val card = NotificationCards.activity(
            Decision.Activity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.STATUS),
            extract(notification).facts,
            parts,
            "Example",
            NotificationImages(),
            null,
        )
        assertEquals(listOf("action:0", "action:2", "action:3"), card.actions.map { it.id })
    }

    @Test
    fun loadedPicturesLandWhereTheCardDrawsThem() {
        val large = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val tracker = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val start = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val end = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val images = NotificationImages(large, tracker, start, end)
        val extracted = extract(progressStyle(listOf(segment(10))) { putInt(Notification.EXTRA_PROGRESS, 4) })
        val live = Decision.Activity(IslandSourceKind.LIVE_UPDATE, IslandTemplate.PROGRESS)
        val card = NotificationCards.activity(live, extracted.facts, extracted.parts, "Example", images, null)
        // The pill leads with the app's own small icon, and the large icon trails the card.
        assertTrue(card.icon is dev.luinbytes.dynamicisland.core.IslandIcon.Platform)
        assertSame(large, card.details!!.largeIcon)
        val bar = card.details!!.segmentedProgress!!
        assertSame(tracker, bar.trackerIcon)
        assertSame(start, bar.startIcon)
        assertSame(end, bar.endIcon)

        // A navigation app's large icon is the turn arrow, which leads instead.
        val navigation = Decision.Activity(IslandSourceKind.NAVIGATION, IslandTemplate.STATUS)
        val route = NotificationCards.activity(navigation, extracted.facts, extracted.parts, "Example", images, null)
        assertEquals(dev.luinbytes.dynamicisland.core.IslandIcon.Image(large), route.icon)
        assertNull(route.details!!.largeIcon)
        assertTrue(route.details!!.appIcon is dev.luinbytes.dynamicisland.core.IslandIcon.Platform)

        // Locked and sensitive: none of the pictures are handed over.
        val locked = NotificationCards.activity(
            live, extracted.facts, extracted.parts, "Example", images, null, LockScreenFacts(locked = true),
        )
        assertNull(locked.details)
    }

    // region The app's own buttons

    private fun press(): android.app.PendingIntent = android.app.PendingIntent.getBroadcast(
        RuntimeEnvironment.getApplication(),
        0,
        android.content.Intent("example.PRESS").setPackage(pkg),
        android.app.PendingIntent.FLAG_IMMUTABLE,
    )

    private fun button(title: CharSequence?, icon: Icon? = null) = Notification.Action.Builder(icon, title, press())

    @Test
    fun aButtonCarriesWhatTheAppSaysItDoes() {
        val picture = Icon.createWithBitmap(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
        val notification = builder()
            .addAction(button("Gelesen", picture).setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ).build())
            .addAction(button("Archiv").setSemanticAction(Notification.Action.SEMANTIC_ACTION_ARCHIVE).build())
            .addAction(button("Mehr").build())
            .build()
        val buttons = extract(notification).parts.buttons
        assertEquals(listOf("Gelesen", "Archiv", "Mehr"), buttons.map { it.label })
        assertEquals(
            listOf(NotificationButton.SEMANTIC_MARK_AS_READ, NotificationButton.SEMANTIC_ARCHIVE, NotificationButton.SEMANTIC_NONE),
            buttons.map { it.semantic },
        )
        assertEquals(listOf(true, false, false), buttons.map { it.hasIcon })
        assertTrue(buttons.none { it.contextual })
    }

    @Test
    fun theSemanticNumbersAreThePlatformsOwn() {
        assertEquals(Notification.Action.SEMANTIC_ACTION_NONE, NotificationButton.SEMANTIC_NONE)
        assertEquals(Notification.Action.SEMANTIC_ACTION_REPLY, NotificationButton.SEMANTIC_REPLY)
        assertEquals(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ, NotificationButton.SEMANTIC_MARK_AS_READ)
        assertEquals(Notification.Action.SEMANTIC_ACTION_DELETE, NotificationButton.SEMANTIC_DELETE)
        assertEquals(Notification.Action.SEMANTIC_ACTION_ARCHIVE, NotificationButton.SEMANTIC_ARCHIVE)
        assertEquals(Notification.Action.SEMANTIC_ACTION_MUTE, NotificationButton.SEMANTIC_MUTE)
        assertEquals(Notification.Action.SEMANTIC_ACTION_UNMUTE, NotificationButton.SEMANTIC_UNMUTE)
        assertEquals(Notification.Action.SEMANTIC_ACTION_CALL, NotificationButton.SEMANTIC_CALL)
    }

    @Test
    fun contextualButtonsComeAfterTheOthersAndKeepTheirPlaceAsIndex() {
        // The platform refuses a contextual action without a picture.
        val picture = Icon.createWithBitmap(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888))
        val notification = builder()
            .addAction(button("Open the map", picture).setContextual(true).build())
            .addAction(button("Pause").build())
            .addAction(button("Call them", picture).setContextual(true).build())
            .addAction(button("Cancel").build())
            .build()
        val extracted = extract(notification)
        val buttons = extracted.parts.buttons
        assertEquals(listOf("Pause", "Cancel", "Open the map", "Call them"), buttons.map { it.label })
        assertEquals(listOf(false, false, true, true), buttons.map { it.contextual })
        // The index is still the place in Notification.actions, so a press finds the right intent.
        assertEquals(listOf(1, 3, 0, 2), buttons.map { it.index })
        buttons.forEach { assertEquals(it.label, extracted.parts.actions[it.index]!!.title.toString()) }
    }

    @Test
    fun aButtonWithoutALabelOrAnIntentIsLeftOut() {
        val notification = builder()
            .addAction(button("   ").build())
            .addAction(button(null).build())
            .addAction(Notification.Action.Builder(null, "Nowhere", null).build())
            .addAction(button("Stop").build())
            .build()
        val buttons = extract(notification).parts.buttons
        assertEquals(listOf("Stop"), buttons.map { it.label })
        assertEquals(3, buttons.single().index)
    }

    @Test
    fun actionsMeantForAWatchOrACarNeverBecomeButtons() {
        val forWatch = Notification.WearableExtender().addAction(button("Watch only").build())
        val forCar = Notification.CarExtender().setUnreadConversation(
            Notification.CarExtender.Builder("Family").setReadPendingIntent(press()).setReplyAction(press(), android.app.RemoteInput.Builder("k").build()).build(),
        )
        val notification = builder().addAction(button("Pause").build()).extend(forWatch).extend(forCar).build()
        val extracted = extract(notification)
        assertEquals(listOf("Pause"), extracted.parts.buttons.map { it.label })
        assertEquals(1, extracted.facts.actionCount)
        assertEquals(1, extracted.parts.actions.size)
    }

    @Test
    fun invisibleActionsNeverBecomeButtons() {
        val notification = builder().addAction(button("Pause").build()).build()
        // Where the platform keeps the actions an app adds for a car's own screen.
        val hidden = Bundle().apply {
            putBundle("invisible_actions", Bundle().apply { putBundle("0", Bundle().apply { putCharSequence("title", "Hidden") }) })
        }
        notification.extras.putBundle("android.car.EXTENSIONS", hidden)
        assertEquals(listOf("Pause"), extract(notification).parts.buttons.map { it.label })
    }

    /**
     * The actions the phone itself suggests live in the ranking, which cannot be built in a
     * test. So the rule is pinned where it can be: the ranking's facts have no room for them,
     * and the extractor never asks the ranking for them.
     *
     * Re pinned on 15 Dec 2026, when the owner decided that the phone's suggested replies are
     * shown (on by default, with a switch). Before that this test also forbade reading them.
     * What holds now: they are read into the ranking's facts for the one post and nowhere
     * else, and the notification's facts, which are kept, still have no room for them or for
     * the app's own ready answers.
     */
    @Test
    fun thePhonesSuggestedActionsAreNeverReadAndItsSuggestedRepliesAreNeverKept() {
        val fields = RankingFacts::class.java.declaredFields.map { it.name }
        assertTrue(fields.toString(), fields.none { it.contains("action", ignoreCase = true) })
        assertEquals("one place for the phone's replies", listOf("smartReplies"), fields.filter { it.contains("repl", ignoreCase = true) })
        val kept = NotificationFacts::class.java.declaredFields.map { it.name }
        assertTrue(
            kept.toString(),
            kept.none { it.contains("repl", ignoreCase = true) || it.contains("choice", ignoreCase = true) || it.contains("suggest", ignoreCase = true) },
        )
        val source = java.io.File("src/main/java/dev/luinbytes/dynamicisland/sources/notification/NotificationExtractor.kt")
        org.junit.Assume.assumeTrue("run from the app module", source.isFile)
        val code = source.readText()
        for (forbidden in listOf("smartActions", "getSmartActions", "WearableExtender(", "CarExtender(", "invisible_actions", "getInvisibleActions", "android.car.EXTENSIONS", "android.wearable.EXTENSIONS")) {
            assertFalse("the extractor reads $forbidden", code.contains(forbidden))
        }
    }

    // endregion

    // region Alarms

    @Test
    fun readsWhetherTheAppAskedForTheWholeScreen() {
        val context = RuntimeEnvironment.getApplication()
        val intent = android.app.PendingIntent.getActivity(
            context,
            0,
            android.content.Intent("com.example.ALARM").setPackage(pkg),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val ringing = builder().setCategory(Notification.CATEGORY_ALARM).setOngoing(true).setFullScreenIntent(intent, true).build()
        val facts = extract(ringing).facts
        assertTrue(facts.hasFullScreenIntent)
        assertFalse(facts.fullScreenDenied)
        assertTrue(NotificationAdmission.isAlarmRinging(facts))

        val running = extract(builder().setCategory(Notification.CATEGORY_ALARM).setOngoing(true).build()).facts
        assertFalse(running.hasFullScreenIntent)
        assertFalse(running.fullScreenDenied)
        assertFalse(NotificationAdmission.isAlarmRinging(running))
    }

    @Test
    fun readsThatAndroidTookTheWholeScreenRequestAway() {
        // Android 14 and newer strip the request and leave a bit behind that has no public name.
        val stripped = builder().setCategory(Notification.CATEGORY_ALARM).setOngoing(true).build()
        stripped.flags = stripped.flags or 0x4000
        val facts = extract(stripped).facts
        assertFalse(facts.hasFullScreenIntent)
        assertTrue(facts.fullScreenDenied)
        assertTrue(NotificationAdmission.isAlarmRinging(facts))
    }

    @Test
    @Config(sdk = [33])
    fun theSameBitMeansNothingBeforeAndroid14() {
        val old = builder().setCategory(Notification.CATEGORY_ALARM).setOngoing(true).build()
        old.flags = old.flags or 0x4000
        val facts = extract(old).facts
        assertFalse(facts.fullScreenDenied)
        assertFalse(NotificationAdmission.isAlarmRinging(facts))
    }

    // endregion

    @Test
    fun readsTheChannelTheAppPostedOn() {
        assertEquals("channel", extract(builder().build()).facts.channelId)
        val recorder = Notification.Builder(RuntimeEnvironment.getApplication(), NotificationAdmission.RECORDER_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .setUsesChronometer(true)
            .setWhen(123_456L)
            .build()
        val sbn = StatusBarNotification(
            NotificationAdmission.SYSTEM_UI, NotificationAdmission.SYSTEM_UI, 1, null, 10_001, 0, 0, recorder, Process.myUserHandle(), 1_000L,
        )
        assertTrue(NotificationAdmission.isScreenRecorder(NotificationExtractor.extract(sbn, RankingFacts())!!.facts))
    }
}
