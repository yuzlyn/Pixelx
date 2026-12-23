package com.lostf1sh.pixelplayeross.data.lx

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LxSessionTest {
    private val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
        private val folder = File(baseContext.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
        override fun getNoBackupFilesDir() = folder
    }
    private val repository = LxRepository(context, LxHttp(OkHttpClient()))

    @Test fun initEventWinsOverLaterScriptError() = runBlocking {
        val script = File(context.noBackupFilesDir, "post-init.js")
        script.writeText("""
            /**
             * @name Post-init error
             */
            lx.on(lx.EVENT_NAMES.request, async () => 'https://example.org/song')
            lx.send(lx.EVENT_NAMES.inited, {sources:{
              wy:{type:'music', actions:['musicUrl'], qualitys:['128k']}
            }})
            throw new Error('after init')
        """.trimIndent())
        val source = repository.importSource(Uri.fromFile(script), "")
        repository.select(source.id)
        assertEquals(setOf("wy"), repository.settings.first().platforms.keys)
        val song = LxProtocol.song("wy", JSONObject("""{"source":"wy","songmid":1,"name":"Test"}"""))
        assertEquals("https://example.org/song", repository.resolve(Uri.parse(song.contentUriString)))
        repository.remove(source.id, delete = true)
    }

    @Test fun fileImportSwitchFailureAndPlayback() = runBlocking {
        val script = File(context.noBackupFilesDir, "test.js")
        script.writeText("""
            /**
             * @name Instrumented source
             */
            lx.on(lx.EVENT_NAMES.request, async ({source, action, info}) => {
              if (action !== 'musicUrl' || source !== 'wy') throw new Error('Bad request')
              return 'https://example.org/' + info.musicInfo.songmid + '/' + info.type
            })
            setTimeout(() => lx.send(lx.EVENT_NAMES.inited, {sources:{
              wy:{type:'music', actions:['musicUrl'], qualitys:['128k','320k']}
            }}), 20)
        """.trimIndent())
        val good = repository.importSource(Uri.fromFile(script), "")
        assertNull(repository.settings.first().selected)
        repository.select(good.id)
        repository.prefer("320k")
        script.writeText("/**\n * @name Broken\n */\nthrow new Error('test')")
        val broken = repository.importSource(Uri.fromFile(script), "")
        assertTrue(runCatching { repository.select(broken.id) }.isFailure)
        assertEquals(good.id, repository.settings.first().selected)
        val song = LxProtocol.song("wy", JSONObject("""{"source":"wy","songmid":123,"name":"Test"}"""))
        val uri = Uri.parse(song.contentUriString)
        assertEquals("https://example.org/123/320k", repository.resolve(uri))
        repository.remove(good.id, delete = false)
        assertTrue(runCatching { repository.resolve(uri) }.isFailure)
        repository.select(good.id)
        repository.remove(good.id, delete = true)
        repository.remove(broken.id, delete = true)
        assertTrue(repository.settings.first().sources.isEmpty())
        assertNull(repository.settings.first().selected)
    }

    @Test fun switchesPlatformWithinOneSourceAndKeepsDownloadQuality() = runBlocking {
        val http = mockk<LxHttp>()
        val repo = LxRepository(context, http)
        val script = File(context.noBackupFilesDir, "test.js").apply {
            writeText("""
                /**
                 * @name Fallback fixture
                 */
                lx.on(lx.EVENT_NAMES.request, async ({source, info}) => {
                  if (source === 'wy') throw new Error('offline')
                  return 'https://example.org/' + info.musicInfo.songmid + '/' + info.type
                })
                lx.send(lx.EVENT_NAMES.inited, {sources:{
                  wy:{type:'music', actions:['musicUrl'], qualitys:['128k','320k']},
                  kw:{type:'music', actions:['musicUrl'], qualitys:['128k','320k']}
                }})
            """.trimIndent())
        }
        val source = repo.importSource(Uri.fromFile(script), "")
        val song = LxProtocol.song("wy", JSONObject("""{"source":"wy","songmid":42,"name":"Test","singer":"Artist","interval":"04:00"}"""))
        val uri = Uri.parse(song.contentUriString)
        val response = JSONObject("""{"statusCode":200,"body":{"TOTAL":"3","abslist":[
            {"MUSICRID":"MUSIC_1","ARTIST":"Cover","SONGNAME":"Test","DURATION":240,"N_MINFO":"level:hd,bitrate:320,format:mp3,size:5"},
            {"MUSICRID":"MUSIC_2","ARTIST":"Artist","SONGNAME":"Test","DURATION":250,"N_MINFO":"level:hd,bitrate:320,format:mp3,size:5"},
            {"MUSICRID":"MUSIC_3","ARTIST":"Artist","SONGNAME":"Test","DURATION":241,"N_MINFO":"level:hd,bitrate:320,format:mp3,size:5"}
        ]}}""")
        coEvery { http.fetch(any()) } returns response
        try {
            repo.select(source.id)
            repo.prefer("320k")
            assertTrue(repo.settings.first().autoSwitch)
            assertEquals("https://example.org/3/320k", repo.resolve(uri))
            assertEquals("https://example.org/3/320k", repo.resolve(uri, forDownload = true))
            repo.prefer("128k")
            assertTrue(runCatching { repo.resolve(uri, forDownload = true) }.isFailure)
            repo.setAutoSwitch(false)
            assertTrue(runCatching { repo.resolve(uri) }.isFailure)
            coVerify(exactly = 3) { http.fetch(any()) }
        } finally {
            repo.remove(source.id, delete = true)
        }
    }
}
