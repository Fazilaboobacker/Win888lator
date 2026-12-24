package com.winlator.star.home

import android.app.Activity
import android.app.Application
import android.app.role.RoleManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.winlator.star.MainActivity
import com.winlator.star.WaylandDisplayActivity
import com.winlator.star.XServerDisplayActivity
import com.winlator.star.lock.LockActivity
import com.winlator.star.lock.LockScreen
import com.winlator.star.steamclient.SteamClientActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The app as the phone's home screen: [HomeActivity] holds Android's HOME role and opens the app; switching that one
 * activity off gives the phone's own launcher its place back. Android asks the user once before an app may become home,
 * so this can offer it but never take it.
 */
object HomeLauncher {
    private const val TAG = "HomeLauncher"
    private const val PREFS = "home_launcher"
    private const val K_ASKED = "asked"
    private const val K_UNLOCK = "open_on_unlock"
    private const val K_PHONE_HOME = "phone_home"

    private lateinit var app: Application
    private val _isHome = MutableStateFlow(false)
    /** True while this app is the home screen. */
    val isHome: StateFlow<Boolean> = _isHome
    private val _onUnlock = MutableStateFlow(true)
    /** Open the app when the phone is unlocked, whatever was open before. */
    val onUnlock: StateFlow<Boolean> = _onUnlock

    private val games = HashSet<Activity>()
    private var visible = 0
    private var top: Class<*>? = null

    /** A game (or the Steam screen) is open, in front or behind. */
    val gameOpen: Boolean get() = games.any { !it.isFinishing }
    /** Pressing Home on the app's own main screen, rather than on a page over it. */
    val mainOnTop: Boolean get() = top == MainActivity::class.java

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun self(c: Context) = ComponentName(c, HomeActivity::class.java)

    fun init(application: Application) {
        app = application
        _onUnlock.value = prefs(app).getBoolean(K_UNLOCK, true)
        refresh()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            /** The app's own pages, not the two that only stand in front of them. */
            private fun isPage(a: Activity) = a !is HomeActivity && a !is LockActivity
            private fun isGame(a: Activity) = a is XServerDisplayActivity || a is WaylandDisplayActivity || a is SteamClientActivity
            override fun onActivityCreated(a: Activity, b: Bundle?) { if (isGame(a)) games.add(a) }
            override fun onActivityStarted(a: Activity) { if (isPage(a)) visible++ }
            override fun onActivityResumed(a: Activity) { if (isPage(a)) top = a.javaClass; if (a is HomeActivity || a is MainActivity) refresh(); if (isPage(a) && !isGame(a)) LockScreen.repair(a) }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) { if (isPage(a)) visible = (visible - 1).coerceAtLeast(0) }
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) { games.remove(a) }
        })
        // Only a running app hears an unlock; Android keeps the home app running.
        val unlock = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { Handler(Looper.getMainLooper()).postDelayed(::unlocked, UNLOCK_WAIT_MS) }
        }
        app.registerReceiver(unlock, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    /** What was on screen comes back first; then the app comes to the front unless it is there already. */
    private fun unlocked() {
        refresh()
        // Our own lock screen is still up: it says when it is open ([afterLock]).
        if (LockScreen.locked) return
        if (!_isHome.value || !_onUnlock.value || visible > 0) return
        val call = (app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.mode ?: AudioManager.MODE_NORMAL
        if (call != AudioManager.MODE_NORMAL) return
        library = LockScreen.config.value.on
        // Android lets the home app do this from the background.
        runCatching { app.startActivity(homeIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.w(TAG, "could not open after the unlock", it) }
    }

    /**
     * Shows the home page for a moment and comes straight back to what is on screen. Being chosen as home is not enough for
     * Android to let the app open its lock screen from the background: its home page must also be the last one shown. Call it
     * while the app is on screen.
     */
    internal fun settle(c: Context) {
        refresh()
        if (!_isHome.value) return
        runCatching { c.startActivity(homeIntent().putExtra(HomeActivity.EXTRA_QUIET, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)) }
            .onFailure { Log.w(TAG, "could not settle as home", it) }
    }

    /** The app's own lock screen was opened. */
    internal fun afterLock() = unlocked()

    private var library = false
    /** True once after an unlock that ends in the library. */
    internal fun takeLibrary(): Boolean = library.also { library = false }

    fun setOnUnlock(c: Context, on: Boolean) {
        _onUnlock.value = on
        prefs(c).edit().putBoolean(K_UNLOCK, on).apply()
    }

    fun refresh() {
        val home = currentHome(app)
        _isHome.value = home == app.packageName
        if (home != null && home != app.packageName && home != "android") prefs(app).edit().putString(K_PHONE_HOME, home).apply()
    }

    /**
     * What the home button sends. Only a page opened by this, without naming the page, counts as "home" for Android; opened
     * by its name, HomeActivity is a page like any other, and its app gets none of the home app's rights.
     */
    private fun homeIntent() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    private fun currentHome(c: Context): String? =
        c.packageManager.resolveActivity(homeIntent(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

    /** The phone's own launcher: the one in use before, else the first one that came with the phone. */
    private fun phoneHome(c: Context): ComponentName? {
        val all = c.packageManager.queryIntentActivities(homeIntent(), 0).map { it.activityInfo }
            // Android's stand-in while the phone starts lives in the Settings app.
            .filter { it.packageName != c.packageName && it.packageName != "com.android.settings" }
        val saved = prefs(c).getString(K_PHONE_HOME, null)
        val pick = all.firstOrNull { it.packageName == saved }
            ?: all.firstOrNull { it.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 } ?: all.firstOrNull()
        return pick?.let { ComponentName(it.packageName, it.name) }
    }

    fun phoneHomeName(c: Context): String = phoneHome(c)?.let { n ->
        runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(n.packageName, 0)).toString() }.getOrNull()
    } ?: "Sony launcher"

    /** Opens the phone's own launcher. The home button still comes back here while this app is home. */
    fun openPhoneHome(c: Context): Boolean {
        val n = phoneHome(c) ?: return false
        return runCatching { c.startActivity(homeIntent().setComponent(n).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Log.w(TAG, "could not open $n", it) }.isSuccess
    }

    /** Gives the home screen back to the phone's own launcher and opens it. False when the phone has none (it stays as it was). */
    fun switchOff(c: Context): Boolean {
        if (phoneHome(c) == null) return false
        enable(c, false)
        _isHome.value = false
        openPhoneHome(c)
        return true
    }

    /** Makes the app available as home again; Android then asks the user ([askIntents]). */
    fun prepare(c: Context) = enable(c, true)

    private fun enable(c: Context, on: Boolean) = c.packageManager.setComponentEnabledSetting(
        self(c),
        if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP,
    )

    /** Android's own question, or its page with the list of home apps. */
    fun askIntent(c: Context): Intent {
        if (Build.VERSION.SDK_INT >= 29) {
            val roles = c.getSystemService(RoleManager::class.java)
            if (roles?.isRoleAvailable(RoleManager.ROLE_HOME) == true && !roles.isRoleHeld(RoleManager.ROLE_HOME)) return roles.createRequestRoleIntent(RoleManager.ROLE_HOME)
        }
        return settingsIntent()
    }

    fun settingsIntent(): Intent = Intent(Settings.ACTION_HOME_SETTINGS)

    /** Asked by itself once; after that only through the switch. */
    fun shouldAsk(c: Context): Boolean = !prefs(c).getBoolean(K_ASKED, false) && !_isHome.value
    fun asked(c: Context) = prefs(c).edit().putBoolean(K_ASKED, true).apply()

    private const val UNLOCK_WAIT_MS = 500L
}
