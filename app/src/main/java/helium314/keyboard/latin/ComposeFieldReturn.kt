// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

/**
 * WhatsApp's voice-note button hides the keyboard. The field then comes back.
 * iOS shows the keyboard again because the text field is still the one being edited.
 * Android does not, after an explicit hide, unless the keyboard asks.
 *
 * A hide that this keyboard asked for (back, the hide key, opening settings) stays hidden.
 * A password field is not brought back. A different app is not brought back.
 */
class ComposeFieldReturn {
    private var appHid = false
    private var userDismissed = false
    private var hiddenAt = 0L
    private var packageName: String? = null

    fun onImeRequestedHide() {
        userDismissed = true
        appHid = false
    }

    fun onWindowHidden(imeRequestedThisHide: Boolean, now: Long, packageName: String?) {
        if (imeRequestedThisHide || userDismissed) {
            userDismissed = true
            appHid = false
            return
        }
        appHid = true
        hiddenAt = now
        this.packageName = packageName
    }

    fun onWindowShown() {
        appHid = false
        userDismissed = false
    }

    /**
     * The editor connected again. True means the keyboard should ask to be shown.
     * [samePackage] is the package of the editor that just connected.
     */
    fun onInputStarted(
        inputViewShown: Boolean,
        password: Boolean,
        now: Long,
        samePackage: String?,
    ): Boolean {
        if (inputViewShown) {
            appHid = false
            userDismissed = false
            return false
        }
        if (!appHid || userDismissed || password) return false
        if (now - hiddenAt > RETURN_WINDOW_MS) {
            appHid = false
            return false
        }
        val previous = packageName
        if (previous != null && samePackage != null && previous != samePackage) return false
        appHid = false
        return true
    }

    fun stillWanted(): Boolean = !userDismissed

    companion object {
        /** Long enough for a voice note. Not long enough to surprise the user the next day. */
        const val RETURN_WINDOW_MS = 10 * 60 * 1000L
    }
}
