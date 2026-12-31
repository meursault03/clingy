package app.clingy

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import app.clingy.data.AppUpdate
import app.clingy.data.AppUpdates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AppUpdateSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var latest by remember { mutableStateOf<AppUpdate?>(null) }
    var status by remember { mutableIntStateOf(0) }
    Text(stringResource(R.string.installed_version, BuildConfig.VERSION_NAME))
    if (!AppUpdates.configured) {
        Text(stringResource(R.string.update_unconfigured))
        return
    }
    if (status != 0) Text(stringResource(status))
    val update = latest
    OutlinedButton(
        modifier = Modifier.fillMaxWidth(),
        enabled = !busy,
        onClick = {
            busy = true
            status = 0
            scope.launch {
                try {
                    if (update == null) {
                        latest = AppUpdates.checkLatest(context)
                        if (latest == null) status = R.string.no_update
                    } else if (!context.packageManager.canRequestPackageInstalls()) {
                        status = R.string.update_permission
                        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    } else {
                        val apk = AppUpdates.download(context, update)
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
                        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        })
                        latest = null
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    latest = null
                    status = R.string.update_failed
                } finally {
                    busy = false
                }
            }
        }
    ) {
        Text(when {
            busy -> stringResource(if (update == null) R.string.checking_update else R.string.downloading_update)
            update == null -> stringResource(R.string.check_updates)
            else -> stringResource(R.string.install_update, update.version)
        })
    }
}
