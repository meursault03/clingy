package app.clingy

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class TodayTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun sharedActivitySurvivesRecreationAndCanBeReopened() {
        ui.onNodeWithContentDescription("Add activity").performClick()
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput("Movie night")
        ui.onNodeWithText("Together").performScrollTo().performClick()
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Movie night").performScrollTo().performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("Cinema")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithContentDescription("Complete Cinema").performScrollTo().performClick()
        ui.activityRule.scenario.recreate()
        ui.onNodeWithContentDescription("Reopen Cinema").performScrollTo().assertIsOn().performClick()
        ui.onNodeWithContentDescription("Complete Cinema").assertIsOff()
        ui.onNodeWithText("Cinema").performClick()
        ui.onNodeWithText("Delete").performScrollTo().performClick()
        ui.onNodeWithText("Undo").performClick()
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Cinema").performScrollTo().assertIsDisplayed()
    }
}
