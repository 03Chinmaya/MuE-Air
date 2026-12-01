package com.mue.core.network

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/**
 * Retries transient failures (IOException / SocketTimeoutException / HTTP 5xx) ONCE
 * after a short backoff on fast search/home clients. Never retries 4xx or cancellations.
 */
class RetryInterceptor : Interceptor {
    companion object {
        private const val DEFAULT_BACKOFF_MS = 300L
        private const val MAX_RETRY_AFTER_MS = 2000L
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var lastException: IOException? = null

        for (attempt in 0..1) {
            if (chain.call().isCanceled()) {
                throw IOException("Canceled")
            }
            try {
                val response = chain.proceed(request)
                val code = response.code
                if (code !in 500..599 || attempt == 1 || chain.call().isCanceled()) {
                    return response
                }
                val delayMs = parseRetryAfterMs(response.header("Retry-After"))
                response.close()
                sleepBackoff(delayMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                lastException = e
                if (attempt == 1 || chain.call().isCanceled()) {
                    throw e
                }
                sleepBackoff(DEFAULT_BACKOFF_MS)
            }
        }
        throw lastException ?: IOException("Request failed after retry")
    }

    private fun parseRetryAfterMs(headerValue: String?): Long {
        val seconds = headerValue?.trim()?.toLongOrNull() ?: return DEFAULT_BACKOFF_MS
        if (seconds < 0L) return DEFAULT_BACKOFF_MS
        return minOf(seconds * 1000L, MAX_RETRY_AFTER_MS)
    }

    private fun sleepBackoff(delayMs: Long) {
        if (delayMs <= 0L) return
        try {
            Thread.sleep(delayMs)
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted during retry backoff", ie)
        }
    }
}

