package dev.luinbytes.dynamicisland.core

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle

/** Launch helpers shared by adapters. Each returns false instead of throwing. */
object IslandIntents {

    /**
     * Sends another app's PendingIntent, opting in to the background activity start that Android
     * 14 and later require from the sender. A true result means it was dispatched, not that the
     * publisher acted on it.
     */
    fun send(context: Context, intent: PendingIntent?): Boolean {
        if (intent == null) return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                intent.send(context, 0, null, null, null, null, backgroundStartOptions())
            } else {
                intent.send()
            }
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * Sends another app's PendingIntent with [fillIn] added to it, which is how an answer
     * reaches a notification's reply button. The app has to have left its intent open to
     * additions; one that did not simply ignores them. True means dispatched, not received.
     */
    fun send(context: Context, intent: PendingIntent?, fillIn: Intent): Boolean {
        if (intent == null) return false
        return try {
            intent.send(context, 0, fillIn, null, null, null, backgroundStartOptions())
            true
        } catch (_: PendingIntent.CanceledException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    /** Opens an app's launcher activity. */
    fun launchPackage(context: Context, packageName: String): Boolean {
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun backgroundStartOptions(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        val options = ActivityOptions.makeBasic()
        @Suppress("DEPRECATION")
        options.pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        return options.toBundle()
    }
}
