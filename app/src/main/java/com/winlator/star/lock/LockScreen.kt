package com.winlator.star.lock

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.KeyEvent
import com.winlator.star.home.HomeLauncher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.lang.ref.WeakReference

/** What the user chose for the lock screen. */
internal data class LockConfig(
    val on: Boolean = false,
    val swipe: Boolean = true,
    val circle: LockRules.Circle = LockRules.Circle.HOLD,
    /** The controller button that opens it, 0 for none. */
    val key: Int = KeyEvent.KEYCODE_BUTTON_A,
    val theme: String = LockTheme.OWN.first().id,
    /** Where the clock goes instead of the theme's own place, or null. */
    val place: LockTheme.Place? = null,
    /** It switched itself off after failing several times. */
    val tripped: Boolean = false,
) {
    val swipeOn: Boolean get() = LockRules.swipeOn(swipe, circle)
}

/**
 * The app's own lock screen. It goes up when the screen turns off, on top of the phone's own lock, so it is what the
 * power button shows. It never sees the phone's PIN: opening it asks Android to open the phone's lock, and Android shows
 * its own PIN page when one is due. Only while the app is the home screen, since Android lets no other app do this.
 */
internal object LockScreen {
    private const val TAG = "LockScreen"
    private const val PREFS = "lock_screen"
    private const val K_FAILS = "fails"

    private lateinit var app: Application
    private val ui = Handler(Looper.getMainLooper())
    private val _config = MutableStateFlow(LockConfig())
    val config: StateFlow<LockConfig> = _config

    /** From the screen going off until it was opened. */
    @Volatile var locked = false
        private set
    private var shown: WeakReference<LockActivity>? = null
    /** Which way up the phone was held last ([LockActivity]). */
    var turned = false
    /** The lock screen that was asked for is there. */
    private var came = false
    /** Android refused to show it ([HomeLauncher.settle]). */
    private var refused = false
    private val check = Runnable {
        if (!locked || came || there()) return@Runnable
        Log.w(TAG, "Android did not show the lock screen")
        locked = false
        refused = true
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun keyguard() = app.getSystemService(KeyguardManager::class.java)

    fun init(application: Application) {
        app = application
        val p = prefs()
        _config.value = LockConfig(
            on = p.getBoolean("on", false),
            swipe = p.getBoolean("swipe", true),
            circle = LockRules.Circle.values().firstOrNull { it.name == p.getString("circle", null) } ?: LockRules.Circle.HOLD,
            key = p.getInt("key", KeyEvent.KEYCODE_BUTTON_A),
            theme = p.getString("theme", null) ?: LockTheme.OWN.first().id,
            place = LockTheme.Place.values().firstOrNull { it.name == p.getString("place", null) },
            tripped = p.getBoolean("tripped", false),
        )
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> screenOff()
                    Intent.ACTION_USER_PRESENT -> if (LockRules.openedByPhone(locked, keyguard()?.isDeviceSecure == true)) opened(quick = true)
                    // Home or Recents while it is up: it comes back in front.
                    Intent.ACTION_CLOSE_SYSTEM_DIALOGS -> if (locked && i.getStringExtra("reason") in setOf("homekey", "recentapps")) ui.postDelayed({ if (locked && awake()) show() }, 250)
                }
            }
        }
        app.registerReceiver(receiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            @Suppress("DEPRECATION") addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
            priority = IntentFilter.SYSTEM_HIGH_PRIORITY - 1
        })
    }

    fun set(change: (LockConfig) -> LockConfig) {
        val c = change(_config.value).let { if (it.on && !_config.value.on) it.copy(tripped = false) else it }
        _config.value = c
        prefs().edit().putBoolean("on", c.on).putBoolean("swipe", c.swipe).putString("circle", c.circle.name).putInt("key", c.key)
            .putString("theme", c.theme).putString("place", c.place?.name).putBoolean("tripped", c.tripped).apply()
        if (!c.on && locked) opened(quick = true)
    }

    private fun awake() = app.getSystemService(PowerManager::class.java)?.isInteractive == true

    private fun screenOff() {
        HomeLauncher.refresh()
        // The screen also goes off at the ear during a call.
        val call = (app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.mode ?: AudioManager.MODE_NORMAL
        if (!LockRules.show(_config.value.on, HomeLauncher.isHome.value, call != AudioManager.MODE_NORMAL)) return
        if (prefs().getInt(K_FAILS, 0) >= LockRules.MAX_FAILS) {
            Log.w(TAG, "failed ${LockRules.MAX_FAILS} times in a row, switching off")
            prefs().edit().putInt(K_FAILS, 0).apply()
            set { it.copy(on = false, tripped = true) }
            return
        }
        locked = true
        Log.i(TAG, "screen off: lock screen up")
        came = false
        show()
        ui.removeCallbacks(check)
        ui.postDelayed(check, 4000)
    }

    /** It exists or is on its way: a phone busy with a game takes a while, which is not a refusal. */
    private fun there(): Boolean = shown?.get()?.let { !it.isFinishing && !it.isDestroyed } == true || runCatching {
        // An earlier one that is gone stays in Android's list for a while, with nothing in it.
        app.getSystemService(ActivityManager::class.java).appTasks.any { t -> t.taskInfo?.let { it.numActivities > 0 && it.baseIntent?.component?.className == LockActivity::class.java.name } == true }
    }.getOrDefault(true)

    /** Puts the lock screen in front. */
    fun show() {
        runCatching {
            app.startActivity(Intent(app, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
        }.onFailure { Log.w(TAG, "could not show the lock screen", it); locked = false }
    }

    /** From the settings: the same screen, without locking anything. */
    fun preview(a: Activity) = a.startActivity(Intent(a, LockActivity::class.java).putExtra(LockActivity.EXTRA_PREVIEW, true))

    fun attach(a: LockActivity) { shown = WeakReference(a); came = true }

    /** After a refusal, as soon as a page of the app is on screen again. */
    fun repair(a: Activity) {
        if (!refused || locked) return
        refused = false
        HomeLauncher.settle(a)
    }

    /** The way in is free. [quick]: the phone opened itself (finger or PIN), so ours goes without an animation. */
    fun opened(quick: Boolean) {
        if (!locked) return
        locked = false
        Log.i(TAG, if (quick) "opened by the phone" else "opened")
        shown?.get()?.leave(quick)
        // What was open before (a game) comes back first; the library only opens when nothing of the app did.
        ui.postDelayed({ HomeLauncher.afterLock() }, 700)
    }

    // ── a guard against a lock screen that keeps crashing ──

    fun trying() = prefs().edit().putInt(K_FAILS, prefs().getInt(K_FAILS, 0) + 1).commit()
    fun works() { if (prefs().getInt(K_FAILS, 0) != 0) prefs().edit().putInt(K_FAILS, 0).apply() }

    /** Whether this is the app's main process; its helpers must not put a second lock screen up. */
    fun mainProcess(a: Application): Boolean = Build.VERSION.SDK_INT < 28 || Application.getProcessName() == a.packageName
}
