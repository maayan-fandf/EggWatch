package com.eggwatch.app

import android.content.Context
import androidx.core.content.edit

/**
 * Where and when the last light-rail ticket was boarded, whoever created it.
 *
 * After a ticket card is closed, Egged can offer that ticket's station again
 * even when the user is somewhere else, and even after it looked for a station
 * (seen on real rides). So the same station twice in a row
 * gets checked before buying.
 */
object LastRide {

    private const val PREFS = "last_ride"
    private const val KEY_STATION = "station"
    private const val KEY_AT = "at"
    private const val KEY_SEEN_HASH = "seenHash"
    private const val KEY_SEEN_AT = "seenAt"
    private const val SUSPECT_MS = 12 * 60 * 60_000L

    fun save(context: Context, station: String, at: Long) {
        if (station.isBlank()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) {
            putString(KEY_STATION, station)
            putLong(KEY_AT, at)
        }
    }

    fun save(context: Context, ticket: EggDriver.Screen.ActiveTicket) {
        if (!ticket.lightRail) return
        val age = ticket.ageMinutes() ?: 0
        save(context, ticket.station, System.currentTimeMillis() - age * 60_000L)
    }

    /** Minutes since the last known light-rail boarding, or null if there is none. */
    fun minutesSince(context: Context): Long? {
        val at = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_AT, 0L)
        if (at == 0L) return null
        return ((System.currentTimeMillis() - at) / 60_000L).coerceAtLeast(0L)
    }

    /**
     * When the ride for code [hash] began: the time on the card ([ticket]), or the
     * first time we saw the code if that is earlier or the card has no time. The
     * card has no date, so first-seen keeps a day-old card from looking new.
     */
    fun boardedAt(context: Context, hash: String, ticket: EggDriver.Screen.ActiveTicket?, now: Long): Long {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val firstSeen = if (prefs.getString(KEY_SEEN_HASH, null) == hash) {
            prefs.getLong(KEY_SEEN_AT, now)
        } else {
            prefs.edit(commit = true) {
                putString(KEY_SEEN_HASH, hash)
                putLong(KEY_SEEN_AT, now)
            }
            now
        }
        val onCard = ticket?.ageMinutes()?.let { now - it * 60_000L } ?: return firstSeen
        return minOf(firstSeen, onCard)
    }

    /** True when [station] may be a leftover from the last ticket. */
    fun isSuspect(context: Context, station: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return station == prefs.getString(KEY_STATION, null) &&
            System.currentTimeMillis() - prefs.getLong(KEY_AT, 0L) < SUSPECT_MS
    }
}
