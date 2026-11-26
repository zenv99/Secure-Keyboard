// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.utils

import android.content.Context
import helium314.keyboard.latin.R

/** Inline autofill chips stay out of the suggestion strip until the plus menu opens them. */
fun showInlineAutofillInStripByDefault(): Boolean = false

/** Null when there are chips to show. Otherwise the empty-state sentence. */
fun inlineAutofillEmptyMessage(context: Context, heldCount: Int): String? =
    if (heldCount <= 0) context.getString(R.string.autofill_none) else null
