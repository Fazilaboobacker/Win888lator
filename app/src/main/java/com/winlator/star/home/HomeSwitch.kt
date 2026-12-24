package com.winlator.star.home

import android.app.Activity
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.winlator.star.ui.simple.L
import com.winlator.star.ui.simple.LabDialog
import com.winlator.star.ui.simple.LabToolRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The switch's question is asked from one place ([HomeSwitchHost]), whichever bar holds the button. */
object HomeSwitch {
    internal var open by mutableStateOf(false)
    fun show() { open = true }
}

/** The power button at the top of the app: the accent colour while the app is the phone's home screen. */
@Composable
fun HomeSwitchButton(size: Dp = 40.dp, icon: Dp = 24.dp, off: Color = MaterialTheme.colorScheme.onSurfaceVariant, dpad: Boolean = true, modifier: Modifier = Modifier) {
    val on by HomeLauncher.isHome.collectAsState()
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(size).clip(CircleShape)
            .then(if (dpad) Modifier else Modifier.focusProperties { canFocus = false })
            .clickable { HomeSwitch.show() },
    ) {
        Icon(Icons.Filled.PowerSettingsNew, contentDescription = L("Home screen"), tint = if (on) MaterialTheme.colorScheme.primary else off, modifier = Modifier.size(icon))
    }
}

/** The switch's pop-up, and the one time the app offers itself as home. Once in the main screen. */
@Composable
fun HomeSwitchHost(mayAsk: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val on by HomeLauncher.isHome.collectAsState()
    val unlock by HomeLauncher.onUnlock.collectAsState()
    var askedAt by remember { mutableStateOf(0L) }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { HomeLauncher.settle(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        HomeLauncher.settle(context)
        // After "don't ask again" Android answers no at once, without showing anything: open its list instead.
        if (r.resultCode != Activity.RESULT_OK && SystemClock.elapsedRealtime() - askedAt < 700) runCatching { settings.launch(HomeLauncher.settingsIntent()) }
    }
    fun request() {
        scope.launch {
            HomeLauncher.prepare(context)
            // Android needs a moment to see the activity that was just switched on.
            delay(400)
            askedAt = SystemClock.elapsedRealtime()
            runCatching { ask.launch(HomeLauncher.askIntent(context)) }.onFailure { runCatching { settings.launch(HomeLauncher.settingsIntent()) } }
        }
    }
    LaunchedEffect(mayAsk) {
        if (!mayAsk || !HomeLauncher.shouldAsk(context)) return@LaunchedEffect
        // Not on top of the first start's own questions.
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) return@LaunchedEffect
        delay(1200)
        HomeLauncher.asked(context)
        request()
    }
    if (!HomeSwitch.open) return
    val close = { HomeSwitch.open = false }
    val phone = remember { HomeLauncher.phoneHomeName(context) }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(120); runCatching { first.requestFocus() } }
    LabDialog(L("Home screen"), close) {
        LabToolRow(
            L("Win888lator is the home screen"),
            if (on) L("Off: %1\$s is home again, now and after a restart", phone) else L("On: opens after a restart and with the home button. Android asks you once."),
            toggle = on, requester = first,
        ) {
            close()
            if (on) HomeLauncher.switchOff(context) else request()
        }
        if (on) {
            LabToolRow(L("Open when I unlock the phone"), L("Whatever was open before"), toggle = unlock) { HomeLauncher.setOnUnlock(context, !unlock) }
        }
        LabToolRow(L("Lock screen"), L("Your own lock screen: qylock themes, swipe, circle or a controller button")) { close(); com.winlator.star.lock.LockSettingsActivity.open(context) }
        LabToolRow(L("Open %1\$s once", phone), if (on) L("The home button comes back here") else null) { close(); HomeLauncher.openPhoneHome(context) }
    }
}
