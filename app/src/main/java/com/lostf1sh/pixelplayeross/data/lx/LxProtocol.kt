package com.lostf1sh.pixelplayeross.data.lx

import com.lostf1sh.pixelplayeross.data.model.Song
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.Base64

/** Header fields and display limits from LX-N Music's src/utils/data.ts. */
internal data class LxSource(
    val id: String,
    val name: String,
    val description: String,
    val version: String,
    val author: String,
    val homepage: String,
) {
    companion object {
        private val field = Regex("""^\s*\*\s*@(\w+)\s+(.+)$""")

        fun parse(id: String, script: String): LxSource {
            val header = script.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            val end = header.indexOf("*/")
            require(header.startsWith("/*") && end > 2 && header.substring(end + 2).isNotBlank())
            val values = header.take(end).lineSequence().mapNotNull { line ->
                field.matchEntire(line)?.destructured?.let { (key, value) -> key to value.trim() }
            }.toMap()
            fun text(key: String, max: Int) = values[key].orEmpty().let {
                if (it.length <= max) it else it.take(max) + "..."
            }
            return LxSource(id, text("name", 24).ifBlank { id.take(17) }, text("description", 36),
                text("version", 36), text("author", 56), text("homepage", 1024))
        }
    }
}

internal typealias LxPlatforms = Map<String, List<String>>

internal object LxProtocol {
    const val SCHEME = "lx"
    val catalogs = listOf("wy", "kw", "kg", "tx", "mg")

    fun platforms(init: JSONObject): LxPlatforms {
        require(init.optBoolean("status")) { init.optString("errorMessage") }
        val sources = init.getJSONObject("info").getJSONObject("sources")
        return buildMap {
            for (code in catalogs) {
                val item = sources.optJSONObject(code) ?: continue
                val actions = item.getJSONArray("actions")
                if ((0 until actions.length()).none { actions.getString(it) == "musicUrl" }) continue
                val qualities = item.getJSONArray("qualitys")
                if (qualities.length() > 0) put(code, List(qualities.length()) { qualities.getString(it) })
            }
        }
    }

    // Keep the LX song metadata, never a short-lived stream URL, in Media3 queue snapshots.
    fun song(source: String, info: JSONObject): Song {
        require(source in catalogs && info.getString("source") == source)
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(info.toString().toByteArray())
        val duration = info.optString("interval").split(':').fold(0L) { total, unit ->
            total * 60 + (unit.toLongOrNull() ?: 0L)
        }
        return Song.emptySong().copy(
            id = songId(source, info),
            title = info.getString("name"), artist = info.optString("singer", ""),
            album = info.optString("albumName", ""), duration = duration * 1_000,
            albumArtUriString = info.optString("img").toHttpUrlOrNull()?.toString(),
            contentUriString = "$SCHEME://$source/$payload", mimeType = null,
            bitrate = null, sampleRate = null,
        )
    }

    private fun songId(source: String, info: JSONObject): String =
        "lx_${source}_${info.get("songmid")}_${info.optString("hash", "")}"

    private fun decode(source: String, payload: String): JSONObject {
        val info = JSONObject(String(Base64.getUrlDecoder().decode(payload), Charsets.UTF_8))
        require(source in catalogs && info.getString("source") == source)
        return info
    }

    // Artwork and other search metadata may change between searches for the same track.
    fun offlineKey(uri: String): String {
        val source = uri.removePrefix("$SCHEME://").substringBefore('/')
        return songId(source, decode(source, uri.substringAfterLast('/')))
    }

    fun musicRequest(source: String, payload: String, qualities: List<String>, preferred: String): JSONObject {
        val info = decode(source, payload)
        val available = info.optJSONObject("_types")
        val matches = qualities.filter { available?.has(it) == true }.ifEmpty { qualities }
        val quality = preferred.takeIf { it in matches } ?: matches.first()
        return JSONObject().put("type", quality).put("musicInfo", info)
    }
}
