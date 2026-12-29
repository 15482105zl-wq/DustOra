package com.kingzcheung.xime.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.twotone.Devices
import androidx.compose.material.icons.twotone.Sms
import androidx.compose.material3.MaterialTheme
import com.kingzcheung.xime.ui.i18n.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.kingzcheung.xime.settings.SettingsPreferences

@Composable
/** [inSection] false：只画两行，放进调用方自己的分组（剪贴板页的「隐私」）。 */
internal fun VerificationCodeSettings(inSection: Boolean = true) {
    val context = LocalContext.current
    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
    var enabled by remember { mutableStateOf(SettingsPreferences.isSmsCodeEnabled(context) && hasPermission()) }
    var denied by rememberSaveable { mutableStateOf(false) }
    var status by remember { mutableStateOf(com.kingzcheung.xime.clipboard.SmsCodeInbox.status(context)) }
    // 「验证码发到其他设备」：老用户以前打开过、后来入口被拿掉，开关还开着照样发（VerificationCodeRelay
    // 一直按 sms_code_sync_enabled 发）。这里把开关放回来，老用户能亲手关掉。
    var sendEnabled by remember { mutableStateOf(SettingsPreferences.isSmsCodeSyncEnabled(context)) }
    var delivery by remember { mutableStateOf(com.kingzcheung.xime.clipboard.sync.VerificationCodeRelay.status(context)) }
    fun syncOn() = SettingsPreferences.isClipboardSyncEnabled(context) &&
        SettingsPreferences.getClipboardSyncPluginId(context) ==
            com.kingzcheung.xime.clipboard.sync.WindowsDevices.ID
    var syncEnabled by remember { mutableStateOf(syncOn()) }
    fun setEnabled(value: Boolean) {
        SettingsPreferences.setSmsCodeEnabled(context, value)
        enabled = value
        // 关开关马上清掉已复制的验证码，不等 10 分钟到期。
        if (!value) com.kingzcheung.xime.clipboard.ClipboardManager.getInstance(context).clearVerificationCode()
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        setEnabled(granted)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        status = com.kingzcheung.xime.clipboard.SmsCodeInbox.status(context)
        sendEnabled = SettingsPreferences.isSmsCodeSyncEnabled(context)
        syncEnabled = syncOn()
        delivery = com.kingzcheung.xime.clipboard.sync.VerificationCodeRelay.status(context)
        val granted = hasPermission()
        if (denied && granted) {
            // The user requested this feature, then granted access in system settings.
            denied = false
            setEnabled(true)
        } else {
            enabled = granted && SettingsPreferences.isSmsCodeEnabled(context)
        }
    }
    val sendLock = verificationCodeSendLock(enabled, syncEnabled)
    val sendStatus = if (sendEnabled && sendLock != null)
        listOf("开关还开着，但现在没在发：$sendLock。不想发了，把上面这个开关关掉。")
    else verificationCodeSendStatus(enabled, sendEnabled, syncEnabled, delivery)
    VerificationCodeSettingsCard(enabled, denied, receiveStatus = verificationCodeReceiveStatus(enabled, status),
        inSection = inSection,
        sendEnabled = sendEnabled,
        sendLock = verificationCodeSendToggleLock(sendEnabled, enabled, syncEnabled),
        sendStatus = sendStatus,
        onSendToggle = { checked ->
            sendEnabled = checked
            SettingsPreferences.setSmsCodeSyncEnabled(context, checked)
        },
        onToggle = { checked ->
            denied = false
            if (checked && !hasPermission()) launcher.launch(Manifest.permission.RECEIVE_SMS)
            else setEnabled(checked)
        })
}

/**
 * 开着时告诉用户短信到没到 CyIME（只看时间，不看内容）。收不到时最常见的是系统自己的「验证码保护」把验证码短信截下了，
 * 第三方应用（含输入法）收不到；这只能用户自己去系统里关，我们绕不过去，也不该绕（用户 12-08「不太稳定」）。
 */
internal fun verificationCodeReceiveStatus(enabled: Boolean, status: com.kingzcheung.xime.clipboard.SmsCodeInbox.Status,
    format: (Long) -> String = { java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) }): List<String> {
    if (!enabled) return emptyList()
    if (status.lastSmsAt <= 0L) return listOf(SMS_NOT_RECEIVED, SMS_BLOCKED_HINT)
    val last = if (status.lastCodeAt == status.lastSmsAt) "最近收到短信：${format(status.lastSmsAt)}，认出了验证码"
        else "最近收到短信：${format(status.lastSmsAt)}，里面没认出验证码"
    return if (status.lastCodeAt > 0L && status.lastCodeAt != status.lastSmsAt) listOf(last, "最近认出验证码：${format(status.lastCodeAt)}")
        else listOf(last)
}

