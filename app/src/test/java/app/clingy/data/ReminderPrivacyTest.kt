package app.clingy.data

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import app.clingy.companions.GestureKind
import app.clingy.notifications.AgendaNotice
import app.clingy.widget.EXTRA_OPEN_TAB
import app.clingy.widget.TAB_TODAY
import app.clingy.widget.TAB_US
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReminderPrivacyTest {
    @Test fun hiddenReminderRedactsBothVersionsAndDenialSuppressesPosting() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = context.getSystemService(NotificationManager::class.java)
        ReminderScheduler.ensureChannels(context)
        val receiver = ReminderReceiver()
        val meta = ReminderDisplayMeta("id", "day", "Private title", "17:32", "FIRST")
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        receiver.postActivityReminder(context, "hidden", meta, true)
        val notification = manager.activeNotifications.single().notification
        for (version in listOf(notification, requireNotNull(notification.publicVersion))) {
            assertFalse(version.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains(meta.title))
            assertFalse(version.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("17:32"))
        }
        manager.cancelAll()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        receiver.postActivityReminder(context, "denied", meta, false)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun affectionAndChangeNotificationsRedactWhenHiddenAndRouteCheerToToday() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = context.getSystemService(NotificationManager::class.java)
        ReminderScheduler.ensureChannels(context)
        val receiver = ReminderReceiver()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Hidden affection redacts partner name and task title in both versions.
        receiver.postAffection(context, GestureKind.CHEER, "gesture:cheer-1", hidden = true, partnerName = "Bia", taskTitle = "Therapy")
        val hiddenCheer = manager.activeNotifications.single().notification
        for (version in listOf(hiddenCheer, requireNotNull(hiddenCheer.publicVersion))) {
            assertFalse(version.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Bia"))
            assertFalse(version.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Therapy"))
        }
        assertEquals(TAB_TODAY, shadowOf(hiddenCheer.contentIntent).savedIntent.getStringExtra(EXTRA_OPEN_TAB))
        manager.cancelAll()

        // Visible hug routes to Us and includes partner name.
        receiver.postAffection(context, GestureKind.HUG, "gesture:hug-1", hidden = false, partnerName = "Bia")
        val hug = manager.activeNotifications.single().notification
        assertTrue(hug.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Bia"))
        assertEquals(TAB_US, shadowOf(hug.contentIntent).savedIntent.getStringExtra(EXTRA_OPEN_TAB))
        manager.cancelAll()

        // Hidden agenda change uses VISIBILITY_PRIVATE + redacted publicVersion.
        receiver.postChange(context, AgendaNotice.CREATED, "evt-secret", hidden = true, partnerName = "Bia", taskTitle = "Doctor")
        val change = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PRIVATE, change.visibility)
        for (version in listOf(change, requireNotNull(change.publicVersion))) {
            assertFalse(version.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Bia"))
            assertFalse(version.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Doctor"))
        }
    }
}
