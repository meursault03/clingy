package app.clingy.data

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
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
}
