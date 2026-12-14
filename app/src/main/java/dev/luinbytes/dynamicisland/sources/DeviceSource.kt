package dev.luinbytes.dynamicisland.sources

import dev.luinbytes.dynamicisland.core.IslandLog
import android.content.Context
import android.media.AudioManager
import android.os.BatteryManager
import android.os.SystemClock
import dev.luinbytes.dynamicisland.core.DiagnosticLine
import dev.luinbytes.dynamicisland.core.IslandAccessory
import dev.luinbytes.dynamicisland.core.IslandAction
import dev.luinbytes.dynamicisland.core.IslandActionRole
import dev.luinbytes.dynamicisland.core.IslandAdapter
import dev.luinbytes.dynamicisland.core.IslandAlert
import dev.luinbytes.dynamicisland.core.IslandContent
import dev.luinbytes.dynamicisland.core.IslandGlyph
import dev.luinbytes.dynamicisland.core.IslandIcon
import dev.luinbytes.dynamicisland.core.IslandLifecycle
import dev.luinbytes.dynamicisland.core.IslandPalette
import dev.luinbytes.dynamicisland.core.IslandProgress
import dev.luinbytes.dynamicisland.core.IslandSettings
import dev.luinbytes.dynamicisland.core.IslandSettingsStore
import dev.luinbytes.dynamicisland.core.IslandSource
import dev.luinbytes.dynamicisland.core.IslandSourceKind
import dev.luinbytes.dynamicisland.core.IslandStateEngine
import dev.luinbytes.dynamicisland.core.IslandTemplate
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertPolicy
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertSpec
import dev.luinbytes.dynamicisland.sources.device.DeviceAlertToggles
import dev.luinbytes.dynamicisland.sources.device.DeviceReading
import dev.luinbytes.dynamicisland.sources.device.RingerMode

/**
 * The phone itself: brief banners for power, battery, ringer, Do Not Disturb and audio outputs,
 * and activities for the flashlight and for charging.
 */
object DeviceSource : IslandAdapter {
    override val idPrefix = "system"
    const val ACTION_TORCH_OFF = "off"
    private const val TORCH_ID = "system:torch"
    private const val CHARGING_ID = "system:charging"
    private const val PUBLISHER = "dev.luinbytes.dynamicisland"

    /** BatteryManager.BATTERY_PLUGGED_DOCK, which only has a name from API 33. */
    private const val PLUGGED_DOCK = 8

    private var signals: DeviceSignals? = null
    private val policy = DeviceAlertPolicy()
    private var state = DeviceSignalSnapshot()
    private val activities = HashMap<String, Published>()

    private class Published(val startedAt: Long, var revision: Long, var content: IslandContent)

    override fun start(context: Context) {
        if (signals != null) return
        signals = DeviceSignals(context, ::onAudioOutput, ::onSignals).also { it.start() }
    }

    override fun onSettingsChanged(previous: IslandSettings, current: IslandSettings) {
        if (previous.torchActivity != current.torchActivity ||
            previous.chargingActivity != current.chargingActivity
        ) {
            syncActivities()
        }
    }

    override fun performAction(sourceId: String, actionId: String): Boolean =
        sourceId == TORCH_ID && actionId == ACTION_TORCH_OFF &&
            sourceId in activities && signals?.turnTorchOff() == true

    override fun open(sourceId: String): Boolean = false

    override fun diagnostics(): List<DiagnosticLine> {
        val s = state
        return listOf(
            DiagnosticLine("Battery", s.batteryPercent?.let { "$it%" } ?: "unknown", s.batteryPercent != null),
            DiagnosticLine(
                "Charging",
                when (powered(s)) {
                    null -> "unknown"
                    false -> "no"
                    true -> listOfNotNull(
                        if (s.batteryFull == true) "full" else "yes",
                        plugName(s.plugType),
                    ).joinToString(", ")
                },
            ),
            DiagnosticLine("Ringer", ringer(s.ringerMode)?.let(::ringerName) ?: "unknown"),
            DiagnosticLine(
                "Flashlight",
                when {
                    s.torchAvailable == false -> "not available"
                    s.torchEnabled == true -> "on"
                    s.torchEnabled == false -> "off"
                    else -> "unknown"
                },
            ),
            DiagnosticLine("Do Not Disturb", s.doNotDisturb?.let { if (it) "on" else "off" } ?: "unknown"),
            DiagnosticLine(
                "Audio outputs",
                s.audioOutputs.joinToString(", ").ifEmpty { "phone speaker only" },
                reportValue = "${s.audioOutputs.size} connected",
            ),
        )
    }

    private fun onSignals(snapshot: DeviceSignalSnapshot) {
        state = snapshot
        IslandLog.log(
            "device",
            "reading battery=${snapshot.batteryPercent} powered=${powered(snapshot)} full=${snapshot.batteryFull} " +
                "ringer=${ringer(snapshot.ringerMode)} dnd=${snapshot.doNotDisturb} torch=${snapshot.torchEnabled} " +
                "audioOutputs=${snapshot.audioOutputs.size}",
        )
        val reading = DeviceReading(
            batteryPercent = snapshot.batteryPercent,
            powered = powered(snapshot),
            batteryFull = snapshot.batteryFull,
            ringer = ringer(snapshot.ringerMode),
            doNotDisturb = snapshot.doNotDisturb,
        )
        policy.onReading(reading, toggles(), SystemClock.elapsedRealtime()).forEach(::post)
        syncActivities()
    }

