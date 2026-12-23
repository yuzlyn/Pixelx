package com.lostf1sh.pixelplayeross.data.offline

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.lx.LxHttp
import com.lostf1sh.pixelplayeross.data.media.AudioMetadataReader
import com.lostf1sh.pixelplayeross.data.media.CoverArtUpdate
import com.lostf1sh.pixelplayeross.data.media.SongMetadataEditor
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LxDownloadMetadataTest {
    @Test fun embedsMissingTagsAndKeepsExistingCoverAndLyrics() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val http = mockk<LxHttp>()
        val line = "[00:01.00]Test line"
        coEvery { http.fetch(any()) } returns JSONObject().put("body", JSONObject().put("lrc", JSONObject().put("lyric", line)))
        val editor = SongMetadataEditor(context, mockk(), mockk())
        val metadata = LxDownloadMetadata(context, http, mockk(), editor)
        val bytes = ByteArrayOutputStream().use { out ->
            Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.toByteArray()
        }
        // Three seconds of generated stereo silence in each container.
        for (ext in listOf("flac", "mp3")) {
            val file = File.createTempFile("lx-metadata", ".$ext", context.cacheDir)
            try {
                InstrumentationRegistry.getInstrumentation().context.assets.open("blank.$ext").use { input ->
                    file.outputStream().use { input.copyTo(it) }
                }
                val info = JSONObject("""{"source":"wy","songmid":42,"name":"測試","singer":"Artist","albumName":"Album","year":2020,"trackNumber":2}""")
                assertThat(editor.fillDownloadTags(file, ext, emptyMap(), CoverArtUpdate(bytes), false)).isTrue()
                assertThat(metadata.fill(file, ext, info, false)).isTrue()
                val tags = checkNotNull(AudioMetadataReader.read(file))
                assertThat(tags.title).isEqualTo("測試")
                assertThat(tags.artist).isEqualTo("Artist")
                assertThat(tags.album).isEqualTo("Album")
                assertThat(tags.year).isEqualTo(2020)
                assertThat(tags.trackNumber).isEqualTo(2)
                assertThat(tags.artwork?.bytes).isEqualTo(bytes)
                assertThat(tags.lyrics).isEqualTo(line)
                assertThat(metadata.fill(file, ext, info.put("name", "Different"), false)).isFalse()
                assertThat(AudioMetadataReader.read(file)?.title).isEqualTo("測試")
            } finally {
                file.delete()
            }
        }
        coVerify(exactly = 2) { http.fetch(any()) }
    }
}
