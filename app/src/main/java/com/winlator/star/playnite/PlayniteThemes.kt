package com.winlator.star.playnite

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.Color
import com.winlator.star.contents.Downloader
import com.winlator.star.sound.UiSoundPacks
import com.winlator.star.ui.simple.L
import com.winlator.star.ui.theme.AppThemeState
import com.winlator.star.ui.theme.ThemePreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** The imported Playnite themes: `files/playnite_themes/<id>/`, each with what was read from it in `.read.json`. */
object PlayniteThemes {
    private const val TAG = "PlayniteThemes"
    private const val PREFS = "playnite_themes"
    private const val READ = ".read.json"
    /** Raised when the reader learns more, so themes already on the phone are read again. */
    private const val READ_VERSION = 1

    const val LAYOUT_AUTO = "auto"
    const val LAYOUT_ROW = "row"
    const val LAYOUT_GRID = "grid"

    class Installed(val id: String, val dir: File, val theme: PlayniteTheme) {
        fun file(rel: String?): File? = rel?.let { File(dir, it) }?.takeIf { it.isFile }
    }

    data class State(
        val themes: List<Installed> = emptyList(),
        val active: Installed? = null,
        val layout: String = LAYOUT_AUTO,
        val music: Boolean = false,
        val sounds: Boolean = true,
        val busy: Boolean = false,
        val progress: Float = 0f,
        /** Why the last import failed, or null. */
        val error: String? = null,
        val message: String? = null,
    ) {
        val row: Boolean get() = when (layout) { LAYOUT_ROW -> true; LAYOUT_GRID -> false; else -> active?.theme?.layout == PlayniteTheme.Layout.ROW }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun root(c: Context) = File(c.applicationContext.filesDir, "playnite_themes")

    /** Reads the active theme (a small file) so the first frame has its colours; the rest follow off the main thread. */
    fun init(c: Context) {
        val p = prefs(c)
        val active = p.getString("active", null)?.let { load(File(root(c), it), quick = true) }
        _state.value = State(active = active, themes = listOfNotNull(active), layout = p.getString("layout", LAYOUT_AUTO) ?: LAYOUT_AUTO, music = p.getBoolean("music", false), sounds = p.getBoolean("sounds", true))
        AppThemeState.setImported(active?.let { preset(it.theme) }, active?.theme?.light)
        scope.launch {
            val all = scan(c)
            withContext(Dispatchers.Main) {
                val id = prefs(c).getString("active", null)
                val a = all.firstOrNull { it.id == id }
                _state.update { it.copy(themes = all, active = a) }
                AppThemeState.setImported(a?.let { preset(it.theme) }, a?.theme?.light)
            }
        }
    }

    private fun scan(c: Context): List<Installed> =
        root(c).listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().mapNotNull { load(it, quick = false) }.sortedBy { it.theme.name.lowercase() }

    private fun load(dir: File, quick: Boolean): Installed? {
        val note = File(dir, READ)
        runCatching { fromJson(JSONObject(note.readText())) }.getOrNull()?.let { return Installed(dir.name, dir, it) }
        if (quick) return null
        val t = PlayniteTheme.read(dir) ?: return null
        runCatching { note.writeText(toJson(t).toString()) }
        return Installed(dir.name, dir, t)
    }

    // ── choosing ──

    /** Turns [t] on: the Lab style with the theme's home, colours and sounds. What was set before is kept for [off]. */
    fun use(c: Context, t: Installed) {
        val p = prefs(c)
        if (_state.value.active == null) {
            val s = UiSoundPacks.state.value
            p.edit().putString("before_style", AppThemeState.uiStyle.value).putBoolean("before_xmb", AppThemeState.deckXmbHome.value)
                .putBoolean("before_lab", AppThemeState.simpleHome.value).putBoolean("before_sounds", s.on).putString("before_pack", s.selected).apply()
        }
        p.edit().putString("active", t.id).apply()
        _state.update { it.copy(active = t) }
        AppThemeState.setImported(preset(t.theme), t.theme.light)
        AppThemeState.setDeckXmbHome(false)
        AppThemeState.setSimpleHome(true)
        AppThemeState.setUiStyle(AppThemeState.UI_STYLE_DECK)
        applySounds(c)
    }

    /** Back to the app's own look, as it was before the first theme. */
    fun off(c: Context) {
        val p = prefs(c)
        val had = _state.value.active != null
        release(c)
        if (!had) return
        restoreSounds(c)
        val deck = p.getString("before_style", AppThemeState.UI_STYLE_DECK) ?: AppThemeState.UI_STYLE_DECK
        AppThemeState.setDeckXmbHome(false)
        AppThemeState.setSimpleHome(p.getBoolean("before_lab", true))
        AppThemeState.setUiStyle(deck)
        if (p.getBoolean("before_xmb", false) && deck == AppThemeState.UI_STYLE_DECK) AppThemeState.setDeckXmbHome(true)
    }

    /** Only lets go of the theme (another colour preset was picked); the style and the sounds stay. */
    fun release(c: Context) {
        prefs(c).edit().remove("active").apply()
        _state.update { it.copy(active = null) }
        AppThemeState.setImported(null, null)
    }

    fun setLayout(c: Context, v: String) { prefs(c).edit().putString("layout", v).apply(); _state.update { it.copy(layout = v) } }
    fun setMusic(c: Context, on: Boolean) { prefs(c).edit().putBoolean("music", on).apply(); _state.update { it.copy(music = on) } }
    fun setSounds(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("sounds", on).apply()
        _state.update { it.copy(sounds = on) }
        if (on) applySounds(c) else restoreSounds(c)
    }

    private fun applySounds(c: Context) {
        val t = _state.value.active ?: return
        val move = t.file(t.theme.navigationSound)
        val press = t.file(t.theme.activationSound)
        if (!_state.value.sounds || (move == null && press == null)) return restoreSounds(c)
        UiSoundPacks.useThemeSounds(c.applicationContext, t.theme.name, move, press)
    }

    private fun restoreSounds(c: Context) {
        val p = prefs(c)
        if (UiSoundPacks.state.value.selected != UiSoundPacks.THEME_ID) return
        UiSoundPacks.dropThemeSounds(c.applicationContext, p.getString("before_pack", null) ?: UiSoundPacks.STEAM_ID, p.getBoolean("before_sounds", false))
    }

    fun delete(c: Context, t: Installed) {
        if (_state.value.active?.id == t.id) off(c)
        scope.launch {
            t.dir.deleteRecursively()
            val all = scan(c)
            _state.update { it.copy(themes = all) }
        }
    }

    // ── importing ──

    /** Imports the file the user picked and turns the theme on. */
    fun importFile(c: Context, uri: Uri) = runImport(c) { tmp ->
        val input = (if (uri.scheme == null) File(uri.toString()).inputStream() else c.contentResolver.openInputStream(uri)) ?: throw IOException(L("The file could not be opened"))
        input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
    }

    /** Imports from a web address: a .pthm or .zip, or a theme's GitHub page. */
    fun importLink(c: Context, address: String) = runImport(c) { tmp ->
        val urls = PlayniteUnpack.downloads(address)
        if (urls.isEmpty()) throw IOException(L("This is not the address of a theme"))
        if (urls.none { Downloader.downloadFile(it, tmp) { f -> _state.update { s -> s.copy(progress = f.coerceIn(0f, 1f)) } } }) throw IOException(L("The download failed"))
    }

    private fun runImport(c: Context, fetch: (File) -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, progress = 0f, error = null, message = null) }
        val app = c.applicationContext
        scope.launch {
            val root = root(app).apply { mkdirs() }
            val tmp = File(root, ".import.zip")
            val work = File(root, ".import")
            try {
                tmp.delete(); work.deleteRecursively()
                fetch(tmp)
                val done = PlayniteUnpack.unpack(tmp, work).mapNotNull { dir ->
                    val t = PlayniteTheme.read(dir) ?: return@mapNotNull null
                    val dest = File(root, PlayniteUnpack.slug(t.name))
                    dest.deleteRecursively()
                    if (!dir.renameTo(dest)) throw IOException(L("The theme could not be saved"))
                    File(dest, READ).writeText(toJson(t).toString())
                    Installed(dest.name, dest, t)
                }
                if (done.isEmpty()) throw IOException("no Playnite theme in this file")
                val all = scan(app)
                withContext(Dispatchers.Main) {
                    _state.update { it.copy(themes = all, message = L("Imported: %1\$s", done.joinToString { d -> d.theme.name })) }
                    if (done.size == 1) use(app, done.first())
                }
            } catch (e: Exception) {
                Log.w(TAG, "import failed", e)
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
            } finally {
                tmp.delete(); work.deleteRecursively()
                _state.update { it.copy(busy = false, progress = 0f) }
            }
        }
    }

    // ── the theme's colours for every other page of the app ──

    private fun preset(t: PlayniteTheme): ThemePreset {
        val bg = Color(t.background[t.background.size / 2])
        val onAccent = if (PlayniteTheme.luminance(t.accent) > 0.4) Color.Black else Color.White
        return ThemePreset(name = t.name, background = bg, surface = Color(t.panel), surfaceVariant = Color(t.panelLight), primary = Color(t.accent),
            onSurface = readableOn(t.text, t.panel), onSurfaceVariant = readableOn(t.textDim, t.panel), onBackground = Color(t.text), onPrimary = onAccent, divider = Color(t.panelLight))
    }

    /** The theme's panels need not go with its text colour here: on such a panel text is plain light or dark. */
    private fun readableOn(c: Int, on: Int): Color = if (PlayniteTheme.contrast(c, on) >= 4.0) Color(c) else if (PlayniteTheme.luminance(on) > 0.25) Color(0xFF101010) else Color(0xFFE8E8E8)

    private fun toJson(t: PlayniteTheme) = JSONObject().put("v", READ_VERSION).put("name", t.name).put("author", t.author).put("version", t.version)
        .put("fullscreen", t.fullscreen).put("background", JSONArray(t.background)).put("panel", t.panel).put("panelLight", t.panelLight)
        .put("accent", t.accent).put("text", t.text).put("textDim", t.textDim).put("focus", t.focus)
        .putOpt("picture", t.picture).putOpt("fontRegular", t.fontRegular).putOpt("fontLight", t.fontLight).putOpt("fontBold", t.fontBold)
        .putOpt("navigationSound", t.navigationSound).putOpt("activationSound", t.activationSound).putOpt("music", t.music)
        .put("layout", t.layout.name).put("rowAt", t.rowAt.name).put("square", t.square).put("corner", t.corner).put("focusScale", t.focusScale.toDouble())

    private fun fromJson(j: JSONObject): PlayniteTheme? {
        if (j.getInt("v") != READ_VERSION) return null
        fun text(k: String) = j.optString(k).takeIf { it.isNotEmpty() }
        return PlayniteTheme(j.getString("name"), j.optString("author"), j.optString("version"), j.getBoolean("fullscreen"),
            j.getJSONArray("background").let { a -> (0 until a.length()).map { a.getInt(it) } }, j.getInt("panel"), j.getInt("panelLight"),
            j.getInt("accent"), j.getInt("text"), j.getInt("textDim"), j.getInt("focus"),
            text("picture"), text("fontRegular"), text("fontLight"), text("fontBold"), text("navigationSound"), text("activationSound"), text("music"),
            PlayniteTheme.Layout.valueOf(j.getString("layout")), PlayniteTheme.RowAt.valueOf(j.getString("rowAt")), j.getBoolean("square"), j.getInt("corner"), j.getDouble("focusScale").toFloat())
    }
}
