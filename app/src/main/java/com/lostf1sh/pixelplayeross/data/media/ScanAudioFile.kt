package com.lostf1sh.pixelplayeross.data.media

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal suspend fun Context.scanAudioFile(file: File, mimeType: String?): Uri? =
    suspendCancellableCoroutine { continuation ->
        val mimeTypes = mimeType
            ?.takeIf { it.isNotBlank() }
            ?.let { arrayOf(it) }
        MediaScannerConnection.scanFile(
            this@scanAudioFile,
            arrayOf(file.absolutePath),
            mimeTypes,
        ) { _, uri ->
            if (continuation.isActive) {
                continuation.resume(uri)
            }
        }
    }
