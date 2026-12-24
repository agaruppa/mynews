package com.jocmp.capy.accounts

import com.jocmp.capy.ClientCertManager
import com.jocmp.capy.UserAgentInterceptor
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

private const val CONNECT_TIMEOUT_SECONDS = 10L
private const val READ_TIMEOUT_SECONDS = 20L
private const val WRITE_TIMEOUT_SECONDS = 20L

// 0.5.49: a whole call, not one socket read. connect/read/write bound a single step each, so a feed
// that trickled bytes (or a redirect chain, or a retry inside OkHttp) could hold a fetch slot for
// minutes with every individual timeout happy. A refresh pass over 68 channels keeps a slot of the
// 8-permit semaphore busy for that whole time, and the owner sees a five minute manual refresh. The
// call timeout is the ceiling for one feed: past 30 s that feed fails, its slot is released and the
// rest of the pass finishes.
private const val CALL_TIMEOUT_SECONDS = 30L

fun baseHttpClient() = baseHttpClientBuilder().build()

private fun baseHttpClientBuilder() =
    OkHttpClient
        .Builder()
        .addInterceptor(UserAgentInterceptor())
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)

fun httpClientBuilder(cachePath: URI) =
    baseHttpClientBuilder()
        .cache(
            Cache(
                directory = File(File(cachePath), "http_cache"),
                maxSize = 50L * 1024L * 1024L // 50 MiB
            )
        )

fun OkHttpClient.Builder.clientCertAlias(
    clientCertManager: ClientCertManager,
    certAlias: String
): OkHttpClient.Builder {
    if (certAlias.isNotEmpty()) {
        return clientCertManager.configure(this, certAlias)
    }
    return this
}
