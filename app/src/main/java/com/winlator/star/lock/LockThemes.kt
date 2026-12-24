package com.winlator.star.lock

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import android.webkit.MimeTypeMap
import com.winlator.star.contents.Downloader
import com.winlator.star.ui.simple.L
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * The lock screen's looks on this phone: `files/lock_themes/<id>/` with `theme.json` and the theme's own files. qylock's
 * themes come from its GitHub page one at a time, when the user picks one; none of them are part of the app.
 */
internal object LockThemes {
    private const val TAG = "LockThemes"
    private const val NOTE = "theme.json"
    private const val MAX_FILE = 300L * 1024 * 1024
    private const val MAX_ALL = 500L * 1024 * 1024

    /** [dir] is null for the app's own designs. */
    class Installed(val theme: LockTheme, val dir: File?) {
        val id: String get() = theme.id
        fun file(rel: String): File? = dir?.takeIf { LockTheme.safe(rel) }?.let { File(it, rel) }?.takeIf { it.isFile }
        fun background(hour: Int): File? = theme.bg.getOrNull(LockRules.byHour(hour, theme.bg.size))?.let { file(it) }
        /** A video's first picture: there at once, before the video plays. */
        fun poster(video: File): File? = dir?.let { File(it, posterName(video)) }?.takeIf { it.isFile }
    }

    data class State(
        val installed: List<Installed> = emptyList(),
        /** The theme being fetched, or "" for a file. */
        val busy: String? = null,
        val progress: Float = 0f,
        val error: String? = null,
        val message: String? = null,
    )

    class Catalog(val base: String, val themes: List<LockTheme>)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var cancelled = false

    private fun root(c: Context) = File(c.applicationContext.filesDir, "lock_themes")
    private fun posterName(video: File) = "." + video.name + ".jpg"

    fun refresh(c: Context) { scope.launch { _state.update { it.copy(installed = scan(c)) } } }

    private fun scan(c: Context): List<Installed> = root(c).listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().mapNotNull { load(it) }.sortedBy { it.theme.name.lowercase() }

    private fun load(dir: File): Installed? = runCatching { LockTheme.fromJson(JSONObject(File(dir, NOTE).readText())) }.getOrNull()?.let { Installed(it, dir) }

    /** The look with this [id]; the app's first design when it is gone. */
    fun find(c: Context, id: String): Installed {
        LockTheme.OWN.firstOrNull { it.id == id }?.let { return Installed(it, null) }
        return id.takeIf { it.isNotEmpty() && '/' !in it }?.let { load(File(root(c), it)) } ?: Installed(LockTheme.OWN.first(), null)
    }

    // ── qylock ──

    @Volatile private var catalog: Catalog? = null

    /** The list in the app's assets. Blocking. */
    fun catalog(c: Context): Catalog = catalog ?: run {
        val j = JSONObject(c.assets.open("lock/qylock.json").use { it.readBytes().decodeToString() })
        val a = j.getJSONArray("themes")
        Catalog("https://raw.githubusercontent.com/${j.getString("repo")}/${j.getString("commit")}/themes", (0 until a.length()).mapNotNull { LockTheme.fromJson(a.getJSONObject(it)) }).also { catalog = it }
    }

    fun preview(cat: Catalog, t: LockTheme): String = cat.base + "/" + path(t.id) + "/preview.jpg"
    fun localId(t: LockTheme): String = "qylock-" + LockTheme.slug(t.id)
    private fun path(p: String) = p.split('/').joinToString("/") { Uri.encode(it) }

    fun fetch(c: Context, t: LockTheme, then: (String) -> Unit) = task(c, t.id) { app ->
        val cat = catalog(app)
        val id = localId(t)
        val files = t.bg + listOf(t.font).filter { it.isNotEmpty() }
        val work = work(app)
        var done = 0L
        for (f in files) {
            val out = File(work, f)
            out.parentFile?.mkdirs()
            val before = done
            val ok = Downloader.downloadFile(cat.base + "/" + path(t.id) + "/" + path(f), out, false, { _ ->
                if (t.bytes > 0) _state.update { s -> s.copy(progress = ((before + out.length()).toFloat() / t.bytes).coerceIn(0f, 1f)) }
            }, { cancelled })
            if (cancelled) throw Stopped()
            if (!ok) throw IOException(L("The download failed"))
            done += out.length()
        }
        // The list names the size of exactly these files, so a page of error text or half a video is not taken for a theme.
        if (done != t.bytes) throw IOException(L("The download is not complete"))
        keep(app, work, LockTheme(id, t.name, t.bg, t.font, t.place, t.style, t.clock, t.second, t.size, t.caps, t.plain, t.bytes))
        then(id)
    }

    fun cancel() { cancelled = true }

    // ── the user's own files ──

