// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.dictionary

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BundledMainDictionaryTest {
    @Test fun englishOffDoesNotCopyTheBundledDictionary() {
        assertFalse(BundledMainDictionary.shouldInstallBundled(-1, 2_500_520, userAdded = false, englishEnabled = false))
        assertFalse(BundledMainDictionary.shouldInstallBundled(2_500_520, 2_500_520, userAdded = false, englishEnabled = false))
    }

    @Test fun aUserDictionaryIsNotReplaced() {
        assertFalse(BundledMainDictionary.shouldInstallBundled(100, 2_500_520, userAdded = true, englishEnabled = true))
    }

    @Test fun aFreshInstallCopiesTheBundledDictionary() {
        assertTrue(BundledMainDictionary.shouldInstallBundled(-1, 2_500_520, userAdded = false, englishEnabled = true))
    }

    @Test fun turningTheIncludedListOffSurvivesAnUpdate() {
        assertFalse(BundledMainDictionary.shouldInstallBundled(-1, 2_500_520, userAdded = false, englishEnabled = true, userDisabled = true))
        assertFalse(BundledMainDictionary.shouldInstallBundled(2_500_520, 2_500_520, userAdded = false, englishEnabled = true, userDisabled = true))
    }
}
