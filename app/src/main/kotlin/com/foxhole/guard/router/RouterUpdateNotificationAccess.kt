package com.foxhole.guard.router

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.foxhole.guard.R
import com.foxhole.guard.ui.cli.CliRadius

@Composable
internal fun RouterUpdateNotificationAccess() {
    val context = LocalContext.current
    val notices = remember(context) { RouterUpdateNotices(context) }
    var enabled by remember { mutableStateOf(notices.permitted()) }
    var attempted by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        attempted = true
        enabled = notices.permitted()
    }
    LifecycleResumeEffect(context) {
        enabled = notices.permitted()
        onPauseOrDispose {}
    }
    if (!enabled) {
        TextButton(shape = CliRadius.shape, onClick = {
            if (Build.VERSION.SDK_INT >= 33 && !attempted && !notices.channelBlocked()) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val settings = if (Build.VERSION.SDK_INT >= 26 && notices.channelBlocked()) {
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(
                            Settings.EXTRA_APP_PACKAGE,
                            context.packageName
                        ).putExtra(Settings.EXTRA_CHANNEL_ID, RouterUpdateNotices.CHANNEL)
                } else if (Build.VERSION.SDK_INT >= 26) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                } else {
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    )
                }
                if (settings.resolveActivity(context.packageManager) != null) context.startActivity(settings)
            }
        }) { Text(stringResource(R.string.router_update_notification_access)) }
    }
}
