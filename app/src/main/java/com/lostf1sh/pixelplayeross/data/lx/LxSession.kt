package com.lostf1sh.pixelplayeross.data.lx

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import com.lxnetease.music.mobile.userApi.HandlerWhat
import com.lxnetease.music.mobile.userApi.QuickJS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import org.json.JSONTokener
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** One LX environment per enabled script. QuickJS calls and timers must share one Looper. */
internal class LxSession(
    private val context: Context,
    private val http: LxHttp,
    private val onUpdate: (JSONObject) -> Unit = {},
) : Closeable {
    private val thread = HandlerThread("LX QuickJS").apply { start() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val closed = AtomicBoolean()
    private val initialized = CompletableDeferred<JSONObject>()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val jobs = ConcurrentHashMap<String, Job>()
    private var engine: QuickJS? = null
    private val handler = Handler(thread.looper) { msg ->
        if (!closed.get()) try {
            when (msg.what) {
                HandlerWhat.INIT_FAILED -> fail(IOException(msg.obj.toString()))
                HandlerWhat.ACTION -> {
                    val args = msg.obj as Array<*>
                    receive(args[0] as String, args[1] as String)
                }
            }
        } catch (e: Exception) {
            fail(e)
        }
        true
    }

    suspend fun start(info: LxSource, script: String): JSONObject {
        handler.post {
            try {
                val js = QuickJS(context, handler)
                engine = js
                val error = js.loadScript(Bundle().apply {
                    putString("id", info.id)
                    putString("name", info.name)
                    putString("version", info.version)
                    putString("description", info.description)
                    putString("author", info.author)
                    putString("homepage", info.homepage)
                    putString("script", script)
                })
                if (!error.isNullOrEmpty()) fail(IOException(error))
            } catch (e: Exception) {
                fail(e)
            } catch (e: LinkageError) {
                fail(IOException("QuickJS", e))
            }
        }
        return withTimeoutOrNull(20_000) { initialized.await() } ?: throw IOException("LX init timeout")
    }

    suspend fun request(source: String, action: String, info: JSONObject): JSONObject {
        val key = UUID.randomUUID().toString()
        val result = CompletableDeferred<JSONObject>()
        pending[key] = result
        try {
            check(!closed.get())
            val data = JSONObject().put("source", source).put("action", action).put("info", info)
            send("request", JSONObject().put("requestKey", key).put("data", data))
            return withTimeoutOrNull(20_000) { result.await() } ?: throw IOException("LX request timeout")
        } finally {
            pending.remove(key)
        }
    }

    private fun send(action: String, data: JSONObject) {
        handler.post { if (!closed.get()) engine?.callJS(action, data.toString()) }
    }

    private fun receive(action: String, payload: String) {
        if (action == "cancelRequest") {
            jobs.remove(JSONTokener(payload).nextValue().toString())?.cancel()
            return
        }
        val data = JSONObject(payload)
        when (action) {
            "init" -> initialized.complete(data)
            "showUpdateAlert" -> onUpdate(data)
            "response" -> {
                val result = pending.remove(data.getString("requestKey")) ?: return
                if (data.optBoolean("status")) result.complete(data.getJSONObject("result"))
                else result.completeExceptionally(IOException(data.optString("errorMessage", "LX")))
            }
            "request" -> {
                val key = data.getString("requestKey")
                val reply = JSONObject().put("requestKey", key)
                if (jobs.size >= 16) {
                    send("response", reply.put("error", "Too many requests"))
                    return
                }
                val job = scope.launch {
                    try {
                        reply.put("response", http.fetch(data))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reply.put("error", e.message ?: "Network error")
                    }
                    send("response", reply)
                }
                jobs[key] = job
                job.invokeOnCompletion { jobs.remove(key, job) }
            }
        }
    }

    private fun fail(error: Exception) {
        initialized.completeExceptionally(error)
        pending.values.forEach { it.completeExceptionally(error) }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.cancel()
        fail(IOException("LX session closed"))
        handler.post {
            try { engine?.destroy() } finally { thread.quit() }
        }
    }
}
