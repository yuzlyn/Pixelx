package com.lostf1sh.pixelplayeross.data.offline

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.lostf1sh.pixelplayeross.data.database.OfflineTrackDao
import com.lostf1sh.pixelplayeross.data.database.OfflineTrackEntity
import com.lostf1sh.pixelplayeross.data.lx.LxProtocol
import com.lostf1sh.pixelplayeross.data.media.scanAudioFile
import com.lostf1sh.pixelplayeross.data.worker.CloudTrackDownloadWorker
import com.lostf1sh.pixelplayeross.data.worker.SyncManager
import com.lostf1sh.pixelplayeross.utils.MediaMetadataRetrieverPool
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

// Only local storage volumes can be indexed as device music. Write through the picker grant.
internal fun Context.localMusicFile(uri: Uri, tree: Boolean): File? {
    if (uri.authority != "com.android.externalstorage.documents") return null
    val id = if (tree) DocumentsContract.getTreeDocumentId(uri) else DocumentsContract.getDocumentId(uri)
    val volume = id.substringBefore(':')
    val root = getSystemService(StorageManager::class.java).storageVolumes.firstOrNull {
        if (volume == "primary") it.isPrimary else volume.equals(it.uuid, ignoreCase = true)
    }?.directory ?: return null
    val file = File(root, id.substringAfter(':')).canonicalFile
    return file.takeIf { it.startsWith(root.canonicalFile) }
}

// Files created by ExternalStorageProvider may only be writable through the original tree grant.
internal fun Context.deleteMusicDocument(file: File) {
    runCatching {
        val tree = contentResolver.persistedUriPermissions.firstOrNull {
            it.isWritePermission && DocumentsContract.isTreeUri(it.uri) &&
                localMusicFile(it.uri, tree = true) == file.parentFile
        }?.uri ?: return
        val documentId = DocumentsContract.getTreeDocumentId(tree).trimEnd('/') + "/" + file.name
        val document = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
        DocumentsContract.deleteDocument(contentResolver, document)
    }.onFailure { Timber.w(it, "Could not remove LX download from its music folder") }
}

@Singleton
class LxLocalDownloads @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: OfflineTrackDao,
    private val exports: CloudDownloadExports,
    private val sync: SyncManager,
    private val metadata: LxDownloadMetadata,
) {
    private val resolver get() = context.contentResolver
    private val mutex = Mutex()

    // Also resumes an interrupted publish. Never re-download or re-publish a public file.
    suspend fun migrate() {
        val directory = CloudOfflineRepository.downloadDirectory(context)
        val upgrades = context.getSharedPreferences("lx_download_migrations", Context.MODE_PRIVATE)
        val previous = if (!upgrades.getBoolean("embedded_tags_v1", false)) {
            dao.getCompleted().filter { it.provider == LxProtocol.SCHEME && it.localPath?.let(::File)?.parentFile != directory }
        } else emptyList()
        for (track in dao.privateLxDownloads("${directory.absolutePath}/")) {
            publish(track, File(track.localPath ?: continue))
        }
        // One pass for files published by older versions. Leave edited/replaced files alone.
        for (track in previous) {
            val file = File(track.localPath ?: continue)
            if (!file.isFile || file.length() != track.bytesDownloaded || !file.canWrite()) continue
            val uri = Uri.parse(track.sourceUri)
            val info = runCatching { LxProtocol.decode(uri.host!!, uri.lastPathSegment!!) }.getOrNull() ?: continue
            if (metadata.fill(file, file.extension, info, published = true)) {
                dao.updateTaggedSize(track.downloadId, track.attemptId, file.length())
                sync.onMusicDownloaded()
            }
        }
        if (!upgrades.contains("embedded_tags_v1")) upgrades.edit().putBoolean("embedded_tags_v1", true).apply()
    }

    internal suspend fun publish(track: OfflineTrackEntity, file: File): File? = mutex.withLock {
        val current = dao.getByDownloadId(track.downloadId) ?: return null
        if (current.attemptId != track.attemptId || current.state != OfflineDownloadStatus.COMPLETE.storageValue) return null
        val source = File(current.localPath ?: return null)
        if (source.parentFile != CloudOfflineRepository.downloadDirectory(context)) return source
        if (source != file || !source.isFile || source.length() == 0L) return null
        try {
            publishFile(track, source)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.w(error, "Keeping LX download offline until the library copy can be saved")
            null
        }
    }

    // Run network lookups before reporting completion and outside the library publication lock.
    internal suspend fun prepareDownload(track: OfflineTrackEntity, source: File) {
        val uri = Uri.parse(track.sourceUri)
        val info = LxProtocol.decode(requireNotNull(uri.host), requireNotNull(uri.lastPathSegment))
        metadata.fill(source, detectExtension(source), info, published = false)
    }

    private fun detectExtension(source: File): String {
        // Some sources serve FLAC or M4A as application/octet-stream.
        val detected = MediaMetadataRetrieverPool.withRetriever {
            it.setDataSource(source.absolutePath)
            it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        }
        return detected?.let { CloudTrackDownloadWorker.extensionFor(it, null) } ?: source.extension
    }

    private suspend fun publishFile(track: OfflineTrackEntity, source: File): File {
        val uri = Uri.parse(track.sourceUri)
        val info = LxProtocol.decode(requireNotNull(uri.host), requireNotNull(uri.lastPathSegment))
        val artist = info.optString("singer").trim()
        val name = listOf(track.title, artist).filter(String::isNotBlank).joinToString(" - ")
            .replace(unsupportedFileNameCharacters, "_").trim(' ', '.').take(72).ifBlank { "Track" }
        val extension = detectExtension(source)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "audio/mpeg"
        if (track.state == OfflineDownloadStatus.COMPLETE.storageValue && metadata.fill(source, extension, info, published = false)) {
            dao.updateTaggedSize(track.downloadId, track.attemptId, source.length())
        }
        val displayName = "$name.$extension"
        val folder = exports.musicFolder.first()?.uri
        val target = if (folder == null) {
            resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), ContentValues().apply {
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Pixelx/")
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            })
        } else {
            val root = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            DocumentsContract.createDocument(resolver, root, mime, displayName)
        } ?: throw IOException("Cannot create music file")
        var committed = false
        try {
            val copied = resolver.openOutputStream(target, "wt")?.use { output ->
                source.inputStream().use { it.copyTo(output, 65536) }
            }
            if (copied != source.length()) throw IOException("Incomplete music file")
            val local = if (folder == null) {
                val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                if (resolver.update(target, values, null, null) != 1) throw IOException("Cannot publish music file")
                resolver.query(target, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use {
                    if (it.moveToFirst()) File(it.getString(0)) else null
                }
            } else context.localMusicFile(target, tree = false)
            if (local == null) throw IOException("No local music path")
            withTimeoutOrNull(10_000L) { context.scanAudioFile(local, mime) }
                ?: throw IOException("Could not scan the downloaded song")
            if (local.length() != copied) throw IOException("Music file is not readable")
            // Switch the existing queue/download entry only after the new file is readable.
            withContext(NonCancellable) {
                committed = dao.moveLocalFile(track.downloadId, track.attemptId, source.absolutePath, local.absolutePath) == 1
                if (!committed) throw IOException("Download removed")
                source.delete()
                sync.onMusicDownloaded()
            }
            return local
        } finally {
            if (!committed) runCatching {
                if (folder == null) resolver.delete(target, null, null)
                else DocumentsContract.deleteDocument(resolver, target)
            }
        }
    }
}
