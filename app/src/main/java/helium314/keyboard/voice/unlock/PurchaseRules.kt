// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

/**
 * What to do with the purchases Google Play reports, kept free of Play classes so it can be unit
 * tested. [PlayBilling] maps each Play `Purchase` to a [PurchaseInfo].
 */
object PurchaseRules {
    enum class PlayState { PURCHASED, PENDING, OTHER }

    data class PurchaseInfo(
        val products: List<String>,
        val state: PlayState,
        val acknowledged: Boolean,
        val token: String,
    )

    sealed class Outcome {
        /** The unlock is owned. [toAcknowledge] lists tokens Play still needs acknowledged. */
        data class Owned(val toAcknowledge: List<String>) : Outcome()
        /** A payment was started but is not complete (for example cash at a shop). No unlock yet. */
        object Pending : Outcome()
        /** Nothing for this product. */
        object None : Outcome()
    }

    fun decide(purchases: List<PurchaseInfo>, productId: String = DictationAccess.PRODUCT_ID): Outcome {
        val ours = purchases.filter { productId in it.products }
        val bought = ours.filter { it.state == PlayState.PURCHASED }
        if (bought.isNotEmpty()) {
            return Outcome.Owned(bought.filter { !it.acknowledged }.map { it.token }.distinct())
        }
        if (ours.any { it.state == PlayState.PENDING }) return Outcome.Pending
        return Outcome.None
    }
}
