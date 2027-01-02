package com.kingzcheung.xime.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** 权限状态一行：名字、干什么用的、系统权限名（null 表示不走运行时权限）。 */
internal data class PermissionRow(val title: String, val subtitle: String, val permission: String?)

internal val PERMISSION_ROWS = listOf(
    PermissionRow("麦克风", "说话打字、字幕时用，用到时再要", Manifest.permission.RECORD_AUDIO),
    PermissionRow("短信", "验证码自动复制时用，用到时再要", Manifest.permission.RECEIVE_SMS),
    PermissionRow("通知", "下载和准备进度提醒，用到时再要", Manifest.permission.POST_NOTIFICATIONS),
    PermissionRow("通讯录", "联系人名字联想时用，用到时再要", Manifest.permission.READ_CONTACTS),
    PermissionRow("相机", "拍照识别时用，用到时再要", Manifest.permission.CAMERA),
)

/** 权限状态文字：已允许／未允许；通知在 Android 13 以下不用单独要。 */
internal fun permissionStatusText(granted: Boolean, sdkInt: Int, permission: String?): String = when {
    permission == Manifest.permission.POST_NOTIFICATIONS && sdkInt < 33 -> "不用单独允许"
    granted -> "已允许"
    else -> "未允许"
}

/**
 * 权限状态（2.0.73 首页「隐私与权限」）：只看状态，点一行去系统设置里改；
 * 权限用到时再要，这里不提前索取。
 */
@Composable
fun PermissionsSettingsContent(onBack: () -> Unit) {
    val context = LocalContext.current
    var revision by remember { mutableStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    SimpleSettingsScaffold("权限状态", onBack) {
        SettingsGlassCard {
            PERMISSION_ROWS.forEachIndexed { index, row ->
                if (index > 0) SimpleDivider()
                val granted = row.permission == null || ContextCompat.checkSelfPermission(
                    context, row.permission) == PackageManager.PERMISSION_GRANTED
                // revision 变化（从系统设置回来）时重读状态。
                val status = remember(revision, granted) {
                    permissionStatusText(granted, Build.VERSION.SDK_INT, row.permission)
                }
                SimpleRow(row.title, subtitle = row.subtitle, status = status, anchor = row.title) {
                    context.startActivity(Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    ))
                }
            }
        }
    }
}
