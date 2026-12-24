package com.winlator.star.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import com.winlator.star.androidgames.AndroidGames
import com.winlator.star.container.ContainerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.Collator

/**
 * Every app on the phone, as its launcher lists them: one entry per icon (an app can have several), the work profile's
 * too. Kept up to date while the app runs. Favourites and hidden apps are the user's own marks, only in this app.
 */
internal object PhoneApps {
    private const val TAG = "PhoneApps"
    private const val PREFS = "phone_apps"

    class App(val key: String, val label: String, val component: ComponentName, val user: UserHandle, val info: LauncherActivityInfo, val isGame: Boolean, val system: Boolean, val work: Boolean) {
        val pkg: String get() = component.packageName
    }

    /** [apps] is null until the list was read for the first time. */
    data class State(val apps: List<App>? = null, val favourites: List<String> = emptyList(), val hidden: Set<String> = emptySet())

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    private val reading = Any()

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun launcher(c: Context) = c.applicationContext.getSystemService(LauncherApps::class.java)

    /** Call from the main thread; does its work off it. */
    fun start(c: Context) {
        val app = c.applicationContext
        if (started) return
        started = true
        val p = prefs(app)
        _state.value = State(favourites = p.getString("favourites", "").orEmpty().split('\n').filter { it.isNotEmpty() }, hidden = p.getStringSet("hidden", emptySet()).orEmpty().toSet())
        runCatching {
            launcher(app)?.registerCallback(object : LauncherApps.Callback() {
                override fun onPackageRemoved(n: String, u: UserHandle) = reload(app)
                override fun onPackageAdded(n: String, u: UserHandle) = reload(app)
                override fun onPackageChanged(n: String, u: UserHandle) { icons.evictAll(); reload(app) }
                override fun onPackagesAvailable(n: Array<out String>, u: UserHandle, r: Boolean) = reload(app)
                override fun onPackagesUnavailable(n: Array<out String>, u: UserHandle, r: Boolean) = reload(app)
            }, Handler(Looper.getMainLooper()))
        }.onFailure { Log.w(TAG, "no news about installed apps", it) }
        reload(app)
    }

    private fun reload(app: Context) { scope.launch { synchronized(reading) { val l = read(app); _state.update { it.copy(apps = l) } } } }

    private fun read(app: Context): List<App> {
        val la = launcher(app) ?: return emptyList()
        val users = app.getSystemService(UserManager::class.java)
        val me = Process.myUserHandle()
        val order = Collator.getInstance()
        val profiles = runCatching { la.profiles }.getOrNull().orEmpty().ifEmpty { listOf(me) }
        return profiles.flatMap { u ->
            val serial = users?.getSerialNumberForUser(u) ?: 0L
            runCatching { la.getActivityList(null, u) }.onFailure { Log.w(TAG, "no list for $u", it) }.getOrDefault(emptyList())
                .filter { it.componentName.packageName != app.packageName }
                .map { i ->
                    val name = runCatching { i.label?.toString() }.getOrNull()?.trim().orEmpty()
                    App(
                        i.componentName.flattenToShortString() + "#" + serial, name.ifEmpty { i.componentName.packageName }, i.componentName, u, i,
                        AndroidGames.isGame(i.applicationInfo), i.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0, u != me,
                    )
                }
        }.distinctBy { it.key }.sortedWith { a, b -> order.compare(a.label, b.label) }
    }

    /** Favourites first in the order they were added, then the rest A to Z. Hidden ones only when [all]; a search looks at every app. */
    fun arrange(s: State, query: String, all: Boolean): Pair<List<App>, List<App>> {
        val apps = s.apps.orEmpty()
        val q = query.trim()
        if (q.isNotEmpty()) {
            val hits = apps.filter { it.label.contains(q, true) || it.pkg.contains(q, true) }
            return emptyList<App>() to hits.sortedBy { if (it.label.startsWith(q, true)) 0 else if (it.label.contains(q, true)) 1 else 2 }
        }
        val seen = if (all) apps else apps.filter { it.key !in s.hidden }
        val fav = s.favourites.mapNotNull { k -> seen.firstOrNull { it.key == k } }
        val marked = fav.mapTo(HashSet()) { it.key }
        return fav to seen.filter { it.key !in marked }
    }

    fun toggleFavourite(c: Context, a: App) {
        _state.update { s -> s.copy(favourites = if (a.key in s.favourites) s.favourites - a.key else s.favourites + a.key) }
        prefs(c).edit().putString("favourites", _state.value.favourites.joinToString("\n")).apply()
    }

    fun toggleHidden(c: Context, a: App) {
        _state.update { s -> s.copy(hidden = if (a.key in s.hidden) s.hidden - a.key else s.hidden + a.key) }
        prefs(c).edit().putStringSet("hidden", _state.value.hidden).apply()
    }

    fun open(c: Context, a: App): Boolean = runCatching { launcher(c)!!.startMainActivity(a.component, a.user, null, null) }
        .onFailure { Log.w(TAG, "could not open ${a.component}", it) }.isSuccess

    fun details(c: Context, a: App): Boolean = runCatching { launcher(c)!!.startAppDetailsActivity(a.component, a.user, null, null) }.isSuccess

    /** Android asks before it removes anything. */
    @Suppress("DEPRECATION")
    fun uninstall(c: Context, a: App): Boolean = runCatching {
        c.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")).putExtra(Intent.EXTRA_USER, a.user).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    /** Puts it in the Games list too, as "Add Android game" does. Blocking. False when it is there already or could not be written. */
    fun addToGames(c: Context, a: App): Boolean {
        val m = ContainerManager(c.applicationContext)
        if (a.pkg in AndroidGames.addedPackages(m.loadShortcuts())) return false
        return AndroidGames.addToShortcuts(c.applicationContext, m.androidGamesContainer, AndroidGames.InstalledApp(a.pkg, a.label, a.component.className, a.isGame)) != null
    }

    private val icons = object : LruCache<String, Bitmap>(24 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
    fun cachedIcon(a: App, px: Int): Bitmap? = icons.get(a.key + "@" + px)

    /** Blocking. */
    fun icon(a: App, px: Int): Bitmap? {
        cachedIcon(a, px)?.let { return it }
        return runCatching { a.info.getBadgedIcon(0).toBitmap(px, px, Bitmap.Config.ARGB_8888) }.getOrNull()?.also { icons.put(a.key + "@" + px, it) }
    }
}
