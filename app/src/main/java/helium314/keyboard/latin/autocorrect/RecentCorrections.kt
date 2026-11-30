// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

/**
 * The last autocorrections in this session, committed word to what was typed, so moving the cursor
 * back onto a corrected word can offer the typed word again. Memory only, never written or logged.
 */
object RecentCorrections {
    private const val MAX = 30
    private val recent = ArrayDeque<Pair<String, String>>()

    @JvmStatic
    @Synchronized
    fun note(committed: String, typed: String) {
        if (committed.isEmpty() || typed.isEmpty() || committed == typed) return
        recent.removeAll { it.first == committed }
        recent.addLast(committed to typed)
        while (recent.size > MAX) recent.removeFirst()
    }

    /** What the user typed before [committed] replaced it, or null. */
    @JvmStatic
    @Synchronized
    fun typedFor(committed: String): String? = recent.lastOrNull { it.first == committed }?.second

    @JvmStatic
    @Synchronized
    fun clear() = recent.clear()
}
