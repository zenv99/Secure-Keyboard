// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import helium314.keyboard.latin.R

/**
 * "Check for updates" hands the releases page to the phone's browser. The keyboard itself
 * makes no network request and has no INTERNET permission.
 */
object ReleasesLink {
    const val URL = "https://github.com/zenv99/Secure-Keyboard/releases"

    fun intent(): Intent = Intent(Intent.ACTION_VIEW, Uri.parse(URL))
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** @return true if a browser was opened. */
    fun open(context: Context): Boolean = try {
        context.startActivity(intent())
        true
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.check_for_updates_no_browser, Toast.LENGTH_LONG).show()
        false
    } catch (e: SecurityException) {
        Toast.makeText(context, R.string.check_for_updates_no_browser, Toast.LENGTH_LONG).show()
        false
    }
}
