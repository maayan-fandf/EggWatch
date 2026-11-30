package com.eggwatch.shared

import com.eggwatch.shared.TilePolicy.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class TilePolicyTest {

    private fun atMinutes(minutes: Long) = TilePolicy.onTap(minutes * 60_000L)

    @Test
    fun buysWithoutATicket() = assertEquals(Action.BUY, TilePolicy.onTap(null))

    @Test
    fun showsARecentTicket() {
        assertEquals(Action.SHOW, atMinutes(0))
        assertEquals(Action.SHOW, atMinutes(90))
        assertEquals(Action.SHOW, atMinutes(179))
    }

    @Test
    fun clockSkewNeverBuys() = assertEquals(Action.SHOW, atMinutes(-2))

    @Test
    fun buysOnceTheTicketIsOld() {
        assertEquals(Action.BUY, atMinutes(180))
        assertEquals(Action.BUY, atMinutes(516))
    }

    @Test
    fun ageCountsFromBoardingNotFromTheLastResend() {
        val ticket = ticket(boardedAt = 1_000L, capturedAt = 9_000L)
        assertEquals(1_000L, ticket.startedAt)
    }

    @Test
    fun ticketFromAnOlderPhoneAppFallsBackToCaptureTime() {
        val ticket = ticket(boardedAt = 0L, capturedAt = 9_000L)
        assertEquals(9_000L, ticket.startedAt)
    }

    private fun ticket(boardedAt: Long, capturedAt: Long) = Ticket(
        modules = QrModules(1, booleanArrayOf(true)),
        capturedAt = capturedAt,
        hash = "h",
        isTest = false,
        boardedAt = boardedAt,
    )
}
