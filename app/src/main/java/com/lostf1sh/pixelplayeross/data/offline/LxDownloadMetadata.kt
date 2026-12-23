package com.lostf1sh.pixelplayeross.data.offline

import android.content.Context
import android.net.Uri
import android.util.Base64
import com.lostf1sh.pixelplayeross.data.lx.LxHttp
import com.lostf1sh.pixelplayeross.data.lx.LxProtocol
import com.lostf1sh.pixelplayeross.data.media.AudioMetadataReader
import com.lostf1sh.pixelplayeross.data.media.CoverArtUpdate
import com.lostf1sh.pixelplayeross.data.media.SongMetadataEditor
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.repository.LyricsRepository
import com.lostf1sh.pixelplayeross.data.service.loadArtworkBytesViaCoil
import com.lostf1sh.pixelplayeross.data.stream.CloudStreamSecurity
import com.lostf1sh.pixelplayeross.utils.LyricsUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jaudiotagger.tag.FieldKey
import org.json.JSONObject
import timber.log.Timber

class LxDownloadMetadata @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: LxHttp,
    private val lyrics: LyricsRepository,
    private val editor: SongMetadataEditor,
) {
    // Fetch optional data independently. A failed lookup must never discard a completed download.
    internal suspend fun fill(file: File, extension: String, info: JSONObject, published: Boolean): Boolean =
        optional {
            val modified = file.lastModified()
            val current = AudioMetadataReader.read(file) ?: return@optional false
            val song = LxProtocol.song(info.getString("source"), info)
            val fields = mutableMapOf<FieldKey, String>()
            fun missing(key: FieldKey, existing: String?, value: String) {
                if (existing.isNullOrBlank() && value.isNotBlank() && value != "null") {
                    fields[key] = value.trim().take(500)
                }
            }
            missing(FieldKey.TITLE, current.title, song.title)
            missing(FieldKey.ARTIST, current.artist, song.artist)
            missing(FieldKey.ALBUM, current.album, song.album)
            missing(FieldKey.ALBUM_ARTIST, current.albumArtist, info.optString("albumArtist", ""))
            if (current.trackNumber == null && info.optInt("trackNumber") > 0) {
                fields[FieldKey.TRACK] = info.getInt("trackNumber").toString()
            }
            if (current.year == null && info.optInt("year") in 1000..9999) {
                fields[FieldKey.YEAR] = info.getInt("year").toString()
            }
            coroutineScope {
                val cover = async {
                    if (current.artwork != null) return@async null
                    val url = song.albumArtUriString?.toHttpUrlOrNull() ?: return@async null
                    if (CloudStreamSecurity.isLocalServerHost(url.host) || url.username.isNotEmpty() || url.password.isNotEmpty()) return@async null
                    optional { withTimeoutOrNull(6000) { loadArtworkBytesViaCoil(context, Uri.parse(url.toString())) } }
                        ?.let { CoverArtUpdate(bytes = it) }
                }
                if (current.lyrics.isNullOrBlank() && song.artist.isNotBlank()) {
                    val content = optional { withTimeoutOrNull(4000) { catalogLyrics(info) } }
                        ?: optional { withTimeoutOrNull(4000) { matchingLyrics(song) } }
                    if (content != null && content.length in 1..50_000) fields[FieldKey.LYRICS] = content
                }
                val picture = cover.await()
                if (fields.isEmpty() && picture == null) return@coroutineScope false
                if (file.lastModified() != modified) return@coroutineScope false
                editor.fillDownloadTags(file, extension, fields, picture, published)
            }
        } ?: false

    // searchRemote respects the existing LRCLIB opt-in. Never bind a different recording by title alone.
    private suspend fun matchingLyrics(song: Song): String? = lyrics.searchRemote(song).getOrNull()?.second
        ?.firstOrNull {
            it.record.name.trim().equals(song.title.trim(), true) &&
                it.record.artistName.trim().equals(song.artist.trim(), true) &&
                (song.duration == 0L || abs(it.record.duration - song.duration / 1000.0) < 5)
        }?.rawLyrics

    // Adapted from LX-N Music musicSdk lyric adapters. Use only plain LRC responses.
    private suspend fun catalogLyrics(info: JSONObject): String? {
        suspend fun get(url: String, referer: String): JSONObject {
            val options = JSONObject().put("headers", JSONObject().put("Referer", referer))
            return http.fetch(JSONObject().put("url", url).put("options", options)).getJSONObject("body")
        }
        val id = Uri.encode(info.getString("songmid"))
        val text = when (info.getString("source")) {
            "wy" -> get("https://music.163.com/api/song/lyric?id=$id&lv=-1&tv=-1", "https://music.163.com/")
                .optJSONObject("lrc")?.optString("lyric")
            "kw" -> {
                val lines = get("https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=$id", "https://m.kuwo.cn/")
                    .getJSONObject("data").getJSONArray("lrclist")
                (0 until lines.length()).joinToString("\n") { index ->
                    val line = lines.getJSONObject(index)
                    val time = LyricsUtils.formatLrcTimestamp((line.getDouble("time") * 1000).toInt())
                    "[$time]${line.getString("lineLyric")}"
                }
            }
            "tx" -> get("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$id&format=json&nobase64=1", "https://y.qq.com/")
                .optString("lyric")
            "mg" -> get("https://music.migu.cn/v3/api/music/audioPlayer/getLyric?copyrightId=${Uri.encode(info.getString("copyrightId"))}", "https://music.migu.cn/")
                .optString("lyric")
            "kg" -> {
                val root = "https://lyrics.kugou.com/"
                val hash = Uri.encode(info.getString("hash"))
                val match = get("${root}search?ver=1&man=yes&client=pc&hash=$hash&lrctxt=1", root)
                    .getJSONArray("candidates").optJSONObject(0) ?: return null
                val key = Uri.encode(match.getString("accesskey"))
                val body = get("${root}download?ver=1&client=pc&id=${match.getLong("id")}&accesskey=$key&fmt=lrc&charset=utf8", root)
                if (body.optString("fmt") != "lrc") return null
                Base64.decode(body.getString("content"), Base64.DEFAULT).decodeToString()
            }
            else -> null
        }
        return text?.trim()?.takeIf { it.length in 1..50_000 && !LyricsUtils.parseLyrics(it).synced.isNullOrEmpty() }
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Timber.d(failure, "LX metadata unavailable")
        null
    }
}
