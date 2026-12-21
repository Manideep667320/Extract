package com.extract.whatsappcollector.data.remote

import com.extract.whatsappcollector.BuildConfig
import com.extract.whatsappcollector.auth.AuthTokenProvider
import com.extract.whatsappcollector.data.local.SyncPreferences
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

class DynamicBaseUrlInterceptor(
    private val syncPreferences: SyncPreferences
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val targetBase = syncPreferences.current().backendBaseUrl.toHttpUrlOrNull()
        if (targetBase == null) {
            return chain.proceed(original)
        }
        val baseSegments = targetBase.pathSegments.filter { it.isNotEmpty() }
        val rebuiltUrl = if (baseSegments.isEmpty()) {
            original.url.newBuilder()
                .scheme(targetBase.scheme)
                .host(targetBase.host)
                .port(targetBase.port)
                .build()
        } else {
            val builder = original.url.newBuilder()
                .scheme(targetBase.scheme)
                .host(targetBase.host)
                .port(targetBase.port)
                .encodedPath("/")
            baseSegments.forEach { builder.addPathSegment(it) }
            original.url.encodedPathSegments.filter { it.isNotEmpty() }.forEach { builder.addEncodedPathSegment(it) }
            builder.build()
        }
        return chain.proceed(original.newBuilder().url(rebuiltUrl).build())
    }
}

class AuthHeaderInterceptor(
    private val syncPreferences: SyncPreferences,
    private val authTokenProvider: AuthTokenProvider
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val token = runBlocking { authTokenProvider.getFreshIdToken(forceRefresh = false) }
        val deviceId = syncPreferences.current().clientDeviceId

        val builder = original.newBuilder()
            .header("X-Device-Id", deviceId)
            .header("X-App-Version", BuildConfig.VERSION_NAME)

        if (!token.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $token")
        }
        return chain.proceed(builder.build())
    }
}

class FirebaseTokenAuthenticator(
    private val authTokenProvider: AuthTokenProvider
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null
        val freshToken = runBlocking { authTokenProvider.getFreshIdToken(forceRefresh = true) } ?: return null
        return response.request.newBuilder()
            .header("Authorization", "Bearer $freshToken")
            .build()
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
