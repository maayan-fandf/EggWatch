package com.eggwatch.app

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import com.eggwatch.shared.RideProtocol
import com.eggwatch.shared.RideStatus
import com.eggwatch.shared.RideStatus.State
import com.eggwatch.shared.TilePolicy
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Woken by Play Services when the watch asks for a ride. */
class RideRequestListener : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path.startsWith(RideProtocol.PATH_PREFIX)) {
            RideRunner.onMessage(this, event.path, event.sourceNodeId)
        }
    }
}

/**
 * Starts a light-rail ride in Egged on behalf of the watch.
 *
 * It walks Egged to the station panel, looking again for up to
 * [STATION_SEARCH_MS] when no station is found. Creating a ticket charges the
 * user, so "create ticket" is pressed at most once per request:
 *  - from the app ([RideProtocol.PATH_PREPARE]): after the watch confirms the
 *    station, price and passenger count;
 *  - from the tile ([RideProtocol.PATH_BUY]): right away, because the tap was the
 *    approval. It falls back to asking only when a plain "yes" can't be assumed:
 *    a ride that began in the last [TilePolicy.SHOW_MINUTES] with no card in Egged
 *    (it may be the exit gate), more than one passenger, the last ticket's station still showing after
 *    refreshing (see [LastRide]), a leftover station panel that couldn't be
 *    refreshed, or "create" was already pressed minutes ago and Egged doesn't
 *    show a ticket for it;
 *  - "new ticket" ([RideProtocol.PATH_NEW]): like the tile, but the user has
 *    already chosen a new ticket over the recent one.
 *
 * Egged keeps showing a light-rail ticket for hours. One that is too young to
 * replace (see [Mode]) is just re-sent; an older one is closed and a new ride
 * starts. Israel Railways tickets are never closed, since they open the exit
 * gate. The QR itself reaches the watch through the normal mirror
 * ([TicketWatcherService] screenshots the ticket screen and publishes it).
 */
object RideRunner {

    private const val TAG = "RideRunner"
    private const val UNLOCK_WAIT_MS = 60_000L
    private const val OPEN_WAIT_MS = 10_000L
    private const val STATION_WAIT_MS = 15_000L
    private const val STATION_SEARCH_MS = 90_000L
    private const val RETRY_PAUSE_MS = 2_000L

    /** How long the station panel must read the same before it is trusted. */
    private const val SETTLE_MS = 1_500L

    /** Pressing "create" again this soon is more likely a lost ticket than a new ride. */
    private const val REPEAT_GUARD_MS = 5 * 60_000L
    private const val PREFS = "ride"
    private const val KEY_LAST_CREATE = "lastCreateAt"

    private const val CONFIRM_WAIT_MS = 30_000L
    private const val TICKET_WAIT_MS = 20_000L

    /** Egged once took 28 s to show a new ticket. Must stay under the watch's 45 s limit. */
    private const val NEW_TICKET_WAIT_MS = 40_000L
    private const val STATION_REFRESHES = 2

    /** How the ride was requested, and the age from which an open ticket may be replaced. */
    private enum class Mode(val replaceAfterMinutes: Int) {
        /** The user is told the station and price, and confirms, before paying. */
        PREPARE(90),

        /** Younger tickets go to the watch, where a swipe right offers a new one. */
        TILE(TilePolicy.SHOW_MINUTES),

        /** Still not one that was only just created: that's a ticket the watch hadn't seen. */
        NEW((REPEAT_GUARD_MS / 60_000L).toInt()),
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var job: Job? = null
    @Volatile private var confirmation: CompletableDeferred<Boolean>? = null
    @Volatile private var lastStatus: RideStatus? = null

