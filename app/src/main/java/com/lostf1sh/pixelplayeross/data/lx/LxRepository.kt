package com.lostf1sh.pixelplayeross.data.lx

import android.content.Context
import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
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
)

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
    private val mutex = Mutex()
    private data class Active(val id: String, val session: LxSession, val platforms: LxPlatforms)
    private var active: Active? = null
    internal val update = MutableStateFlow<LxUpdate?>(null)

    internal val settings = store.data.map { prefs ->
        val sources = prefs.asMap().mapNotNull { (key, value) ->
            if (key.name.startsWith("user_api_")) LxSource.parse(key.name, value as String) else null
        }
        val platforms = prefs[capabilities]?.let { LxProtocol.platforms(JSONObject(it)) }.orEmpty()
        LxSettings(sources, prefs[selected], platforms, prefs[quality] ?: "128k")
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

    suspend fun resolve(uri: Uri): String = withContext(Dispatchers.IO) {
        val platform = requireNotNull(uri.host)
        val (runtime, preferred) = mutex.withLock {
            val prefs = store.data.first()
            val id = prefs[selected] ?: throw IOException("LX disabled")
            (active?.takeIf { it.id == id } ?: activate(id, prefs)) to (prefs[quality] ?: "128k")
        }
        val qualities = runtime.platforms[platform] ?: throw IOException("Unsupported LX platform")
        val info = LxProtocol.musicRequest(platform, requireNotNull(uri.lastPathSegment), qualities, preferred)
        val result = runtime.session.request(platform, "musicUrl", info)
        result.getJSONObject("data").getString("url").toHttpUrl().toString()
    }

    // Never run imported scripts during catalog search or expose the query to them.
    internal suspend fun search(code: String, query: String, page: Int) = withContext(Dispatchers.IO) {
        require(code in LxProtocol.catalogs && code in settings.first().platforms)
        val script = listOf("common", code, "start").joinToString("\n", "(() => {\n", "\n})()") {
            context.assets.open("script/catalog/$it.js").bufferedReader().use { reader -> reader.readText() }
        }
        LxSession(context, http).use { catalog ->
            catalog.start(LxSource("catalog", code, "", "", "", ""), script)
            val result = catalog.request(code, "catalogSearch", JSONObject().put("query", query).put("page", page))
            val list = result.getJSONArray("list")
            val songs = List(list.length()) { LxProtocol.song(code, list.getJSONObject(it)) }
            CatalogPage(songs.distinctBy(Song::id), result.optInt("allPage", 1).coerceAtLeast(1))
        }
    }
}
