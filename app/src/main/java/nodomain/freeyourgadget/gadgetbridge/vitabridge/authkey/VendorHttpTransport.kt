/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey

import kotlinx.coroutines.suspendCancellableCoroutine
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHttp
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class VendorCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val secure: Boolean = true,
    val hostOnly: Boolean = false,
) {
    fun toSetCookieHeader(): String = buildString {
        append(name).append('=').append(value)
        append("; Path=").append(path.ifBlank { "/" })
        if (!hostOnly && domain.isNotBlank()) {
            append("; Domain=").append(domain)
        }
        if (secure) {
            append("; Secure")
        }
    }

    override fun toString(): String = "VendorCookie(name=$name, domain=$domain, path=$path, value=<redacted>)"
}

data class VendorHttpRequest(
    val url: String,
    val scope: VendorAuthKeySecurity.UrlScope,
    val method: Method = Method.GET,
    val headers: Map<String, String> = emptyMap(),
    val formFields: List<Pair<String, String>>? = null,
    val rawBody: ByteArray? = null,
    val contentType: String? = null,
    val readTimeoutMs: Long? = null,
) {
    enum class Method { GET, POST }

    override fun toString(): String =
        "VendorHttpRequest(method=$method, scope=$scope, headerCount=${headers.size}, formFieldCount=${formFields?.size ?: 0}, rawBodyBytes=${rawBody?.size ?: 0})"
}

class VendorHttpResponse(
    val code: Int,
    val headers: Map<String, List<String>>,
    val bodyBytes: ByteArray,
) {
    val bodyText: String get() = bodyBytes.toString(Charsets.UTF_8)

    fun header(name: String): String? = headers(name).firstOrNull()

    fun headers(name: String): List<String> {
        val result = mutableListOf<String>()
        for ((k, v) in headers) {
            if (k.equals(name, ignoreCase = true)) {
                result.addAll(v)
            }
        }
        return result
    }

    override fun toString(): String = "VendorHttpResponse(code=$code, bodyBytes=${bodyBytes.size})"
}

interface VendorHttpTransport {
    suspend fun execute(request: VendorHttpRequest): VendorHttpResponse
    fun exportCookiesForUrl(url: String): List<VendorCookie>
    fun importCookieHeader(url: String, cookieHeader: String)
    fun setCookie(url: String, name: String, value: String, path: String = "/")
    fun clearCookies()
}

/**
 * Pure in-memory cookie jar that ignores expired/cleanup cookies and exposes explicit export/import
 * hooks for the isolated 2FA WebView handoff.
 */
class InMemoryVendorCookieJar : CookieJar {
    private data class Key(val name: String, val domain: String, val path: String)

    private val lock = Any()
    private val store = linkedMapOf<Key, Cookie>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            for (cookie in cookies) {
                val key = Key(cookie.name, cookie.domain, cookie.path)
                if (isExpiredOrCleanup(cookie, now)) {
                    store.remove(key)
                } else {
                    store[key] = cookie
                }
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val iterator = store.entries.iterator()
            val matched = mutableListOf<Cookie>()
            while (iterator.hasNext()) {
                val cookie = iterator.next().value
                if (cookie.expiresAt <= now) {
                    iterator.remove()
                } else if (cookie.matches(url)) {
                    matched.add(cookie)
                }
            }
            return matched
        }
    }

    fun exportForUrl(url: String): List<VendorCookie> {
        val parsed = url.toHttpUrlOrNull() ?: return emptyList()
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val host = parsed.host.lowercase()
            return store.values.filter { cookie ->
                if (cookie.expiresAt <= now) return@filter false
                val dom = cookie.domain.lowercase()
                host == dom || (!cookie.hostOnly && host.endsWith(".$dom"))
            }.map { cookie ->
                VendorCookie(
                    name = cookie.name,
                    value = cookie.value,
                    domain = cookie.domain,
                    path = cookie.path,
                    secure = cookie.secure,
                    hostOnly = cookie.hostOnly,
                )
            }
        }
    }

    fun importCookieHeader(url: String, cookieHeader: String) {
        val parsed = url.toHttpUrlOrNull() ?: return
        if (cookieHeader.isBlank()) return
        val host = parsed.host.lowercase()
        val pairs = cookieHeader.split(';')
        synchronized(lock) {
            for (rawPair in pairs) {
                val eq = rawPair.indexOf('=')
                if (eq <= 0) continue
                val name = rawPair.substring(0, eq).trim()
                val value = rawPair.substring(eq + 1).trim()
                if (name.isEmpty() || value.isEmpty() || value.equals("EXPIRED", ignoreCase = true)) {
                    continue
                }
                val cookie = Cookie.Builder()
                    .name(name)
                    .value(value)
                    .domain(host)
                    .path("/")
                    .secure()
                    .build()
                // Scrub any earlier entry for the same name/domain across paths (e.g. /identity)
                // so OkHttp never sends duplicate cookies with stale values after 2FA handoff.
                store.keys.removeAll { it.name == cookie.name && it.domain == cookie.domain }
                store[Key(cookie.name, cookie.domain, cookie.path)] = cookie
            }
        }
    }

    fun setCookie(url: String, name: String, value: String, path: String = "/") {
        val parsed = url.toHttpUrlOrNull() ?: return
        if (name.isBlank() || value.isBlank() || value.equals("EXPIRED", ignoreCase = true)) return
        val cookie = Cookie.Builder()
            .name(name)
            .value(value)
            .domain(parsed.host.lowercase())
            .path(path.ifBlank { "/" })
            .secure()
            .build()
        synchronized(lock) {
            store[Key(cookie.name, cookie.domain, cookie.path)] = cookie
        }
    }

    fun clear() {
        synchronized(lock) {
            store.clear()
        }
    }

    companion object {
        internal fun isExpiredOrCleanup(cookie: Cookie, nowMs: Long = System.currentTimeMillis()): Boolean {
            if (cookie.expiresAt <= nowMs) return true
            val v = cookie.value.trim()
            return v.isEmpty() || v.equals("EXPIRED", ignoreCase = true)
        }
    }
}

