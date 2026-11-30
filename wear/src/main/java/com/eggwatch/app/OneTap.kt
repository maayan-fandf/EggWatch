package com.eggwatch.app

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import java.security.MessageDigest
import java.util.UUID

/**
 * Tells a real tap on our tile from any other way of opening [MainActivity].
 *
 * The tile is drawn by the system, so the activity it opens has to be exported,
 * and any app on the watch could open it. Since opening it this way spends
 * money, the tile passes a random secret that only this app stores.
 */
object OneTap {

    const val EXTRA_TOKEN = "com.eggwatch.app.ONE_TAP_TOKEN"
    private const val PREFS = "one_tap"
    private const val KEY_TOKEN = "token"

    @Synchronized
    fun token(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_TOKEN, null)
            ?: UUID.randomUUID().toString().also { prefs.edit(commit = true) { putString(KEY_TOKEN, it) } }
    }

    /** True once per tap on the tile; reopening from recents is not a tap. */
    fun consume(context: Context, intent: Intent?): Boolean {
        val given = intent?.getStringExtra(EXTRA_TOKEN) ?: return false
        intent.removeExtra(EXTRA_TOKEN)
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        return MessageDigest.isEqual(given.toByteArray(), token(context).toByteArray())
    }
}
