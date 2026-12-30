package app.clingy

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemePreferenceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun changesPaletteImmediately() {
        var dark = false
        compose.setContent {
            DeviceTheme { choice, select ->
                dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                ThemePicker(choice, select)
            }
        }
        compose.onNodeWithText("System").assertIsSelected()
        compose.onNodeWithText("Dark").performClick().assertIsSelected()
        compose.runOnIdle { assertTrue(dark) }
        compose.onNodeWithText("Light").performClick().assertIsSelected()
        compose.runOnIdle { assertFalse(dark) }
        compose.onNodeWithText("System").performClick().assertIsSelected()
    }
}
