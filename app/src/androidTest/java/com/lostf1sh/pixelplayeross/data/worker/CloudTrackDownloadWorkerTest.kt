package com.lostf1sh.pixelplayeross.data.worker

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.data.database.OfflineTrackDao
import com.lostf1sh.pixelplayeross.data.database.OfflineTrackEntity
import com.lostf1sh.pixelplayeross.data.database.PixelPlayerDatabase
import com.lostf1sh.pixelplayeross.data.jellyfin.JellyfinRepository
import com.lostf1sh.pixelplayeross.data.lx.LxHttp
import com.lostf1sh.pixelplayeross.data.lx.LxProtocol
import com.lostf1sh.pixelplayeross.data.lx.LxRepository
import com.lostf1sh.pixelplayeross.data.navidrome.NavidromeRepository
import com.lostf1sh.pixelplayeross.data.offline.CloudDownloadExports
import com.lostf1sh.pixelplayeross.data.offline.LxLocalDownloads
import com.lostf1sh.pixelplayeross.data.offline.CloudExportResult
import com.lostf1sh.pixelplayeross.data.offline.CloudOfflineRepository
import com.lostf1sh.pixelplayeross.data.offline.OfflineDownloadStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.every
import kotlinx.coroutines.flow.flowOf
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CloudTrackDownloadWorkerTest {
    @Test
    fun restartResumesExportFromCompletedPrivateFileWithoutDownloadingAgain() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File.createTempFile("completed-track", ".mp3", context.cacheDir)
        try {
            file.writeText("offline audio fixture")
            val entity = OfflineTrackEntity(
                downloadId = "download",
                attemptId = UUID.randomUUID().toString(),
                songId = "1",
                sourceUri = "navidrome://track",
                provider = "navidrome",
                title = "Export test track",
                mimeType = "audio/wav",
                localPath = file.absolutePath,
                state = OfflineDownloadStatus.COMPLETE.storageValue,
                createdAt = 0L,
                updatedAt = 0L
            )
            val dao = mockk<OfflineTrackDao>()
            val navidrome = mockk<NavidromeRepository>()
            val jellyfin = mockk<JellyfinRepository>()
            val exports = mockk<CloudDownloadExports>()
            coEvery { dao.getByDownloadId(entity.downloadId) } returns entity
            coEvery { dao.isCurrentAttempt(entity.downloadId, entity.attemptId) } returns true
            coEvery { exports.exportDownloadedTrack(file, entity.title, entity.attemptId, true) } throws
                CancellationException("worker stopped") andThen CloudExportResult.EXPORTED

            fun worker() = buildWorker(context, entity, dao, navidrome, jellyfin, exports, mockk(), OkHttpClient())

            assertThat(runCatching { worker().doWork() }.exceptionOrNull())
                .isInstanceOf(CancellationException::class.java)
            assertThat(worker().doWork()).isEqualTo(ListenableWorker.Result.success())
            assertThat(file.readText()).isEqualTo("offline audio fixture")
            coVerify(exactly = 2) { exports.exportDownloadedTrack(file, entity.title, entity.attemptId, true) }
            verify(exactly = 0) {
                navidrome.getStreamUrl(any(), any())
                jellyfin.getStreamUrl(any(), any())
            }
        } finally {
            file.delete()
        }
        Unit
    }

    @Test
    fun lxDownloadsPreferredQualityAndFindsTheCopyAfterSourceIsDisabled() = runBlocking {
        val context = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            private val folder = File(baseContext.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
            override fun getNoBackupFilesDir() = folder
        }
        val db = Room.inMemoryDatabaseBuilder(context, PixelPlayerDatabase::class.java)
            .addCallback(PixelPlayerDatabase.createRuntimeArtifactsCallback()).build()
        val dao = db.offlineTrackDao()
        val offline = CloudOfflineRepository(context, dao, mockk())
        val script = File(context.noBackupFilesDir, "test.js").apply {
            writeText("""
                /**
                 * @name Download fixture
                 */
                lx.on(lx.EVENT_NAMES.request, async ({info}) => 'https://example.org/' + info.type)
                lx.send(lx.EVENT_NAMES.inited, {sources:{
                  wy:{type:'music', actions:['musicUrl'], qualitys:['128k','320k']}
                }})
            """.trimIndent())
        }
        val lx = LxRepository(context, LxHttp(OkHttpClient()))
        val source = lx.importSource(Uri.fromFile(script), "")
        val info = JSONObject("""{"source":"wy","songmid":42,"name":"Download test"}""")
            .put("albumName", "A".repeat(12000))
        val song = LxProtocol.song("wy", info)
        val entity = OfflineTrackEntity(
            downloadId = CloudOfflineRepository.downloadId(song.contentUriString),
            attemptId = UUID.randomUUID().toString(), songId = song.id, sourceUri = song.contentUriString,
            provider = "lx", title = song.title, mimeType = null, localPath = null,
            state = OfflineDownloadStatus.QUEUED.storageValue, createdAt = 0L, updatedAt = 0L
        )
        // A twelve-second PCM WAV is long enough for Pixelx's normal music filter.
        val dataSize = 12 * 8000 * 2
        val audio = okio.Buffer().writeUtf8("RIFF").writeIntLe(dataSize + 36).writeUtf8("WAVEfmt ")
            .writeIntLe(16).writeShortLe(1).writeShortLe(1).writeIntLe(8000).writeIntLe(16000)
            .writeShortLe(2).writeShortLe(16).writeUtf8("data").writeIntLe(dataSize)
            .write(ByteArray(dataSize)).readByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            check(chain.request().url.toString() == "https://example.org/320k")
            check(chain.request().header("Authorization") == null)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").header("Content-Type", "audio/wav")
                .body(audio.toResponseBody()).build()
        }.build()
        val exports = mockk<CloudDownloadExports>()
        every { exports.musicFolder } returns flowOf(null)
        coEvery { exports.exportDownloadedTrack(any(), any(), any(), false) } returns CloudExportResult.DISABLED
        try {
            dao.upsert(entity)
            lx.select(source.id)
            lx.prefer("320k")
            val worker = buildWorker(context, entity, dao, mockk(), mockk(), exports, lx, client)
            assertThat(worker.doWork()).isEqualTo(ListenableWorker.Result.success())
            lx.remove(source.id, delete = false)
            val refreshed = LxProtocol.song("wy", info.put("img", "https://example.org/new.jpg"))
            assertThat(offline.observe(refreshed).first()?.status).isEqualTo(OfflineDownloadStatus.COMPLETE)
            val copy = checkNotNull(offline.resolveLocalUri(refreshed.contentUriString))
            val published = File(checkNotNull(copy.path))
            assertThat(published.parent).endsWith("/Music/Pixelx")
            assertThat(published.readBytes()).isEqualTo(audio)
            context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.IS_PENDING),
                "${MediaStore.Audio.Media.DATA} = ?", arrayOf(published.path), null)!!.use {
                assertThat(it.moveToFirst()).isTrue()
                assertThat(it.getLong(0)).isEqualTo(12_000L)
                assertThat(it.getInt(1)).isEqualTo(0)
            }
            // Simulate a previous version's private file. Migration should run only once.
            val old = File(CloudOfflineRepository.downloadDirectory(context), "${entity.attemptId}.wav")
            published.copyTo(old)
            published.delete()
            val row = checkNotNull(dao.getByDownloadId(entity.downloadId))
            dao.upsert(row.copy(localPath = old.absolutePath))
            val sync = mockk<SyncManager>(relaxed = true)
            val downloads = LxLocalDownloads(context, dao, exports, sync, mockk(relaxed = true))
            downloads.migrate()
            downloads.migrate()
            verify(exactly = 1) { sync.onMusicDownloaded() }
            assertThat(old.exists()).isFalse()
            // A player still looking at the old path must not remove the relocated entry.
            assertThat(dao.deleteMissingFile(row.downloadId, row.attemptId, old.absolutePath)).isEqualTo(0)
            assertThat(offline.resolveLocalUri(refreshed.contentUriString)?.path).contains("/Music/Pixelx/")
        } finally {
            lx.remove(source.id, delete = true)
            dao.getByDownloadId(entity.downloadId)?.localPath?.let { File(it).delete() }
            db.close()
            script.delete()
        }
        Unit
    }

    private fun buildWorker(
        context: Context, entity: OfflineTrackEntity, dao: OfflineTrackDao,
        navidrome: NavidromeRepository, jellyfin: JellyfinRepository, exports: CloudDownloadExports,
        lx: LxRepository, client: OkHttpClient
    ): CloudTrackDownloadWorker {
        val factory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters
            ): ListenableWorker = CloudTrackDownloadWorker(
                appContext, workerParameters, dao, navidrome, jellyfin, exports, lx,
                LxLocalDownloads(appContext, dao, exports, mockk(relaxed = true), mockk(relaxed = true)), client
            )
        }
        return TestListenableWorkerBuilder<CloudTrackDownloadWorker>(context)
            .setWorkerFactory(factory)
            .setInputData(workDataOf(
                CloudTrackDownloadWorker.KEY_DOWNLOAD_ID to entity.downloadId,
                CloudTrackDownloadWorker.KEY_ATTEMPT_ID to entity.attemptId
            ))
            .build()
    }
}
