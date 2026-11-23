// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard

import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic tap offsets of at most ±35% of a key width, in a random direction.
 * The same formula is copied in the signed-APK gate so HeliBoard sees the same slips.
 */
object TapNoise {
    const val FRACTION = 0.35
    private const val MULT = 6364136223846793005L
    private const val ADD = 1442695040888963407L
    /** Low 64 bits of the golden-ratio constant. The signed spelling fits in a Kotlin Long. */
    private const val MIX = -7046029254386353131L

    fun trialSeed(base: Long, word: String, trial: Int): Long {
        var hash = 0
        for (ch in word) hash = hash * 31 + ch.code
        return base xor (hash.toLong() * MIX) xor trial.toLong()
    }

    class Stream(seed: Long) {
        private var state = seed

        /** dx, dy in pixels, each drawn from one uniform and truncated toward zero. */
        fun offset(keyWidth: Int): IntArray {
            val angle = next() * 2.0 * Math.PI
            val radius = next() * FRACTION * keyWidth
            return intArrayOf((cos(angle) * radius).toInt(), (sin(angle) * radius).toInt())
        }

        private fun next(): Double {
            state = state * MULT + ADD
            val bits = (state ushr 33) and 0xFFFFFFL
            return bits.toDouble() / 0xFFFFFF.toDouble()
        }
    }
}
