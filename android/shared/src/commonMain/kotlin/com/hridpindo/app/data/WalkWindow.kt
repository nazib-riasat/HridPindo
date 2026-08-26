package com.hridpindo.app.data

/**
 * Pure sliding-window peak over per-minute step counts — no Android dependencies, so it's
 * directly unit-testable (see WalkWindowTest). Used to find the *best* contiguous 6-minute
 * stretch of walking in a day's worth of Health Connect step history, which becomes the
 * passive 6-minute-walk estimate (distinct from the supervised, timed 6MWT).
 */
object WalkWindow {
    /**
     * The maximum total steps over any [window] consecutive entries of [perMinute].
     *
     * @param perMinute steps per minute, dense and in time order (gaps already filled with 0).
     * @param window number of consecutive minutes to sum (e.g. 6).
     * @return (peakSum, startIndex) — or (0, -1) when there aren't [window] minutes of data.
     */
    fun peak(perMinute: IntArray, window: Int): Pair<Int, Int> {
        if (window <= 0 || perMinute.size < window) return 0 to -1
        var sum = 0
        for (i in 0 until window) sum += perMinute[i]
        var best = sum
        var bestStart = 0
        for (i in window until perMinute.size) {
            sum += perMinute[i] - perMinute[i - window]
            if (sum > best) {
                best = sum
                bestStart = i - window + 1
            }
        }
        return best to bestStart
    }
}
