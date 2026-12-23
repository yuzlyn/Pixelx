package com.lostf1sh.pixelplayeross.data.lx

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.model.Song
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.buffer
import okio.source
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

internal data class LxSettings(
    val sources: List<LxSource> = emptyList(),
    val selected: String? = null,
    val platforms: LxPlatforms = emptyMap(),
    val quality: String = "128k",
    val autoSwitch: Boolean = true,
)

internal class LxQualityUnavailable(message: String) : IOException(message)

internal data class CatalogPage(val songs: List<Song>, val pages: Int)
internal data class LxUpdate(val sourceId: String, val log: String, val url: String?)

@Singleton
class LxRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val http: LxHttp,
) {
    private val store = PreferenceDataStoreFactory.create {
        File(context.noBackupFilesDir, "lx.preferences_pb")
    }
    private val selected = stringPreferencesKey("selected")
    private val capabilities = stringPreferencesKey("capabilities")
    private val quality = stringPreferencesKey("quality")
    private val autoSwitch = booleanPreferencesKey("auto_switch_platform")
    private val mutex = Mutex()
    private data class Active(val id: String, val session: LxSession, val platforms: LxPlatforms)
    private var active: Active? = null
    internal val update = MutableStateFlow<LxUpdate?>(null)

    internal val settings = store.data.map { prefs ->
        val sources = prefs.asMap().mapNotNull { (key, value) ->
            if (key.name.startsWith("user_api_")) LxSource.parse(key.name, value as String) else null
        }
        val platforms = prefs[capabilities]?.let { LxProtocol.platforms(JSONObject(it)) }.orEmpty()
        LxSettings(sources, prefs[selected], platforms, prefs[quality] ?: "128k", prefs[autoSwitch] ?: true)
    }.flowOn(Dispatchers.Default)

    internal suspend fun importSource(file: Uri?, url: String) = withContext(Dispatchers.IO) {
        val script = if (file == null) http.download(url) else {
            context.contentResolver.openInputStream(file)?.source()?.buffer()?.use {
                it.readBounded().decodeToString()
            } ?: throw IOException()
        }
        val id = "user_api_${UUID.randomUUID()}"
        val source = LxSource.parse(id, script)
        store.edit { prefs ->
            require(script !in prefs.asMap().values)
            prefs[stringPreferencesKey(id)] = script
        }
        source
    }

    // Only commit the selection after the new script has initialized. Keep a working source on errors.
    private suspend fun activate(id: String, prefs: Preferences): Active {
        val script = requireNotNull(prefs[stringPreferencesKey(id)])
        val candidate = LxSession(context, http) { message ->
            update.value = LxUpdate(id, message.optString("log"), message.optString("updateUrl")
                .takeIf { it.startsWith("https://") || it.startsWith("http://") })
        }
        try {
            val init = candidate.start(LxSource.parse(id, script), script)
            val platforms = LxProtocol.platforms(init)
            require(platforms.isNotEmpty())
            store.edit {
                it[selected] = id
                it[capabilities] = init.toString()
            }
            active?.session?.close()
            return Active(id, candidate, platforms).also { active = it }
        } finally {
            if (active?.session !== candidate) candidate.close()
        }
    }

    internal suspend fun select(id: String) = withContext(Dispatchers.IO) {
        mutex.withLock { activate(id, store.data.first()) }
        Unit
    }

    internal suspend fun remove(id: String, delete: Boolean) = mutex.withLock {
        store.edit { prefs ->
            if (prefs[selected] == id) {
                prefs.remove(selected)
                prefs.remove(capabilities)
            }
            if (delete) prefs.remove(stringPreferencesKey(id))
        }
        if (active?.id == id) {
            active?.session?.close()
            active = null
        }
        if (update.value?.sourceId == id) update.value = null
    }

    internal suspend fun prefer(type: String) {
        store.edit { it[quality] = type }
    }

    internal suspend fun setAutoSwitch(enabled: Boolean) {
        store.edit { it[autoSwitch] = enabled }
    }

    suspend fun resolve(uri: Uri, forDownload: Boolean = false): String = withContext(Dispatchers.IO) {
        val platform = requireNotNull(uri.host)
        val original = LxProtocol.decode(platform, requireNotNull(uri.lastPathSegment))
        val (runtime, prefs) = mutex.withLock {
            val prefs = store.data.first()
            val id = prefs[selected] ?: throw IOException("LX disabled")
            (active?.takeIf { it.id == id } ?: activate(id, prefs)) to prefs
        }
        val choices = runtime.platforms.values.flatten()
        val preferred = (prefs[quality] ?: "128k").takeIf { it in choices } ?: choices.first()
        suspend fun request(song: JSONObject): String {
            val code = song.getString("source")
            val qualities = runtime.platforms[code] ?: throw IOException("Unsupported LX platform")
            val info = LxProtocol.musicRequest(song, qualities, preferred)
            val available = song.optJSONObject("_types")
            if (forDownload && (preferred !in qualities ||
                    (available != null && available.length() > 0 && !available.has(preferred)))) {
                throw LxQualityUnavailable(context.getString(R.string.lx_quality_unavailable, preferred))
            }
            val result = runtime.session.request(code, "musicUrl", info)
            return result.getJSONObject("data").getString("url").toHttpUrl().toString()
        }

        try {
            request(original)
        } catch (error: IOException) {
            val alternatives = runtime.platforms.filter { (code, types) ->
                code != platform && (!forDownload || preferred in types)
            }.keys
            if (prefs[autoSwitch] == false || alternatives.isEmpty() || original.optString("singer").isBlank() ||
                original.optString("name").isBlank() || error.message?.contains("429") == true) throw error

            // Keep the selected script and queue identity. Only the platform of this request changes.
            withTimeoutOrNull(15_000L) {
                val adapters = alternatives.joinToString(",") { "(() => {\n${adapter(it)}\nreturn catalog\n})()" }
                val matches = runCatalog(platform, "const catalogs = [$adapters]\n${adapter("match")}", original)
                    .getJSONArray("list")
                for (index in 0 until matches.length()) {
                    val match = matches.getJSONObject(index)
                    if (match.optString("source") !in alternatives) continue
                    try {
                        return@withTimeoutOrNull request(match)
                    } catch (failure: IOException) {
                        if (failure.message?.contains("429") == true) throw failure
                    }
                }
                null
            } ?: throw error
        }
    }

    private fun adapter(name: String) =
        context.assets.open("script/catalog/$name.js").bufferedReader().use { it.readText() }

    private suspend fun runCatalog(code: String, body: String, info: JSONObject): JSONObject {
        val script = "(() => {\n${adapter("common")}\n$body\n})()"
        return LxSession(context, http).use { catalog ->
            catalog.start(LxSource("catalog", code, "", "", "", ""), script)
            catalog.request(code, "catalogSearch", info)
        }
    }

    // Never run imported scripts during catalog search or expose the query to them.
    internal suspend fun search(code: String, query: String, page: Int) = withContext(Dispatchers.IO) {
        require(code in LxProtocol.catalogs && code in settings.first().platforms)
        val result = runCatalog(code, "${adapter(code)}\n${adapter("start")}",
            JSONObject().put("query", query).put("page", page))
        val list = result.getJSONArray("list")
        val songs = List(list.length()) { LxProtocol.song(code, list.getJSONObject(it)) }
        CatalogPage(songs.distinctBy(Song::id), result.optInt("allPage", 1).coerceAtLeast(1))
    }
}
