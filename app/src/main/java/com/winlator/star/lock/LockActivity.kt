package com.winlator.star.lock

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * The lock screen itself: over the phone's own lock, always in landscape. See [LockScreen].
 *
 * The page stays in the phone's own orientation, like the phone's PIN page, and only draws sideways ([Sideways]). Asking
 * Android to turn the screen would turn it at every step (lock screen, PIN page, lock screen, game) while the phone is
 * busiest, and the first Android 13 never takes a touch or key again when its own interface answers a turn too late.
 */
class LockActivity : ComponentActivity() {
    private val ui = Handler(Looper.getMainLooper())
    private val awake = mutableStateOf(false)
    private val dimmed = mutableStateOf(false)
    /** Raised when the PIN page was closed without a PIN: the swiped-away picture comes back. */
    private val again = mutableIntStateOf(0)
    private var preview = false
    private var opening = false
    private var axis = 0
    /** Held with its left side up: the picture is the other way round. */
    private val turned = mutableStateOf(false)
    private val tilt by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) { turned.value = LockRules.turned(degrees, turned.value) }
        }
    }

    private val dim = Runnable { dimmed.value = true; brightness(0.02f) }
    private val healthy = Runnable { LockScreen.works() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preview = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        // Android brought back an old one that has nothing to lock.
        if (!preview && !LockScreen.locked) { finish(); return }
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (!preview) LockScreen.attach(this)
        onBackPressedDispatcher.addCallback(this) { if (preview) finish() }
        turned.value = LockScreen.turned
        setContent {
            val cfg by LockScreen.config.collectAsState()
            val look = remember(cfg.theme) { LockThemes.find(this, cfg.theme) }
            Sideways(turned.value) {
                LockLive(look, cfg, playing = awake.value && !dimmed.value, again = again.intValue, onOpen = ::open, modifier = Modifier.fillMaxSize())
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        preview = intent.getBooleanExtra(EXTRA_PREVIEW, false)
        if (!preview) LockScreen.attach(this)
    }

    override fun onResume() {
        super.onResume()
        if (!preview && !LockScreen.locked) { finish(); return }
        awake.value = true
        tilt.enable()
        hideBars()
        touched()
        if (!preview) { LockScreen.trying(); ui.postDelayed(healthy, 1500) }
    }

    override fun onPause() {
        super.onPause()
        awake.value = false
        tilt.disable()
        LockScreen.turned = turned.value
        ui.removeCallbacks(dim)
        ui.removeCallbacks(healthy)
        // Leaving in the normal way counts as working too: a quick unlock, or the screen going off again.
        if (!preview) LockScreen.works()
    }

    override fun onStop() {
        super.onStop()
        opening = false
        again.intValue++
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    private fun hideBars() = WindowInsetsControllerCompat(window, window.decorView).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
    }

    // ── opening ──

    private fun open() {
        if (opening) return
        // Nothing is locked (any more): never keep anyone out.
        if (preview || !LockScreen.locked) { finish(); fade(); return }
        opening = true
        Log.i("LockScreen", "asked to open")
        val km = getSystemService(KeyguardManager::class.java)
        if (km == null || !km.isKeyguardLocked) { LockScreen.opened(quick = false); return }
        // The phone's own lock is still closed: Android opens it, or shows its own PIN page first.
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = LockScreen.opened(quick = true)
            override fun onDismissCancelled() = stay()
            override fun onDismissError() = stay()
        })
    }

    private fun stay() { opening = false; again.intValue++; touched() }

    /** Called by [LockScreen] once the way is free. */
    internal fun leave(quick: Boolean) {
        if (isFinishing) return
        finish()
        if (quick) @Suppress("DEPRECATION") overridePendingTransition(0, 0) else fade()
    }

    @Suppress("DEPRECATION")
    private fun fade() = overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)

    // ── keys, and dimming when nobody is there ──

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        touched()
        val key = LockScreen.config.value.key
        if (key != 0 && event.keyCode == key) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) open()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        val now = motionKey(ev)
        if (now != axis) {
            axis = now
            touched()
            if (now != 0 && now == LockScreen.config.value.key) { open(); return true }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) touched()
        return super.dispatchTouchEvent(ev)
    }

    private fun touched() {
        ui.removeCallbacks(dim)
        if (dimmed.value) { dimmed.value = false; brightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) }
        ui.postDelayed(dim, DIM_MS)
    }

    private fun brightness(v: Float) { window.attributes = window.attributes.apply { screenBrightness = v } }

    companion object {
        const val EXTRA_PREVIEW = "preview"
        /** The video stops and the picture goes dark when nobody touches it, until Android turns the screen off. */
        private const val DIM_MS = 20_000L

        /** The D-pad or trigger a stick event stands for, or 0. */
        fun motionKey(ev: MotionEvent): Int {
            if (ev.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK) return 0
            return LockRules.axisKey(
                ev.getAxisValue(MotionEvent.AXIS_HAT_X), ev.getAxisValue(MotionEvent.AXIS_HAT_Y),
                maxOf(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE)),
                maxOf(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS)),
            )
        }
    }
}