/**
 * Production [VendorHttpTransport] backed by an isolated OkHttpClient:
 * no disk cache, no automatic redirects, no logging interceptors, and immediate socket cancellation
 * when the calling coroutine is cancelled.
 */
class OkHttpVendorTransport(
    private val cookieJar: InMemoryVendorCookieJar = InMemoryVendorCookieJar(),
) : VendorHttpTransport {

    private val client: OkHttpClient = VitaBridgeHttp.derive(
        connectTimeoutMs = 15_000L,
        readTimeoutMs = 20_000L,
        writeTimeoutMs = 15_000L,
        followRedirects = false,
    ).newBuilder()
        .cache(null)
        .cookieJar(cookieJar)
        .build()

    override suspend fun execute(request: VendorHttpRequest): VendorHttpResponse {
        val validatedUrl = VendorAuthKeySecurity.requireAllowedUrl(request.url, request.scope)
        val okBuilder = Request.Builder().url(validatedUrl)
        for ((k, v) in request.headers) {
            okBuilder.header(k, v)
        }
        when (request.method) {
            VendorHttpRequest.Method.GET -> okBuilder.get()
            VendorHttpRequest.Method.POST -> {
                val body = when {
                    request.rawBody != null -> request.rawBody.toRequestBody(request.contentType?.toMediaTypeOrNull())
                    request.formFields != null -> FormBody.Builder().apply {
                        for ((k, v) in request.formFields) {
                            add(k, v)
                        }
                    }.build()
                    else -> ByteArray(0).toRequestBody(request.contentType?.toMediaTypeOrNull())
                }
                okBuilder.post(body)
            }
        }

        val callClient = if (request.readTimeoutMs != null) {
            client.newBuilder()
                .readTimeout(request.readTimeoutMs, TimeUnit.MILLISECONDS)
                .build()
        } else {
            client
        }
        val call = callClient.newCall(okBuilder.build())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { resp ->
                        val bytes = try {
                            resp.body.bytes()
                        } catch (e: IOException) {
                            if (cont.isActive) {
                                cont.resumeWithException(e)
                            }
                            return
                        }
                        val headerMap = linkedMapOf<String, MutableList<String>>()
                        val respHeaders = resp.headers
                        for (i in 0 until respHeaders.size) {
                            headerMap.getOrPut(respHeaders.name(i)) { mutableListOf() }.add(respHeaders.value(i))
                        }
                        if (cont.isActive) {
                            cont.resume(VendorHttpResponse(resp.code, headerMap, bytes))
                        }
                    }
                }
            })
        }
    }

    override fun exportCookiesForUrl(url: String): List<VendorCookie> = cookieJar.exportForUrl(url)

    override fun importCookieHeader(url: String, cookieHeader: String) = cookieJar.importCookieHeader(url, cookieHeader)

    override fun setCookie(url: String, name: String, value: String, path: String) =
        cookieJar.setCookie(url, name, value, path)

    override fun clearCookies() = cookieJar.clear()
}
