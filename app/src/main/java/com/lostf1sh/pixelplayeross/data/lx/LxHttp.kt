package com.lostf1sh.pixelplayeross.data.lx

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.coroutines.executeAsync
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

internal const val MAX_BYTES = 2L * 1024 * 1024

internal fun BufferedSource.readBounded(): ByteArray {
    if (request(MAX_BYTES + 1)) throw IOException("2 MiB limit")
    return readByteArray()
}

/** LX-N's fetchData contract. Scripts have no access to account headers, cookies or HTTP logs. */
@Singleton
class LxHttp @Inject constructor(base: OkHttpClient) {
    private val client = base.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
        cookieJar(okhttp3.CookieJar.NO_COOKIES)
        callTimeout(20, TimeUnit.SECONDS)
    }.build()

    internal suspend fun download(url: String): String {
        val request = Request.Builder().url(url.trim()).build()
        return client.newCall(request).executeAsync().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            response.body.source().readBounded().decodeToString()
        }
    }

    internal fun request(url: String, options: JSONObject): Request {
        val method = options.optString("method", "get").uppercase()
        val headers = options.optJSONObject("headers") ?: JSONObject()
        val form = options.optJSONObject("form")
        val parts = options.optJSONObject("formData")
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        for (key in headers.keys()) builder.header(key, headers.getString(key))
        val body = when {
            method == "GET" || method == "HEAD" -> null
            form != null -> FormBody.Builder().apply {
                for (key in form.keys()) add(key, form.getString(key))
            }.build()
            parts != null -> MultipartBody.Builder().setType(MultipartBody.FORM).apply {
                for (key in parts.keys()) addFormDataPart(key, parts.getString(key))
            }.build()
            else -> {
                val mime = headers.keys().asSequence().firstOrNull { it.equals("Content-Type", true) }
                    ?.let(headers::getString) ?: "application/json"
                options.optString("body", "").toRequestBody(mime.toMediaTypeOrNull())
            }
        }
        return builder.method(method, body).build()
    }

    internal suspend fun fetch(data: JSONObject): JSONObject {
        val options = data.getJSONObject("options")
        val call = client.newCall(request(data.getString("url"), options))
        call.timeout().timeout(options.optLong("timeout", 13_000L).coerceIn(1L, 60_000L), TimeUnit.MILLISECONDS)
        return call.executeAsync().use { response ->
            val bytes = response.body.source().readBounded()
            val body = if (options.optBoolean("binary")) {
                val array = JSONArray()
                for (byte in bytes) array.put(byte.toInt() and 255)
                JSONObject().put("type", "Buffer").put("data", array)
            } else {
                val text = bytes.toString(response.body.contentType()?.charset() ?: Charsets.UTF_8)
                runCatching { JSONTokener(text).nextValue() }.getOrNull()
                    ?.takeIf { it is JSONObject || it is JSONArray } ?: text
            }
            val headers = JSONObject()
            for (name in response.headers.names()) headers.put(name.lowercase(), response.header(name))
            JSONObject().put("statusCode", response.code).put("statusMessage", response.message)
                .put("ok", response.isSuccessful).put("url", response.request.url.toString())
                .put("headers", headers).put("body", body)
        }
    }
}
