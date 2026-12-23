package com.lostf1sh.pixelplayeross.data.offline

import android.content.Context
import android.net.Uri
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import com.lostf1sh.pixelplayeross.data.database.OfflineTrackDao
import com.lostf1sh.pixelplayeross.data.database.OfflineTrackEntity
import com.lostf1sh.pixelplayeross.data.lx.LxProtocol
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.worker.CloudTrackDownloadWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8

enum class OfflineDownloadStatus(val storageValue: String) {
    QUEUED("queued"),
    DOWNLOADING("downloading"),
    COMPLETE("complete"),
    FAILED("failed");

    companion object {
        fun fromStorage(value: String): OfflineDownloadStatus =
            entries.firstOrNull { it.storageValue == value } ?: FAILED
    }
}

data class OfflineDownload(
    val downloadId: String,
    val sourceUri: String,
    val status: OfflineDownloadStatus,
    val bytesDownloaded: Long,
    val totalBytes: Long?,
    val localPath: String?,
    val errorMessage: String?,
    val title: String = "",
    val provider: String = ""
) {
    val progress: Float?
        get() = totalBytes?.takeIf { it > 0L }
            ?.let { (bytesDownloaded.toDouble() / it.toDouble()).coerceIn(0.0, 1.0).toFloat() }
}

