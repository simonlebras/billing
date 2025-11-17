package com.example.billing.test

import android.app.Activity
import android.content.Context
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
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

class BillingClientWrapper(context: Context) : PurchasesUpdatedListener {
    private val billingClient = BillingClient.newBuilder(context)
        .setListener(this)
        .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
        .build()

    private val connectionMutex = Mutex()

    private var purchaseDeferred: CompletableDeferred<Purchase>? = null

    private suspend fun startConnection(): Either<BillingResult> {
        return connectionMutex.withLock {
            suspendCancellableCoroutine { continuation ->
                billingClient.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(result: BillingResult) {
                        if (continuation.isActive) {
                            continuation.resume(result.toEither())
                        }
                    }

                    override fun onBillingServiceDisconnected() {
                        if (continuation.isActive) {
                            continuation.resume(
                                BillingResult
                                    .newBuilder()
                                    .setResponseCode(
                                        BillingClient.BillingResponseCode.SERVICE_DISCONNECTED
                                    )
                                    .build()
                                    .toEither()
                            )
                        }
                    }
                })
            }
        }
    }

    private suspend fun <T> withConnection(block: suspend BillingClient.() -> Either<T>): Either<T> {
        return withContext(Dispatchers.IO) {
            if (billingClient.isReady) {
                block.invoke(billingClient)
            } else {
                startConnection().flatMap {
                    block.invoke(billingClient)
                }
            }
        }
    }

    suspend fun getProductDetails(product: QueryProductDetailsParams.Product): Either<ProductDetails?> {
        return withConnection {
            val params = QueryProductDetailsParams.newBuilder()
                .setProductList(listOf(product))
                .build()

            val result = queryProductDetails(params)
            result.billingResult.toEither().map {
                result.productDetailsList?.firstOrNull()
            }
        }.also { result ->
            result.fold(failure = {
                val error = it.cause
                // LOG
            })
        }
    }

    suspend fun purchase(
        activity: Activity,
        product: QueryProductDetailsParams.Product
    ): Either<Purchase?> {
        return withConnection {
            getCurrentSubscription().flatMap { existingPurchase ->
                getProductDetails(product).map { productDetails ->
                    BillingFlowParams.newBuilder()
                        .setSubscriptionUpdateParams(
                            BillingFlowParams.SubscriptionUpdateParams
                                .newBuilder()
                                .apply {
                                    existingPurchase?.purchaseToken?.let { purchaseToken ->
                                        setOldPurchaseToken(purchaseToken)
                                    }
                                }
                                .build())
                        .setProductDetailsParamsList(
                            listOf(
                                BillingFlowParams.ProductDetailsParams
                                    .newBuilder()
                                    .setProductDetails(productDetails!!)
                                    .build()
                            )
                        )
                        .build()
                }
            }.flatMap { params ->
                billingClient
                    .launchBillingFlow(activity, params)
                    .toEither()
                    .map {
                        awaitPurchase()
                    }
            }
        }
    }

    private suspend fun awaitPurchase(): Purchase {
        return withContext(Dispatchers.IO) {
            CompletableDeferred<Purchase>().also {
                purchaseDeferred = it
            }.await()
        }
    }

    suspend fun getCurrentSubscription(): Either<Purchase?> {
        return withConnection {
            val params = QueryPurchasesParams.newBuilder()
                .setProductType(BillingClient.ProductType.SUBS)
                .build()

            val result = queryPurchasesAsync(params)
            result.billingResult.toEither().map {
                result.purchasesList.firstOrNull()
            }
        }
    }

    override fun onPurchasesUpdated(
        p0: BillingResult,
        p1: List<Purchase>?
    ) {
        purchaseDeferred?.complete(p1!!.first())

        purchaseDeferred = null
    }
}