    private fun onAudioOutput(change: AudioOutputChange) {
        // The kind and direction; the name is the owner's own and stays out.
        IslandLog.log("device", "audio output ${change.kind} connected=${change.connected}")
        policy.onAudioOutput(change.name, change.kind, change.connected, toggles(), SystemClock.elapsedRealtime())
            ?.let(::post)
    }

    private fun toggles(): DeviceAlertToggles {
        val settings = IslandSettingsStore.settings
        return DeviceAlertToggles(
            charging = settings.chargingAlerts,
            battery = settings.batteryAlerts,
            ringer = settings.ringerAlerts,
            focus = settings.focusAlerts,
            audio = settings.audioDeviceAlerts,
        )
    }

    private fun post(spec: DeviceAlertSpec) {
        IslandLog.log("device", "alert raised ${spec.id} ms=${spec.durationMillis} haptic=${spec.haptic}")
        IslandStateEngine.postAlert(
            IslandAlert(
                id = spec.id,
                content = IslandContent(
                    template = IslandTemplate.STATUS,
                    icon = IslandIcon.Glyph(spec.glyph),
                    accent = spec.accent,
                    title = spec.title,
                    subtitle = spec.subtitle,
                    accessory = spec.label?.let { IslandAccessory.Label(it) } ?: IslandAccessory.None,
                ),
                durationMillis = spec.durationMillis,
                haptic = spec.haptic,
            ),
        )
    }

    private fun syncActivities() {
        val settings = IslandSettingsStore.settings
        val s = state
        show(TORCH_ID, torchContent().takeIf { settings.torchActivity && s.torchEnabled == true })
        show(CHARGING_ID, chargingContent(s).takeIf { settings.chargingActivity && powered(s) == true })
    }

    /** Publishes [content] under [id], or ends the activity when it is null. */
    private fun show(id: String, content: IslandContent?) {
        val current = activities[id]
        if (content == null) {
            // The ID is reused next time, so the engine must forget it rather than tombstone it.
            if (activities.remove(id) != null) {
                IslandLog.log("device", "activity $id ended")
                IslandStateEngine.discard(id)
            }
            return
        }
        if (current?.content == content) return
        if (current == null) IslandLog.log("device", "activity $id started")
        val now = SystemClock.elapsedRealtime()
        val next = current?.also {
            it.revision += 1L
            it.content = content
        } ?: Published(now, 1L, content).also { activities[id] = it }
        IslandStateEngine.upsert(
            IslandSource(
                id = id,
                kind = IslandSourceKind.SYSTEM,
                lifecycle = IslandLifecycle.ACTIVE,
                revision = next.revision,
                publisherId = PUBLISHER,
                startedAtMillis = next.startedAt,
                updatedAtMillis = now,
                content = content,
            ),
        )
    }

    private fun torchContent() = IslandContent(
        template = IslandTemplate.STATUS,
        icon = IslandIcon.Glyph(IslandGlyph.FLASHLIGHT),
        accent = IslandPalette.WARNING,
        title = "Flashlight",
        subtitle = "On",
        accessory = IslandAccessory.Glyph(IslandGlyph.FLASHLIGHT),
        actions = listOf(IslandAction(ACTION_TORCH_OFF, "Turn off", IslandGlyph.FLASHLIGHT, IslandActionRole.PRIMARY)),
    )

    private fun chargingContent(s: DeviceSignalSnapshot): IslandContent {
        val percent = s.batteryPercent
        val label = percent?.let { "$it%" }
        return IslandContent(
            template = IslandTemplate.STATUS,
            icon = IslandIcon.Glyph(IslandGlyph.BOLT),
            accent = IslandPalette.CHARGE,
            title = if (s.batteryFull == true || percent == 100) "Fully charged" else "Charging",
            subtitle = label,
            accessory = label?.let { IslandAccessory.Label(it) } ?: IslandAccessory.Glyph(IslandGlyph.BOLT),
            progress = percent?.let { IslandProgress.Fraction(it / 100f) },
        )
    }

    /** External power is connected. The plug is the better witness; status is the fallback. */
    private fun powered(s: DeviceSignalSnapshot): Boolean? = s.plugType?.let { it != 0 } ?: s.charging

    private fun ringer(mode: Int?): RingerMode? = when (mode) {
        AudioManager.RINGER_MODE_SILENT -> RingerMode.SILENT
        AudioManager.RINGER_MODE_VIBRATE -> RingerMode.VIBRATE
        AudioManager.RINGER_MODE_NORMAL -> RingerMode.RING
        else -> null
    }

    private fun ringerName(mode: RingerMode): String = when (mode) {
        RingerMode.SILENT -> "silent"
        RingerMode.VIBRATE -> "vibrate"
        RingerMode.RING -> "ring"
    }

    private fun plugName(plugType: Int?): String? = when (plugType) {
        BatteryManager.BATTERY_PLUGGED_AC -> "wall charger"
        BatteryManager.BATTERY_PLUGGED_USB -> "USB"
        BatteryManager.BATTERY_PLUGGED_WIRELESS -> "wireless"
        PLUGGED_DOCK -> "dock"
        else -> null
    }
}
