// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

/**
 * Words are never written to Android's system log while you type in other apps. Only the
 * keyboard's own test screens and the CI tap bench may log typed words, because the release
 * checks read them there. Zen (Nov 27): "it does not log everything we type, right?"
 */
object TypedTextLog {
    private const val BENCH = "app.securekeyboard.tapbench"

    @JvmField @Volatile var allowed: Boolean = false

    @JvmStatic
    fun onField(fieldPackage: String?, ownPackage: String) {
        allowed = fieldPackage != null && (fieldPackage == BENCH || fieldPackage == ownPackage)
    }
}
