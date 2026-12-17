package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app name matches AI Creator Studio`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("AI Creator Studio", context.getString(R.string.app_name))
    }

    @Test
    fun `home screen renders modules and navigates to media import and settings`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Production Suite").assertIsDisplayed()
        composeTestRule.onNodeWithTag("new_project_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quick_import_button").assertIsDisplayed()

        // Navigate to Media Import screen
        composeTestRule.onNodeWithTag("new_project_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pick_gallery_video_button").assertIsDisplayed()

        // Navigate back and open Settings
        composeTestRule.onNodeWithTag("nav_back_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_settings_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Mobile Performance Optimization").assertIsDisplayed()
    }
}
