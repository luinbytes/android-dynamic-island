package dev.luinbytes.dynamicisland.sources.media

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.media.session.MediaSession
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * Opens the phone's own sound output switcher for a player: the sheet the media player in the
 * notification shade opens. Island draws no list of devices itself and switches nothing; the
 * phone does both.
 *
 * Nothing here is a permission. The first way in is a broadcast the phone's own interface has
 * answered since Android 12; it is not a documented API, so it is only used where a system app
 * really listens for it, and there are two documented ways behind it.
 */
internal object MediaOutputSwitcher {
    enum class Route {
        /** The phone's own output sheet, also over the lock screen. */
        DIALOG,

        /** The same list as a settings panel. It opens behind a locked screen, so it needs the phone unlocked. */
        PANEL,

        /** The volume panel, which leads to the outputs. Needs the phone unlocked too. */
        VOLUME_PANEL,

        /** Android 8 and 9 have none of these: no button is shown. */
        NONE,
    }

    const val ACTION_DIALOG = "com.android.systemui.action.LAUNCH_MEDIA_OUTPUT_DIALOG"
    const val SYSTEM_UI = "com.android.systemui"
    const val EXTRA_PACKAGE = "package_name"

    // Read by Android 17's receiver and ignored before it.
    const val EXTRA_USER = "user_handle"
    const val EXTRA_TOKEN = "key_media_session_token"
    const val ACTION_PANEL = "com.android.settings.panel.action.MEDIA_OUTPUT"
    const val EXTRA_PANEL_PACKAGE = "com.android.settings.panel.extra.PACKAGE_NAME"

    private var cached: Route? = null
    private var panelPackage: String? = null

    /** Forget what was found, for when apps were installed, updated or removed. */
    fun clear() {
        cached = null
        panelPackage = null
    }

    /** The way in this phone offers. Found once and kept until [clear]. */
    fun route(context: Context, sdk: Int = Build.VERSION.SDK_INT): Route =
        cached ?: find(context, sdk).also { cached = it }

    private fun find(context: Context, sdk: Int): Route {
        if (sdk < Build.VERSION_CODES.Q) return Route.NONE
        val packages = context.packageManager
        try {
            if (sdk >= Build.VERSION_CODES.S) {
                val listening = packages.queryBroadcastReceivers(dialogIntent(), 0).any { it.activityInfo?.applicationInfo.isSystem() }
                if (listening) return Route.DIALOG
            }
            val panel = packages.queryIntentActivities(Intent(ACTION_PANEL), 0)
                .firstOrNull { it.activityInfo?.applicationInfo.isSystem() }
            if (panel != null) {
                panelPackage = panel.activityInfo.packageName
                return Route.PANEL
            }
        } catch (_: RuntimeException) {
            // The package manager would not say. The volume panel is a documented action.
        }
        return Route.VOLUME_PANEL
    }

    private fun ApplicationInfo?.isSystem(): Boolean = this != null && flags and ApplicationInfo.FLAG_SYSTEM != 0

    private fun dialogIntent() = Intent(ACTION_DIALOG).setPackage(SYSTEM_UI)

    /**
     * Asks for the switcher of [packageName]. On [Route.DIALOG] true means the request was sent:
     * a broadcast has no answer, and the phone silently does nothing when it knows no player of
     * that name. On the other routes true means the panel was started.
     */
    fun show(context: Context, packageName: String, token: MediaSession.Token?, sdk: Int = Build.VERSION.SDK_INT): Boolean {
        return try {
            when (route(context, sdk)) {
                Route.DIALOG -> {
                    context.sendBroadcast(
                        dialogIntent()
                            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                            .putExtra(EXTRA_PACKAGE, packageName)
                            .putExtra(EXTRA_USER, Process.myUserHandle())
                            .putExtra(EXTRA_TOKEN, token),
                    )
                    true
                }
                Route.PANEL -> {
                    context.startActivity(
                        Intent(ACTION_PANEL)
                            .setPackage(panelPackage)
                            .putExtra(EXTRA_PANEL_PACKAGE, packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    true
                }
                Route.VOLUME_PANEL -> {
                    context.startActivity(Intent(Settings.Panel.ACTION_VOLUME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                }
                Route.NONE -> false
            }
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }
}
