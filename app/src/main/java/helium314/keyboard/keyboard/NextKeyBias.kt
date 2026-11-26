// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import helium314.keyboard.latin.autocorrect.KeyGeometry
import kotlin.math.hypot

/**
 * Invisible key-target weighting, the way iOS grows the keys you are likely to hit next
 * without drawing them any bigger.
 *
 * A tap that is still within [LOCK_FRACTION] of the key it landed on is never moved.
 * That keeps a ±35% key-width slip, plus the learned tap shift, on the key that was
 * actually pressed. Only a touch out toward the gap is pulled onto a likely neighbour.
 */
object NextKeyBias {
    /** Fraction of key width. Inside this radius the geometric key always wins. */
    const val LOCK_FRACTION = 0.49f

    /** How far, in key widths, a likely neighbour may reach across the gap. */
    const val BONUS_FRACTION = 0.18f

    /** Neighbours farther than this (key widths, centre to centre) are not candidates. */
    const val MAX_NEIGHBOR = 1.65f

    data class Spot(val letter: Char, val centerX: Float, val centerY: Float)

    private val likely = HashSet<Char>()

    @JvmStatic
    fun update(typed: String?, words: List<String>?) {
        val prefix = typed?.lowercase() ?: ""
        val next = HashSet<Char>()
        if (words != null) {
            for (raw in words) {
                val word = raw.lowercase()
                if (word.length <= prefix.length) continue
                if (prefix.isNotEmpty() && !word.startsWith(prefix)) continue
                val ch = KeyGeometry.baseLetter(word[prefix.length])
                if (ch in 'a'..'z') next.add(ch)
                if (next.size >= 8) break
            }
        }
        synchronized(likely) {
            likely.clear()
            likely.addAll(next)
        }
    }

    @JvmStatic
    fun likelyLetters(): Set<Char> = synchronized(likely) { likely.toSet() }

    /**
     * @return -1 to keep [primary], or the index in [neighbors] of the key to use instead.
     */
    fun preferIndex(
        touchX: Float,
        touchY: Float,
        primary: Spot,
        keyWidth: Float,
        neighbors: List<Spot>,
        likelyLetters: Set<Char>,
    ): Int {
        if (likelyLetters.isEmpty() || keyWidth <= 0f) return -1
        if (primary.letter in likelyLetters) return -1
        val distPrimary = hypot(touchX - primary.centerX, touchY - primary.centerY)
        if (distPrimary <= keyWidth * LOCK_FRACTION) return -1
        var best = -1
        var bestScore = distPrimary
        for (i in neighbors.indices) {
            val spot = neighbors[i]
            if (spot.letter !in likelyLetters || spot.letter == primary.letter) continue
            if (hypot(spot.centerX - primary.centerX, spot.centerY - primary.centerY) > keyWidth * MAX_NEIGHBOR) {
                continue
            }
            val score = hypot(touchX - spot.centerX, touchY - spot.centerY) - keyWidth * BONUS_FRACTION
            if (score < bestScore) {
                bestScore = score
                best = i
            }
        }
        return best
    }

    @JvmStatic
    fun prefer(keyboard: Keyboard, primary: Key, touchX: Int, touchY: Int): Key {
        val primaryLetter = letterOf(primary) ?: return primary
        val wanted = likelyLetters()
        if (wanted.isEmpty()) return primary
        val keyW = keyboard.mMostCommonKeyWidth.toFloat()
        if (keyW <= 0f) return primary
        val near = try {
            keyboard.getNearestKeys(touchX, touchY)
        } catch (_: Throwable) {
            return primary
        }
        val spots = ArrayList<Spot>(near.size)
        val keys = ArrayList<Key>(near.size)
        for (key in near) {
            val letter = letterOf(key) ?: continue
            spots.add(Spot(letter, key.x + key.width / 2f, key.y + key.height / 2f))
            keys.add(key)
        }
        val chosen = preferIndex(
            touchX.toFloat(), touchY.toFloat(),
            Spot(primaryLetter, primary.x + primary.width / 2f, primary.y + primary.height / 2f),
            keyW, spots, wanted,
        )
        return if (chosen < 0) primary else keys[chosen]
    }

    private fun letterOf(key: Key): Char? {
        val code = key.code
        if (code < 'A'.code || code > 'z'.code) return null
        val ch = KeyGeometry.baseLetter(code.toChar())
        return if (ch in 'a'..'z') ch else null
    }
}
