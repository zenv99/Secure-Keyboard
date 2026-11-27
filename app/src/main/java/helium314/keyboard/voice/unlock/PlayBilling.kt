// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.voice.unlock

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import helium314.keyboard.voice.DictationLog

/**
 * Google Play Billing for the one-time in-app product [DictationAccess.PRODUCT_ID].
 * Google Play is the only way to pay in this build. The library talks to the Play Store app on
 * the phone; the keyboard itself opens no connection.
 *
 * Every callback to [Listener] runs on the main thread.
 */
class PlayBilling(context: Context, private val listener: Listener) : PurchasesUpdatedListener {
    interface Listener {
        fun onOwned(restored: Boolean) {}
        fun onPending() {}
        fun onNotOwned() {}
        fun onCancelled() {}
        fun onPrice(formattedPrice: String) {}
        fun onError(message: String) {}
    }

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var details: ProductDetails? = null
    private var ended = false

    private val client: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .enableAutoServiceReconnection()
        .build()

    private fun connected(onReady: () -> Unit) {
        if (ended) return
        if (client.isReady) { onReady(); return }
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) onReady()
                else post { listener.onError(describe(result)) }
            }
            override fun onBillingServiceDisconnected() {
                // enableAutoServiceReconnection() reconnects on the next call.
            }
        })
    }

    /** Asks Google Play which purchases this account owns. Restores the unlock after a reinstall. */
    fun restore() = connected {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        client.queryPurchasesAsync(params) { result, purchases ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) handle(purchases, restored = true)
            else post { listener.onError(describe(result)) }
        }
    }

    /** Loads the product so the price set in Play Console can be shown and bought. */
    fun loadProduct() = connected {
        val product = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(DictationAccess.PRODUCT_ID)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()
        val params = QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build()
        client.queryProductDetailsAsync(params) { result, queried ->
            val found = queried.productDetailsList.firstOrNull { it.productId == DictationAccess.PRODUCT_ID }
            post {
                if (result.responseCode == BillingClient.BillingResponseCode.OK && found != null) {
                    details = found
                    found.oneTimePurchaseOfferDetails?.formattedPrice?.let { listener.onPrice(it) }
                } else {
                    listener.onError(if (found == null && result.responseCode == BillingClient.BillingResponseCode.OK)
                        "The unlock is not available in Google Play yet." else describe(result))
                }
            }
        }
    }

    /** Opens the Google Play purchase sheet. */
    fun buy(activity: Activity) {
        val product = details
        if (product == null) {
            listener.onError("Google Play has not loaded the unlock yet. Try again in a moment.")
            loadProduct()
            return
        }
        connected {
            val productParams = BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product)
            product.oneTimePurchaseOfferDetails?.offerToken?.let { productParams.setOfferToken(it) }
            val flow = BillingFlowParams.newBuilder().setProductDetailsParamsList(listOf(productParams.build())).build()
            val result = client.launchBillingFlow(activity, flow)
            if (result.responseCode == BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED) restore()
            else if (result.responseCode != BillingClient.BillingResponseCode.OK) post { listener.onError(describe(result)) }
        }
    }

    override fun onPurchasesUpdated(result: BillingResult, purchases: MutableList<Purchase>?) {
        when (result.responseCode) {
            BillingClient.BillingResponseCode.OK -> handle(purchases.orEmpty(), restored = false)
            BillingClient.BillingResponseCode.USER_CANCELED -> post { listener.onCancelled() }
            BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> restore()
            else -> post { listener.onError(describe(result)) }
        }
    }

    private fun handle(purchases: List<Purchase>, restored: Boolean) {
        val outcome = PurchaseRules.decide(purchases.map { it.toInfo() })
        when (outcome) {
            is PurchaseRules.Outcome.Owned -> {
                DictationAccess.markUnlocked(appContext)
                DictationLog.add(appContext, if (restored) "unlock restored from Google Play" else "unlock bought in Google Play")
                outcome.toAcknowledge.forEach { acknowledge(it) }
                post { listener.onOwned(restored) }
            }
            PurchaseRules.Outcome.Pending -> {
                DictationAccess.setPending(appContext, true)
                post { listener.onPending() }
            }
            PurchaseRules.Outcome.None -> {
                // A pending payment that Play no longer reports was cancelled or expired.
                // A stored unlock is kept: it only ever comes from a PURCHASED report.
                DictationAccess.setPending(appContext, false)
                post { listener.onNotOwned() }
            }
        }
    }

    /** Play refunds a purchase that is not acknowledged within 3 days. A failure is retried on the next restore. */
    private fun acknowledge(token: String) {
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
        client.acknowledgePurchase(params) { result ->
            if (result.responseCode != BillingClient.BillingResponseCode.OK)
                DictationLog.add(appContext, "acknowledge failed, code=" + result.responseCode)
        }
    }

    fun end() {
        ended = true
        main.removeCallbacksAndMessages(null)
        client.endConnection()
    }

    private fun post(block: () -> Unit) = main.post { if (!ended) block() }

    private fun Purchase.toInfo() = PurchaseRules.PurchaseInfo(
        products = products,
        state = when (purchaseState) {
            Purchase.PurchaseState.PURCHASED -> PurchaseRules.PlayState.PURCHASED
            Purchase.PurchaseState.PENDING -> PurchaseRules.PlayState.PENDING
            else -> PurchaseRules.PlayState.OTHER
        },
        acknowledged = isAcknowledged,
        token = purchaseToken,
    )

    private fun describe(result: BillingResult): String = when (result.responseCode) {
        BillingClient.BillingResponseCode.BILLING_UNAVAILABLE,
        BillingClient.BillingResponseCode.SERVICE_UNAVAILABLE,
        BillingClient.BillingResponseCode.SERVICE_DISCONNECTED,
        BillingClient.BillingResponseCode.NETWORK_ERROR ->
            "Google Play is not reachable right now. Check that the Play Store app is signed in, then try again."
        BillingClient.BillingResponseCode.ITEM_UNAVAILABLE -> "The unlock is not available in Google Play yet."
        else -> "Google Play could not finish this (code " + result.responseCode + "). Try again."
    }

    companion object {
        /**
         * Silent restore on the first dictation after install, so a reinstall gets a bought unlock
         * back without a screen. Ends its own connection.
         */
        fun restoreQuietly(context: Context) {
            if (DictationAccess.isUnlocked(context)) return
            var billing: PlayBilling? = null
            val done = object : Listener {
                override fun onOwned(restored: Boolean) { billing?.end() }
                override fun onPending() { billing?.end() }
                override fun onNotOwned() { billing?.end() }
                override fun onError(message: String) { billing?.end() }
            }
            try {
                billing = PlayBilling(context, done).also { it.restore() }
            } catch (e: Exception) {
                DictationLog.add(context, "quiet restore not started: " + e.javaClass.simpleName)
            }
        }
    }
}