internal const val SMS_NOT_RECEIVED = "开启后还没收到过新短信。"
internal const val SMS_BLOCKED_HINT = "收到验证码短信后这里没有变化，就是短信没送到 DustOra：多半是系统的「验证码保护」拦下了" +
    "（小米、华为、荣耀、OPPO、vivo 等默认开着），在系统短信或隐私设置里关掉它。"

/**
 * 「验证码发到其他设备」开关能不能拨：已经开着的永远能关（老用户就是来关它的，
 * 哪怕验证码或同步已经关了也不许锁住）；没开的，缺前提时锁住并说明缺哪个。
 */
internal fun verificationCodeSendToggleLock(sendOn: Boolean, smsCodeOn: Boolean, syncOn: Boolean): String? =
    if (sendOn) null else verificationCodeSendLock(smsCodeOn, syncOn)

/** 「验证码发到其他设备」要先有验证码、先连着设备同步；缺哪个就锁住并说明。 */
internal fun verificationCodeSendLock(smsCodeOn: Boolean, syncOn: Boolean): String? = when {
    !smsCodeOn -> "需先打开「新短信验证码自动复制」"
    !syncOn -> "需先在「剪贴板同步」里打开同步"
    else -> null
}

internal fun verificationCodeSendStatus(
    smsCodeOn: Boolean,
    sendOn: Boolean,
    syncOn: Boolean,
    delivery: com.kingzcheung.xime.clipboard.sync.VerificationCodeRelay.DeliveryStatus,
    format: (Long) -> String = { java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it)) },
): List<String> {
    if (!smsCodeOn || !sendOn || !syncOn) return emptyList()
    if (delivery.at <= 0L) return listOf("开启后还没有发送过验证码（仅通过局域网直连发送，不经网盘）。")
    return if (delivery.delivered) listOf("最近发送验证码：${format(delivery.at)}，已发到其他设备")
    else listOf("最近发送验证码失败（${format(delivery.at)}）：${delivery.reason.ifBlank { "未能连上对端设备" }}")
}

@Composable
internal fun VerificationCodeSettingsCard(enabled: Boolean, denied: Boolean, receiveStatus: List<String> = emptyList(),
    inSection: Boolean = true,
    sendEnabled: Boolean = false,
    sendLock: String? = null,
    sendStatus: List<String> = emptyList(),
    onSendToggle: (Boolean) -> Unit = {},
    onToggle: (Boolean) -> Unit) {
    if (inSection) SettingsSection(title = "验证码", content = {
        VerificationCodeRows(enabled, denied, receiveStatus, sendEnabled, sendLock, sendStatus, onSendToggle, onToggle)
    }) else VerificationCodeRows(enabled, denied, receiveStatus, sendEnabled, sendLock, sendStatus, onSendToggle, onToggle)
}

@Composable
private fun VerificationCodeRows(enabled: Boolean, denied: Boolean, receiveStatus: List<String>,
    sendEnabled: Boolean, sendLock: String?, sendStatus: List<String>,
    onSendToggle: (Boolean) -> Unit, onToggle: (Boolean) -> Unit) {
        Column {
            SettingsToggleItem(Icons.TwoTone.Sms, "新短信验证码自动复制",
                "只认新短信里带「验证码」等关键词附近的 4–8 位纯数字（123-456 这类分隔写法会去掉分隔），无关键词的普通数字不认；不读历史短信、不进剪贴板历史，10 分钟后删除，关开关马上清掉已复制的",
                enabled, onToggle)
            for (line in receiveStatus) Text(line, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (denied) Text("未获得短信权限。请在系统设置 → 应用 → DustOra → 权限里允许接收短信，再回到这里。",
                modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
            SettingsToggleItem(Icons.TwoTone.Devices, "验证码发到其他设备",
                "新短信验证码也发到已配对的电脑、手机、平板，只走同一 Wi-Fi，不经网盘",
                sendEnabled, onSendToggle, lockMessage = sendLock)
            for (line in sendStatus) Text(line, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
}
