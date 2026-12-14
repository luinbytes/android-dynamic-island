package dev.luinbytes.dynamicisland.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

/** Placeholder: replaced by the overlay work package. */
class IslandKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        /** Starts or stops the service to match the current settings. */
        fun sync(context: Context) = Unit
    }
}
