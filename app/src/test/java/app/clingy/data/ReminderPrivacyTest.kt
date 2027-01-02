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
    @Test fun hiddenReminderRedactsOnlyPublicVersionAndDenialSuppressesPosting() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = context.getSystemService(NotificationManager::class.java)
        ReminderScheduler.ensureChannels(context)
        val receiver = ReminderReceiver()
        val meta = ReminderDisplayMeta("id", "day", "Private title", "17:32", "FIRST")
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        receiver.postActivityReminder(context, "hidden", meta, true)
        val notification = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertTrue(notification.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains(meta.title))
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("17:32"))
        val publicVersion = requireNotNull(notification.publicVersion)
        assertFalse(publicVersion.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains(meta.title))
        assertFalse(publicVersion.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("17:32"))
        manager.cancelAll()

        receiver.postActivityReminder(context, "public", meta, false)
        val publicNotif = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PUBLIC, publicNotif.visibility)
        assertNull(publicNotif.publicVersion)
        assertTrue(publicNotif.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains(meta.title))
        assertTrue(publicNotif.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("17:32"))
        manager.cancelAll()

        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        receiver.postActivityReminder(context, "denied", meta, false)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun affectionChangeAndSummaryShowDetailsUnlockedAndRedactPublicVersionWhenHidden() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val manager = context.getSystemService(NotificationManager::class.java)
        ReminderScheduler.ensureChannels(context)
        val receiver = ReminderReceiver()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Hidden cheer shows Cheer/partner/task on main notification, redacts publicVersion, and routes to Today.
        receiver.postAffection(context, GestureKind.CHEER, "gesture:cheer-1", hidden = true, partnerName = "Bia", taskTitle = "Therapy")
        val hiddenCheer = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PRIVATE, hiddenCheer.visibility)
        val cheerTitle = hiddenCheer.extras.getString(Notification.EXTRA_TITLE).orEmpty()
        val cheerBody = hiddenCheer.extras.getString(Notification.EXTRA_TEXT).orEmpty()
        assertTrue(cheerTitle.contains("Cheer"))
        assertTrue(cheerBody.contains("Bia"))
        assertTrue(cheerBody.contains("Therapy"))
        assertFalse(cheerBody.contains("Open clingy to see details"))
        assertFalse(cheerBody.contains("Tap to open clingy"))
        val cheerPublic = requireNotNull(hiddenCheer.publicVersion)
        assertFalse(cheerPublic.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Bia"))
        assertFalse(cheerPublic.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Therapy"))
        assertFalse(cheerPublic.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("Bia"))
        assertFalse(cheerPublic.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("Therapy"))
        assertEquals(TAB_TODAY, shadowOf(hiddenCheer.contentIntent).savedIntent.getStringExtra(EXTRA_OPEN_TAB))
        manager.cancelAll()

        // Visible hug uses VISIBILITY_PUBLIC, omits publicVersion, includes Hug + partner name, and routes to Us.
        receiver.postAffection(context, GestureKind.HUG, "gesture:hug-1", hidden = false, partnerName = "Bia")
        val hug = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PUBLIC, hug.visibility)
        assertNull(hug.publicVersion)
        assertTrue(hug.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Hug"))
        assertTrue(hug.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("Bia"))
        assertEquals(TAB_US, shadowOf(hug.contentIntent).savedIntent.getStringExtra(EXTRA_OPEN_TAB))
        manager.cancelAll()

        // Hidden agenda change shows New activity + partner/task on main notification, redacts publicVersion.
        receiver.postChange(context, AgendaNotice.CREATED, "evt-secret", hidden = true, partnerName = "Bia", taskTitle = "Doctor")
        val change = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PRIVATE, change.visibility)
        assertEquals("New activity", change.extras.getString(Notification.EXTRA_TITLE))
        val changeBody = change.extras.getString(Notification.EXTRA_TEXT).orEmpty()
        assertTrue(changeBody.contains("Bia"))
        assertTrue(changeBody.contains("Doctor"))
        val changePublic = requireNotNull(change.publicVersion)
        assertFalse(changePublic.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Bia"))
        assertFalse(changePublic.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("Doctor"))
        assertFalse(changePublic.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("Bia"))
        assertFalse(changePublic.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("Doctor"))
        manager.cancelAll()

        // Hidden daily summary keeps count on main notification and redacts count on publicVersion.
        receiver.postDailySummary(context, openCount = 3, hideOnLockScreen = true)
        val summary = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PRIVATE, summary.visibility)
        assertTrue(summary.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("3"))
        val summaryPublic = requireNotNull(summary.publicVersion)
        assertFalse(summaryPublic.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("3"))
        assertEquals("Open clingy to see details", summaryPublic.extras.getString(Notification.EXTRA_TEXT))
    }
}
