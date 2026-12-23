package com.lostf1sh.pixelplayeross.presentation.components

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.lostf1sh.pixelplayeross.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeGradientTopBarTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun homeKeepsDirectSettingsAccessWithoutAnExtraMenuButton() {
        var settingsClicks = 0
        composeRule.setContent {
            MaterialTheme {
                HomeGradientTopBar(
                    onNavigationIconClick = { settingsClicks++ },
                    onMoreOptionsClick = {},
                    onBetaClick = {},
                    onStreamingClick = {}
                )
            }
        }

        // Build info, streaming, changelog and settings.
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(4)
        composeRule.onNodeWithContentDescription(composeRule.activity.getString(R.string.settings_top_bar_title))
            .assertIsDisplayed()
            .performClick()
        composeRule.runOnIdle { assertThat(settingsClicks).isEqualTo(1) }
    }
}