    fun onMessage(context: Context, path: String, watchNode: String?) {
        val app = context.applicationContext
        RideLog.init(app)
        when (path) {
            RideProtocol.PATH_PREPARE, RideProtocol.PATH_BUY, RideProtocol.PATH_NEW -> {
                val previous = job
                if (previous?.isActive == true) {
                    // A second tap while we work: just repeat where we are.
                    lastStatus?.let { scope.launch { WatchLink.sendRideStatus(app, watchNode, it) } }
                    return
                }
                lastStatus = null
                val mode = when (path) {
                    RideProtocol.PATH_BUY -> Mode.TILE
                    RideProtocol.PATH_NEW -> Mode.NEW
                    else -> Mode.PREPARE
                }
                job = scope.launch {
                    // A cancelled run may still be cleaning up; never drive Egged twice at once.
                    previous?.join()
                    run(app, watchNode, mode)
                }
            }
            RideProtocol.PATH_CONFIRM -> confirmation?.complete(true)
            RideProtocol.PATH_CANCEL -> {
                confirmation?.complete(false)
                job?.cancel()
            }
        }
    }

    private suspend fun run(context: Context, watchNode: String?, mode: Mode) {
        val startedAt = System.currentTimeMillis()
        val sinceLastRide = LastRide.minutesSince(context)
        RideLog.add("ride_request") { put("mode", mode.name) }
        suspend fun say(status: RideStatus) {
            lastStatus = status
            Log.i(TAG, "status: $status")
            RideLog.add("ride_status") {
                put("state", status.state.name)
                put("message", status.message)
            }
            WatchLink.sendRideStatus(context, watchNode, status)
        }
        suspend fun fail(message: String) = say(RideStatus(State.ERROR, message))

        val service = TicketWatcherService.instance ?: return fail("שירות השיקוף כבוי בטלפון")
        val egg = EggDriver(service)
        val screenHold = ScreenHold(service)
        var lockWhenDone = false
        try {
            service.holdTickets = true
            say(RideStatus(State.WORKING, "מעיר את הטלפון…"))
            when (PhoneWaker.wake(context)) {
                PhoneWaker.Result.ALREADY_ON -> Unit
                PhoneWaker.Result.WOKE -> lockWhenDone = true
                PhoneWaker.Result.LOCKED -> {
                    lockWhenDone = true
                    say(RideStatus(State.NEEDS_UNLOCK, "צריך לפתוח את הטלפון פעם אחת"))
                    PhoneWaker.nudge(context)
                    if (!PhoneWaker.awaitUnlocked(context, UNLOCK_WAIT_MS)) return fail("הטלפון לא נפתח")
                }
                PhoneWaker.Result.NOT_STARTED -> return fail("לא הצלחתי להדליק את מסך הטלפון")
            }

            // Looking for a station can outlast the screen timeout, and Egged must stay visible.
            screenHold.acquire()
            say(RideStatus(State.WORKING, "פותח את אגד…"))
            if (!egg.open()) return fail("אגד לא מותקנת בטלפון")
            var screen = egg.await(OPEN_WAIT_MS) { it.known() }
            if (screen == null) {
                // Egged opened on some other tab or page: try its payment tab once.
                egg.goHomeTab()
                screen = egg.await(5_000) { it.known() } ?: return fail("מסך לא מוכר באגד")
            }

            if (screen is EggDriver.Screen.ActiveTicket) {
                LastRide.save(context, screen)
                val age = screen.ageMinutes()
                if (!screen.lightRail || age == null || age < mode.replaceAfterMinutes) {
                    return deliver(egg, service, startedAt, created = false) { say(it) }
                }
                say(RideStatus(State.WORKING, "סוגר את הכרטיס הישן…"))
                RideLog.add("ride_close_old") {
                    put("station", screen.station)
                    put("age", age)
                }
                val closed = egg.closeTicket(screen) &&
                    egg.await(5_000) { it.known()?.takeUnless { s -> s is EggDriver.Screen.ActiveTicket } } != null
                if (!closed) return fail("לא הצלחתי לסגור את הכרטיס הישן – לא נוצר כרטיס")
            }

            // A panel left open from an earlier ride can still name the old station.
            var stalePanel = false
            if (egg.screen() is EggDriver.Screen.StationPanel) {
                stalePanel = !egg.refreshAndWait()
                RideLog.add("ride_leftover_panel") { put("refreshed", !stalePanel) }
            }

            var found = findStation(egg) { say(it) }
            var refreshes = 0
            while (found is EggDriver.Screen.StationPanel &&
                LastRide.isSuspect(context, found.station) && refreshes < STATION_REFRESHES
            ) {
                val sameStation = found.station
                refreshes++
                RideLog.add("ride_same_station") { put("station", sameStation) }
                say(RideStatus(State.WORKING, "בודק שוב את התחנה… ($refreshes)"))
                egg.refreshAndWait()
                found = findStation(egg) { say(it) }
            }

            val panel = when (found) {
                // It wasn't there when Egged opened, so it was just created; never close it.
                is EggDriver.Screen.ActiveTicket ->
                    return deliver(egg, service, startedAt, created = false) { say(it) }
                is EggDriver.Screen.StationPanel -> found
                EggDriver.Screen.NotAtStation, EggDriver.Screen.NoStationFound -> {
                    if (found == EggDriver.Screen.NotAtStation) egg.dismissNotAtStation()
                    return say(RideStatus(State.NOT_AT_STATION, "לא נמצאה תחנה גם אחרי כמה ניסיונות"))
                }
                null -> return fail("אגד כבר לא על המסך – לא נוצר כרטיס")
                else -> return fail("אגד לא הציגה תחנה – לא נוצר כרטיס")
            }
            val suspect = LastRide.isSuspect(context, panel.station)

            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val sinceLastCreate = System.currentTimeMillis() - prefs.getLong(KEY_LAST_CREATE, 0L)
            val askBecause = when {
                sinceLastCreate in 0 until REPEAT_GUARD_MS -> "כבר ביקשת כרטיס לפני רגע. ליצור עוד אחד?"
                mode == Mode.TILE && sinceLastRide != null && sinceLastRide < TilePolicy.SHOW_MINUTES ->
                    "עלית לפני $sinceLastRide דק׳. לקנות כרטיס חדש?"
                panel.passengers != 1 -> "באגד נבחר יותר מנוסע אחד"
                stalePanel || suspect -> "זו גם התחנה הקודמת. היא נכונה?"
                mode == Mode.PREPARE -> ""
                else -> null
            }
            if (askBecause != null) {
                val gate = CompletableDeferred<Boolean>()
                confirmation = gate
                say(
                    RideStatus(
                        State.CONFIRM, askBecause,
                        station = panel.station, price = panel.price, passengers = panel.passengers,
                    )
                )
                val confirmed = withTimeoutOrNull(CONFIRM_WAIT_MS) { gate.await() } ?: false
                confirmation = null
                if (!confirmed) return say(RideStatus(State.CANCELLED, "בוטל – לא נוצר כרטיס"))
            }

            say(RideStatus(State.WORKING, "${panel.station}: יוצר כרטיס…"))
            // Press only if Egged still shows exactly what was approved or settled on.
            if (egg.screen() != panel) return fail("המסך באגד השתנה – לא נוצר כרטיס")
            RideLog.add("ride_create") {
                put("mode", mode.name)
                put("station", panel.station)
                put("price", panel.price)
                put("passengers", panel.passengers)
            }
            // Saved before the press, and synchronously: if we die mid-way the next
            // tap must ask rather than risk paying twice.
            val pressedAt = System.currentTimeMillis()
            prefs.edit(commit = true) { putLong(KEY_LAST_CREATE, pressedAt) }
            LastRide.save(context, panel.station, pressedAt)
            if (!egg.createTicket()) return fail("לא בטוח שהלחיצה נקלטה – כדאי לבדוק באגד")
            deliver(egg, service, pressedAt, created = true) { say(it) }
        } finally {
            confirmation = null
            service.holdTickets = false
            screenHold.release()
            if (lockWhenDone) withContext(NonCancellable) {
                delay(1_500)
                service.lockScreen()
            }
        }
    }