@Singleton
class CloudOfflineRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: OfflineTrackDao,
    private val workManager: WorkManager
) {
    private val mutationMutex = Mutex()

    fun observe(song: Song): Flow<OfflineDownload?> = observe(song.contentUriString)

    fun observe(sourceUri: String): Flow<OfflineDownload?> =
        dao.observeByDownloadId(downloadId(sourceUri)).map { it?.toModel() }

    fun observeCompleted(): Flow<List<OfflineDownload>> =
        dao.observeCompleted().map { rows -> rows.map(OfflineTrackEntity::toModel) }

    fun observeAll(): Flow<List<OfflineDownload>> =
        dao.observeAll().map { rows -> rows.map(OfflineTrackEntity::toModel) }

    suspend fun enqueue(song: Song) {
        enqueueAll(listOf(song))
    }

    suspend fun enqueueAll(songs: Collection<Song>): Int = withContext(Dispatchers.IO) {
        mutationMutex.withLock {
            var queued = 0
            for (batch in downloadCandidates(songs).chunked(QUEUE_BATCH_SIZE)) {
                val byId = batch.associateBy { downloadId(it.contentUriString) }
                val existingById = dao.getByDownloadIds(byId.keys.toList())
                    .associateBy(OfflineTrackEntity::downloadId)
                val now = System.currentTimeMillis()
                val attempts = byId.mapNotNull { (id, song) ->
                    val sourceUri = song.contentUriString
                    val provider = providerFor(sourceUri) ?: return@mapNotNull null
                    val existing = existingById[id]
                    val completedFileAvailable = existing?.localPath?.let(::File)
                        ?.let { it.isFile && it.length() > 0L } == true
                    if (!shouldStartNewAttempt(existing?.state, completedFileAvailable)) {
                        return@mapNotNull null
                    }
                    existing?.let {
                        it.localPath?.let(::File)?.delete()
                        deleteAttemptFiles(context, it.downloadId, it.attemptId)
                    }
                    OfflineTrackEntity(
                        downloadId = id,
                        attemptId = UUID.randomUUID().toString(),
                        songId = song.id,
                        sourceUri = sourceUri,
                        provider = provider,
                        title = song.title,
                        mimeType = song.mimeType,
                        localPath = null,
                        state = OfflineDownloadStatus.QUEUED.storageValue,
                        createdAt = existing?.createdAt ?: now,
                        updatedAt = now
                    )
                }
                if (attempts.isEmpty()) continue
                withContext(NonCancellable) {
                    dao.upsertAll(attempts)
                    try {
                        workManager.enqueue(attempts.map { attempt ->
                            downloadRequest(attempt.downloadId, attempt.attemptId)
                        }).await()
                    } catch (error: Exception) {
                        attempts.forEach { attempt ->
                            dao.updateState(
                                downloadId = attempt.downloadId,
                                attemptId = attempt.attemptId,
                                state = OfflineDownloadStatus.FAILED.storageValue,
                                bytesDownloaded = 0L,
                                totalBytes = null,
                                localPath = null,
                                errorMessage = null,
                                updatedAt = System.currentTimeMillis()
                            )
                        }
                        throw error
                    }
                }
                queued += attempts.size
            }
            queued
        }
    }

    suspend fun retry(sourceUri: String) = withContext(Dispatchers.IO) {
        mutationMutex.withLock {
            val existing = dao.getByDownloadId(downloadId(sourceUri)) ?: return@withLock
            if (existing.state != OfflineDownloadStatus.FAILED.storageValue) return@withLock

            existing.localPath?.let(::File)?.delete()
            deleteAttemptFiles(context, existing.downloadId, existing.attemptId)

            val attemptId = UUID.randomUUID().toString()
            val request = downloadRequest(
                downloadId = existing.downloadId,
                attemptId = attemptId
            )
            dao.upsert(
                existing.copy(
                    attemptId = attemptId,
                    localPath = null,
                    state = OfflineDownloadStatus.QUEUED.storageValue,
                    bytesDownloaded = 0L,
                    totalBytes = null,
                    updatedAt = System.currentTimeMillis(),
                    errorMessage = null
                )
            )
            workManager.enqueueUniqueWork(
                workName(existing.downloadId),
                ExistingWorkPolicy.REPLACE,
                request
            ).await()
        }
    }

    suspend fun remove(song: Song) = remove(song.contentUriString)

    suspend fun remove(sourceUri: String) = withContext(Dispatchers.IO) {
        mutationMutex.withLock {
            val entity = dao.getByDownloadId(downloadId(sourceUri)) ?: return@withLock
            // Remove ownership first. Any in-flight worker update after this point is a no-op.
            if (dao.deleteBySourceUriForAttempt(entity.sourceUri, entity.attemptId) == 0) {
                return@withLock
            }

            try {
                workManager.cancelAllWorkByTag(workName(entity.downloadId)).await()
            } finally {
                entity.localPath?.let(::File)?.takeIf { it.isFile }?.let { file ->
                    if (!file.delete() && entity.provider == LxProtocol.SCHEME) {
                        context.deleteMusicDocument(file)
                    }
                }
                deleteAttemptFiles(context, entity.downloadId, entity.attemptId)
            }
        }
    }

    /** Called on ExoPlayer's loading thread; Room I/O is dispatched by the caller. */
    suspend fun resolveLocalUri(sourceUri: String): Uri? = withContext(Dispatchers.IO) {
        val entity = dao.getByDownloadId(downloadId(sourceUri)) ?: return@withContext null
        if (entity.state != OfflineDownloadStatus.COMPLETE.storageValue) return@withContext null
        val file = entity.localPath?.let(::File)
        if (file?.isFile == true && file.length() > 0L) {
            Uri.fromFile(file)
        } else {
            // A concurrent library publish can move a completed file between the query and open.
            if (dao.deleteMissingFile(entity.downloadId, entity.attemptId, entity.localPath) > 0) return@withContext null
            dao.getByDownloadId(entity.downloadId)?.takeIf { it.state == OfflineDownloadStatus.COMPLETE.storageValue }
                ?.localPath?.let(::File)?.takeIf { it.isFile && it.length() > 0L }?.let(Uri::fromFile)
        }
    }

    companion object {
        private const val QUEUE_BATCH_SIZE = 100

        fun isCloudSong(song: Song): Boolean = providerFor(song.contentUriString) != null

        fun downloadCandidates(songs: Iterable<Song>): List<Song> = songs.asSequence()
            .filter { isCloudSong(it) }
            .distinctBy(Song::contentUriString)
            .toList()

        fun providerFor(sourceUri: String): String? = when (
            sourceUri.substringBefore(':', "").lowercase(Locale.ROOT)
        ) {
            "navidrome" -> "navidrome"
            "jellyfin" -> "jellyfin"
            LxProtocol.SCHEME -> LxProtocol.SCHEME
            else -> null
        }

        fun providerLabel(provider: String): String =
            if (provider == LxProtocol.SCHEME) "LX Music" else provider.replaceFirstChar { it.uppercase() }

        fun downloadId(sourceUri: String): String {
            val key = if (providerFor(sourceUri) == LxProtocol.SCHEME) {
                runCatching { LxProtocol.offlineKey(sourceUri) }.getOrDefault(sourceUri)
            } else sourceUri
            return key.encodeUtf8().sha256().hex()
        }

        fun workName(downloadId: String): String = "cloud_track_download_$downloadId"

        /**
         * Album, playlist, and selection actions can all target the same track. Preserve an
         * in-flight attempt instead of replacing it and discarding already-downloaded bytes.
         */
        internal fun shouldStartNewAttempt(
            existingState: String?,
            completedFileAvailable: Boolean
        ): Boolean = when (existingState) {
            OfflineDownloadStatus.QUEUED.storageValue,
            OfflineDownloadStatus.DOWNLOADING.storageValue -> false
            OfflineDownloadStatus.COMPLETE.storageValue -> !completedFileAvailable
            else -> true
        }

        internal fun attemptFileStem(downloadId: String, attemptId: String): String =
            "$downloadId.$attemptId"

        internal fun deleteAttemptFiles(context: Context, downloadId: String, attemptId: String) {
            val prefix = "${attemptFileStem(downloadId, attemptId)}."
            downloadDirectory(context).listFiles()
                ?.asSequence()
                ?.filter { it.name.startsWith(prefix) }
                ?.forEach(File::delete)
        }

        fun downloadDirectory(context: Context): File =
            File(context.filesDir, "cloud_downloads").apply { mkdirs() }
    }

    private fun downloadRequest(
        downloadId: String,
        attemptId: String
    ) = OneTimeWorkRequestBuilder<CloudTrackDownloadWorker>()
        .setConstraints(
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .setRequiresStorageNotLow(true)
                .build()
        )
        .setInputData(
            workDataOf(
                CloudTrackDownloadWorker.KEY_DOWNLOAD_ID to downloadId,
                CloudTrackDownloadWorker.KEY_ATTEMPT_ID to attemptId
            )
        )
        .addTag(CloudTrackDownloadWorker.TAG)
        .addTag(workName(downloadId))
        .build()
}

private fun OfflineTrackEntity.toModel() = OfflineDownload(
    downloadId = downloadId,
    sourceUri = sourceUri,
    status = OfflineDownloadStatus.fromStorage(state),
    bytesDownloaded = bytesDownloaded,
    totalBytes = totalBytes,
    localPath = localPath,
    errorMessage = errorMessage,
    title = title,
    provider = provider
)
