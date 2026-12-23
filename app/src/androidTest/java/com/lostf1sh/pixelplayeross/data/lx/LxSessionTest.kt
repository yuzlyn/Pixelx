package com.lostf1sh.pixelplayeross.data.lx

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
}
