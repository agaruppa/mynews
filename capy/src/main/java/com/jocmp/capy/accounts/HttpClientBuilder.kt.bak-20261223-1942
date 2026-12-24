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

fun baseHttpClient() = baseHttpClientBuilder().build()

private fun baseHttpClientBuilder() =
    OkHttpClient
        .Builder()
        .addInterceptor(UserAgentInterceptor())
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)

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