    /**
     * Gets Egged to a settled station panel or an active ticket, trying again for
     * up to [STATION_SEARCH_MS] (underground, the first location fixes often miss).
     * Nothing here can create a ticket. Returns the last screen seen when time runs
     * out, and null if Egged is no longer in front — it isn't pulled back, since
     * that means the user moved on.
     */
    private suspend fun findStation(egg: EggDriver, say: suspend (RideStatus) -> Unit): EggDriver.Screen? {
        val deadline = SystemClock.elapsedRealtime() + STATION_SEARCH_MS
        var attempt = 1
        while (true) {
            // The count also keeps the watch from thinking the phone went quiet.
            say(RideStatus(State.WORKING, if (attempt == 1) "מחפש תחנה…" else "מחפש תחנה שוב… ($attempt)"))
            if (egg.screen() == EggDriver.Screen.NotAtStation) {
                egg.dismissNotAtStation()
                egg.await(5_000) { it.known()?.takeUnless { s -> s == EggDriver.Screen.NotAtStation } }
            }
            when (egg.screen()) {
                // Only from Home: if the panel is open, tapping the row would close it.
                EggDriver.Screen.Home -> egg.openLightRailPanel()
                EggDriver.Screen.NoStationFound -> {
                    egg.retryStation()
                    // Let Egged start looking again before reading its answer.
                    egg.await(3_000) { it.takeUnless { s -> s == EggDriver.Screen.NoStationFound } }
                }
                else -> Unit
            }
            val screen = egg.await(STATION_WAIT_MS) { it.decided() } ?: egg.screen()
            if (screen == null || screen is EggDriver.Screen.ActiveTicket) return screen
            if (screen is EggDriver.Screen.StationPanel) {
                // Egged can change the station or bring up an active ticket a moment later.
                delay(SETTLE_MS)
                if (egg.screen() == screen) return screen
            }
            if (SystemClock.elapsedRealtime() >= deadline) {
                // Never hand back a panel that didn't settle.
                return if (screen is EggDriver.Screen.StationPanel) EggDriver.Screen.Other else screen
            }
            attempt++
            delay(RETRY_PAUSE_MS)
        }
    }

