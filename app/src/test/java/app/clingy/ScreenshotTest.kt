package app.clingy

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.clingy.data.SyncDiagnostics
import app.clingy.relationship.CoupleNames
import app.clingy.relationship.HomeSpace
import app.clingy.schedule.Agenda
import app.clingy.schedule.Draft
import app.clingy.schedule.Participant
import app.clingy.schedule.SpaceAccess
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val zone: ZoneId = ZoneId.of("America/Fortaleza")
    private val fixedInstant: Instant = Instant.parse("2026-05-10T15:00:00Z")
    private val fixedClock: Clock = Clock.fixed(fixedInstant, zone)
    private val today: LocalDate = LocalDate.of(2026, 5, 10)

    private fun sampleScreen(tab: AppTab = AppTab.TODAY): Screen {
        val agenda = Agenda()
            .save(
                Draft(
                    title = "Morning espresso",
                    participant = Participant.FIRST,
                    date = today,
                    start = LocalTime.of(8, 30)
                )
            )
            .save(
                Draft(
                    title = "Sunset walk",
                    participant = Participant.TOGETHER,
                    date = today,
                    start = LocalTime.of(17, 15),
                    end = LocalTime.of(18, 30)
                )
            )
            .save(
                Draft(
                    title = "Pick up pastries",
                    participant = Participant.SECOND,
                    date = today,
                    start = LocalTime.of(19, 0)
                )
            )
        return Screen(
            access = SpaceAccess.Authorized(Participant.FIRST),
            agenda = agenda,
            today = today,
            date = today,
            calendarDate = today,
            tab = tab,
            home = HomeSpace(
                sinceDate = today.minusDays(842),
                zoneId = zone,
                names = CoupleNames(self = "Sam", partner = "Alex")
            ),
            diagnostics = SyncDiagnostics(lastSyncedAt = fixedInstant)
        )
    }

    @Composable
    private fun WithFontScale(scale: Float, content: @Composable () -> Unit) {
        val base = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = base.density, fontScale = scale),
            content = content
        )
    }

    @Test
    fun duoScene_idle() {
        composeRule.setContent {
            ClingyTheme(darkTheme = false) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Honey).padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    DuoScene(modifier = Modifier.width(260.dp), blinkOverride = 0f)
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun duoScene_blink() {
        composeRule.setContent {
            ClingyTheme(darkTheme = false) {
                Box(
                    modifier = Modifier.fillMaxSize().background(Honey).padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    DuoScene(modifier = Modifier.width(260.dp), blinkOverride = 1f)
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun today_light() {
        val screen = sampleScreen(AppTab.TODAY)
        composeRule.setContent {
            ClingyTheme(darkTheme = false) {
                Today(screen = screen, show = {}, edit = {}, complete = { _, _ -> }, clock = fixedClock)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun today_dark() {
        val screen = sampleScreen(AppTab.TODAY)
        composeRule.setContent {
            ClingyTheme(darkTheme = true) {
                Today(screen = screen, show = {}, edit = {}, complete = { _, _ -> }, clock = fixedClock)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xhdpi")
    fun today_dark_xhdpi() {
        val screen = sampleScreen(AppTab.TODAY)
        composeRule.setContent {
            ClingyTheme(darkTheme = true) {
                Today(screen = screen, show = {}, edit = {}, complete = { _, _ -> }, clock = fixedClock)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxxhdpi")
    fun today_dark_xxxhdpi() {
        val screen = sampleScreen(AppTab.TODAY)
        composeRule.setContent {
            ClingyTheme(darkTheme = true) {
                Today(screen = screen, show = {}, edit = {}, complete = { _, _ -> }, clock = fixedClock)
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun today_fontScale200() {
        val screen = sampleScreen(AppTab.TODAY)
        composeRule.setContent {
            WithFontScale(2.0f) {
                ClingyTheme(darkTheme = false) {
                    Today(screen = screen, show = {}, edit = {}, complete = { _, _ -> }, clock = fixedClock)
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xxhdpi")
    fun today_small_fontScale200() {
        val screen = sampleScreen(AppTab.TODAY)
        composeRule.setContent {
            WithFontScale(2.0f) {
                ClingyTheme(darkTheme = false) {
                    Today(screen = screen, show = {}, edit = {}, complete = { _, _ -> }, clock = fixedClock)
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun us_light() {
        val screen = sampleScreen(AppTab.US)
        composeRule.setContent {
            ClingyTheme(darkTheme = false) {
                UsScreen(
                    screen = screen,
                    clock = fixedClock,
                    onUpdateSinceDate = {},
                    onRefreshNow = {},
                    onOpenSettings = {}
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun us_dark() {
        val screen = sampleScreen(AppTab.US)
        composeRule.setContent {
            ClingyTheme(darkTheme = true) {
                UsScreen(
                    screen = screen,
                    clock = fixedClock,
                    onUpdateSinceDate = {},
                    onRefreshNow = {},
                    onOpenSettings = {}
                )
            }
        }
        composeRule.onRoot().captureRoboImage()
    }

    @Test
    fun us_fontScale200() {
        val screen = sampleScreen(AppTab.US)
        composeRule.setContent {
            WithFontScale(2.0f) {
                ClingyTheme(darkTheme = false) {
                    UsScreen(
                        screen = screen,
                        clock = fixedClock,
                        onUpdateSinceDate = {},
                        onRefreshNow = {},
                        onOpenSettings = {}
                    )
                }
            }
        }
        composeRule.onRoot().captureRoboImage()
    }
}
