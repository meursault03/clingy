package app.clingy

import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.clingy.data.AppUpdates
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class UpdatePackageTest {
    @Test fun checksRealSignedArchiveAndSharesOnlyUpdateDirectory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apk = File.createTempFile("test", ".apk", dir)
        try {
            File(context.applicationInfo.sourceDir).copyTo(apk, overwrite = true)
            assertTrue(AppUpdates.matchesInstalledApp(context, apk, BuildConfig.VERSION_CODE))
            assertFalse(AppUpdates.matchesInstalledApp(context, apk, BuildConfig.VERSION_CODE + 100))
            val authority = "${context.packageName}.updates"
            val uri = FileProvider.getUriForFile(context, authority, apk)
            assertEquals("content", uri.scheme)
            assertEquals("application/vnd.android.package-archive", context.contentResolver.getType(uri))
            assertThrows(IllegalArgumentException::class.java) {
                FileProvider.getUriForFile(context, authority, File(context.cacheDir, "other.apk"))
            }
        } finally {
            apk.delete()
        }
    }
}