    /** A picture, a video, or a theme packed as a .zip. */
    fun importFile(c: Context, uri: Uri, then: (String) -> Unit) = task(c, "") { app ->
        val r = app.contentResolver
        val name = runCatching { r.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { q -> if (q.moveToFirst()) q.getString(0) else null } }.getOrNull()
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        val type = r.getType(uri).orEmpty()
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT).ifEmpty { MimeTypeMap.getSingleton().getExtensionFromMimeType(type).orEmpty() }
        val work = work(app)
        val input = r.openInputStream(uri) ?: throw IOException(L("The file could not be opened"))
        val title = name.substringBeforeLast('.').ifBlank { L("My picture") }.take(60)
        if (ext == "zip" || type == "application/zip") {
            input.use { unzip(it, work) }
            // Zipped with its folder, or the folder's contents.
            val dir = work.walkTopDown().maxDepth(5).firstOrNull { it.isDirectory && File(it, "theme.conf").isFile } ?: work
            val id = "zip-" + LockTheme.slug(title)
            keep(app, dir, LockThemeReader.read(dir, id, title) ?: throw IOException(L("There is no picture or video in this file")))
            work.deleteRecursively()
            then(id)
        } else {
            val e = when {
                ext in LockTheme.VIDEO || ext in LockTheme.PICTURE -> ext
                type.startsWith("video/") -> "mp4"
                type.startsWith("image/") -> "jpg"
                else -> throw IOException(L("Pick a picture, a video or a .zip"))
            }
            val out = File(work, "bg.$e")
            input.use { i -> out.outputStream().use { o -> copy(i, o, MAX_FILE) } }
            val id = "own-" + LockTheme.slug(title)
            keep(app, work, LockTheme(id, title, listOf(out.name), bytes = out.length()))
            then(id)
        }
    }

    fun delete(c: Context, t: Installed) {
        val dir = t.dir ?: return
        scope.launch { dir.deleteRecursively(); _state.update { it.copy(installed = scan(c)) } }
    }

    // ── shared ──

    private class Stopped : IOException()

    private fun work(app: Context): File = File(root(app), ".work").apply { deleteRecursively(); mkdirs() }

    private fun keep(app: Context, from: File, t: LockTheme) {
        for (b in t.bg) if (LockTheme.isVideo(b)) poster(File(from, b), File(from, posterName(File(b))))
        else if (!isPicture(File(from, b))) throw IOException(L("This picture can't be shown"))
        File(from, NOTE).writeText(t.toJson().toString())
        val dest = File(root(app), t.id)
        dest.deleteRecursively()
        if (!from.renameTo(dest)) throw IOException(L("The theme could not be saved"))
    }

    private fun isPicture(f: File): Boolean {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, o)
        return o.outWidth > 0
    }

    private fun poster(video: File, out: File) {
        val m = MediaMetadataRetriever()
        try {
            m.setDataSource(video.path)
            val b = m.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: throw IOException(L("This video can't be shown"))
            val k = 1920f / maxOf(b.width, b.height)
            val s = if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true) else b
            out.outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        } catch (e: RuntimeException) {
            throw IOException(L("This video can't be shown"), e)
        } finally {
            runCatching { m.release() }
        }
    }

    private fun copy(i: java.io.InputStream, o: java.io.OutputStream, max: Long): Long {
        val buf = ByteArray(128 * 1024)
        var n = 0L
        while (true) {
            val r = i.read(buf)
            if (r < 0) return n
            n += r
            if (n > max) throw IOException(L("This file is too large"))
            o.write(buf, 0, r)
        }
    }

    private fun unzip(input: java.io.InputStream, dir: File) {
        val base = dir.canonicalFile
        var all = 0L
        var n = 0
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++n > 5000) throw IOException(L("This file is too large"))
                val rel = e.name.replace('\\', '/')
                val out = File(base, rel).canonicalFile
                val ext = out.extension.lowercase(Locale.ROOT)
                val wanted = ext in LockTheme.VIDEO || ext in LockTheme.PICTURE || ext in LockTheme.FONT || ext in setOf("conf", "qml", "desktop")
                if (e.isDirectory || !wanted || !out.path.startsWith(base.path + File.separator)) continue
                out.parentFile?.mkdirs()
                all += out.outputStream().use { copy(z, it, minOf(MAX_FILE, MAX_ALL - all)) }
            }
        }
    }

    private fun task(c: Context, what: String, job: (Context) -> Unit) {
        if (_state.value.busy != null) return
        cancelled = false
        _state.update { it.copy(busy = what, progress = 0f, error = null, message = null) }
        val app = c.applicationContext
        scope.launch {
            var error: String? = null
            try {
                root(app).mkdirs()
                job(app)
            } catch (e: Exception) {
                if (e !is Stopped) { Log.w(TAG, "import failed", e); error = e.message ?: e.javaClass.simpleName }
            }
            File(root(app), ".work").deleteRecursively()
            _state.update { it.copy(busy = null, progress = 0f, error = error, installed = scan(app)) }
        }
    }
}
