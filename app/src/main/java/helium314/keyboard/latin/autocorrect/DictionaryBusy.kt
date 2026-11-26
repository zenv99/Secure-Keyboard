// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.autocorrect

import java.util.concurrent.atomic.AtomicInteger

/** Lookups that returned immediately because the dictionary lock was busy. */
object DictionaryBusy {
    @JvmField val skipped = AtomicInteger()
}
