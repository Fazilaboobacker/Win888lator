package com.winlator.star.home

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.winlator.star.MainActivity
import com.winlator.star.lock.LockScreen
import com.winlator.star.ui.simple.L
import com.winlator.star.ui.simple.LabToolRow
import com.winlator.star.ui.theme.WinlatorTheme

/**
 * What Android opens for the home button and after a restart. It opens the app in the app's own task, so games, stores
 * and the recent apps list work as they do from the icon. It only shows something itself when opening the app would be
 * wrong: a game is still open, or the app keeps closing right after it was opened.
 */
class HomeActivity : ComponentActivity() {
    private val page = mutableStateOf(Page.NONE)
    private var fresh = true
    /** Only here to be seen by Android ([HomeLauncher.settle]): everything stays as it was. */
    private var quiet = false

    private enum class Page { NONE, GAME, TROUBLE }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        quiet = savedInstanceState == null && intent.getBooleanExtra(EXTRA_QUIET, false)
        // Home is the last page there is.
        onBackPressedDispatcher.addCallback(this) {}
        setContent {
            WinlatorTheme {
                Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                    val p = page.value
                    if (p != Page.NONE) Column(Modifier.widthIn(max = 460.dp).padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val first = remember { FocusRequester() }
                        LaunchedEffect(p) { runCatching { first.requestFocus() } }
                        Text(
                            if (p == Page.GAME) L("A game is still open") else L("Win888lator closed several times"),
                            color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        )
                        if (p == Page.TROUBLE) Text(L("You can try again or go back to the phone's own launcher."), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                        LabToolRow(if (p == Page.GAME) L("Back to the game") else L("Open Win888lator"), requester = first) { clearStarts(); openApp() }
                        LabToolRow(L("Open %1\$s", HomeLauncher.phoneHomeName(this@HomeActivity)), L("The home button comes back here")) { HomeLauncher.openPhoneHome(this@HomeActivity) }
                        LabToolRow(L("Use %1\$s as home again", HomeLauncher.phoneHomeName(this@HomeActivity)), L("Turn it back on with the power button in Win888lator")) { HomeLauncher.switchOff(this@HomeActivity) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        fresh = true
        quiet = intent.getBooleanExtra(EXTRA_QUIET, false)
    }

    override fun onResume() {
        super.onResume()
        // The home button does not get past the lock screen.
        if (LockScreen.locked) { page.value = Page.NONE; LockScreen.show(); return }
        when {
            quiet -> { page.value = Page.NONE; quiet = false; fresh = false; openApp() }
            HomeLauncher.gameOpen -> { HomeLauncher.takeLibrary(); page.value = Page.GAME }
            tooManyStarts() -> page.value = Page.TROUBLE
            else -> { page.value = Page.NONE; openApp() }
        }
        fresh = false
    }

    private fun openApp() {
        // As the app's icon does it: an open task comes to the front as it was left.
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        // The home button on the app's own screen goes to its first page.
        if (HomeLauncher.takeLibrary()) MainActivity.goLibrary?.invoke()
        else if (fresh && HomeLauncher.mainOnTop && !HomeLauncher.gameOpen) MainActivity.goHome?.invoke()
        if (fresh) com.winlator.star.apps.AppsActivity.close()
        startActivity(i)
    }

    // ── a guard against a loop: the app closes, Android opens home, home opens the app ... ──

    private fun prefs() = getSharedPreferences("home_starts", Context.MODE_PRIVATE)

    /** Three starts of the app within half a minute, none of which stayed open for [STABLE_MS]. */
    private fun tooManyStarts(): Boolean {
        if (HomeLauncher.mainOnTop) return false
        val now = SystemClock.elapsedRealtime()
        val before = prefs().getString("t", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }.filter { it <= now && now - it < 30_000 }
        if (before.size >= 3) return true
        prefs().edit().putString("t", (before + now).joinToString(",")).commit()
        val app = applicationContext
        Handler(Looper.getMainLooper()).postDelayed({ app.getSharedPreferences("home_starts", Context.MODE_PRIVATE).edit().clear().apply() }, STABLE_MS)
        return false
    }

    private fun clearStarts() { prefs().edit().clear().apply() }

    internal companion object {
        const val EXTRA_QUIET = "quiet"
        private const val STABLE_MS = 8_000L
    }
}
