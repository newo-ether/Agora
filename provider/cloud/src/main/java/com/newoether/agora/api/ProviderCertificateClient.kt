package com.newoether.agora.api

import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * Only an explicitly admitted Provider request may use Android's active system and user roots.
 * Leave the shared client and its pool untouched. Redirects would reuse the expanded trust on
 * another destination, so return them to the caller instead. Keep OkHttp hostname verification.
 */
internal fun OkHttpClient.forProvider(
    url: HttpUrl,
    grant: ProviderUserCa?,
): OkHttpClient {
    if (grant == null || !grant.permits(url.isHttps, url.host)) return this
    val (factory, manager) = try {
        val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        val roots = KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        check(roots.size() > 0)
        managers.init(roots)
        val trust = managers.trustManagers.filterIsInstance<X509TrustManager>().single()
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        tls.socketFactory to trust
    } catch (error: Exception) {
        throw SSLPeerUnverifiedException("Android certificate store unavailable").apply { initCause(error) }
    }
    return newBuilder()
        .sslSocketFactory(factory, manager)
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            val target = chain.request().url
            if (!grant.permits(target.isHttps, target.host)) {
                throw SSLPeerUnverifiedException("Provider certificate approval changed")
            }
            chain.proceed(chain.request())
        }
        .build()
}
