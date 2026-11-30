package com.eggwatch.shared

/**
 * What a tap on the tile means, given how long ago the last ride began.
 *
 * The tile can't tell the entrance gate from the exit gate, and buying by
 * mistake costs money, so a recent ticket always wins over a purchase.
 */
object TilePolicy {

    enum class Action { SHOW, BUY }

    /**
     * Until then the ticket is shown straight away, with no question. It's generous
     * because a long ride may still be going on.
     */
    const val SHOW_MINUTES = 180

    /** [ageMs] is null when there is no ticket. A negative age is clock skew: a new ticket. */
    fun onTap(ageMs: Long?): Action = when {
        ageMs == null -> Action.BUY
        ageMs < SHOW_MINUTES * 60_000L -> Action.SHOW
        else -> Action.BUY
    }
}
