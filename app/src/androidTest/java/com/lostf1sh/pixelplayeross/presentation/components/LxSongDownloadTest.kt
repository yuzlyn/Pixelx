package com.lostf1sh.pixelplayeross.presentation.components

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.lx.LxProtocol
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.data.offline.CloudOfflineRepository
import com.lostf1sh.pixelplayeross.presentation.viewmodel.SongInfoBottomSheetViewModel
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LxSongDownloadTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val downloads = mockk<CloudOfflineRepository>(relaxUnitFun = true)

    private fun show(song: Song) {
        val vm = SongInfoBottomSheetViewModel(mockk(relaxed = true), downloads, mockk(), context)
        compose.setContent {
            SongInfoBottomSheet(
                song = song, isFavorite = false, onToggleFavorite = {}, onDismiss = {},
                onPlaySong = {}, onAddToQueue = {}, onAddNextToQueue = {}, onAddToPlayList = {},
                onDeleteFromDevice = { _, _, _ -> error("Unexpected delete") },
                onNavigateToAlbum = {}, onNavigateToArtist = {}, onNavigateToGenre = {},
                onEditSong = { _, _, _, _, _, _, _, _, _, _, _, _, _ -> },
                removeFromListTrigger = {}, songInfoViewModel = vm
            )
        }
    }

    @Test fun onlineResultOffersDownloadAndEnqueuesOnce() {
        val song = LxProtocol.song("kw", JSONObject("""{"source":"kw","songmid":1,"name":"LX song"}"""))
        every { downloads.observe(song) } returns flowOf(null)
        show(song)
        compose.onNodeWithText(context.getString(R.string.delete_action)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.cloud_download_action)).assertIsDisplayed().performClick()
        coVerify(exactly = 1, timeout = 3000) { downloads.enqueue(song) }
    }

    @Test fun localResultKeepsDeleteAction() {
        show(Song.emptySong().copy(title = "Local song", contentUriString = "content://media/audio/1"))
        compose.onNodeWithText(context.getString(R.string.cloud_download_action)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.delete_action)).assertIsDisplayed()
    }
}
