package com.example.billing.test

import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingResult

sealed interface Either<out T> {
    data class Success<T>(val value: T) : Either<T>
    data class Failure(val error: Throwable) : Either<Nothing>

    suspend fun <R> map(transform: suspend (T) -> R): Either<R> {
        return when (this) {
            is Success -> Success(transform(value))
            is Failure -> this
        }
    }

    suspend fun <R> flatMap(transform: suspend (T) -> Either<R>): Either<R> {
        return when (this) {
            is Success -> transform(value)
            is Failure -> this
        }
    }

    suspend fun fold(
        success: suspend (T) -> Unit = {},
        failure: suspend (Throwable) -> Unit = {}
    ) {
        when (this) {
            is Success -> success(value)
            is Failure -> failure(error)
        }
    }
}

fun BillingResult.toEither(): Either<BillingResult> {
    return when (responseCode) {
        BillingClient.BillingResponseCode.OK,
        BillingClient.BillingResponseCode.USER_CANCELED -> Either.Success(this)

        else -> Either.Failure(BillingError.fromError(this))
    }
}

data class BillingResponse(val responseCode: Int) {
    companion object {
        fun fromResult(result: BillingResult): BillingResponse {
            return BillingResponse(result.responseCode)
        }
    }
}

data class BillingError(val responseCode: Int) : Throwable() {
    companion object {
        fun fromError(error: BillingResult): BillingError {
            return BillingError(error.responseCode)
        }
    }
}