    /** Asks Egged to look for the station again. False if it didn't visibly start looking. */
    private suspend fun EggDriver.refreshAndWait(): Boolean =
        refreshStation() &&
            await(3_000) { it.takeUnless { s -> s is EggDriver.Screen.StationPanel } } != null

    /** Waits for the mirror to publish the ticket Egged is now showing. */
    private suspend fun deliver(
        egg: EggDriver,
        service: TicketWatcherService,
        since: Long,
        created: Boolean,
        say: suspend (RideStatus) -> Unit,
    ) {
        service.holdTickets = false
        say(RideStatus(State.WORKING, if (created) "ממתין לכרטיס…" else "יש כבר כרטיס פעיל, שולח לשעון…"))
        // The mirror skips a code it already sent; an active ticket must still reach the watch.
        if (!created) service.republishNext()
        service.ensureWatching()
        val ticket = withTimeoutOrNull(if (created) NEW_TICKET_WAIT_MS else TICKET_WAIT_MS) {
            WatchLink.latest.first { it != null && !it.isTest && it.capturedAt >= since }
        }
        say(
            when {
                ticket != null ->
                    RideStatus(State.TICKET_READY, if (created) "הכרטיס נוצר" else "יש כבר כרטיס פעיל")
                egg.screen() is EggDriver.Screen.ActiveTicket ->
                    RideStatus(State.ERROR, "יש כרטיס פעיל, אבל הקוד לא הגיע לשעון – אפשר להציג מהטלפון")
                else ->
                    RideStatus(State.ERROR, "ביקשתי כרטיס אבל הוא לא הופיע – כדאי לבדוק באגד")
            }
        )
    }

    private fun EggDriver.Screen?.known(): EggDriver.Screen? =
        this?.takeUnless { it == EggDriver.Screen.Other }

    /** A screen that answers "can we buy here?" — not one Egged is still loading. */
    private fun EggDriver.Screen?.decided(): EggDriver.Screen? = when (this) {
        is EggDriver.Screen.StationPanel,
        EggDriver.Screen.NoStationFound,
        EggDriver.Screen.NotAtStation,
        is EggDriver.Screen.ActiveTicket -> this
        else -> null
    }
}
