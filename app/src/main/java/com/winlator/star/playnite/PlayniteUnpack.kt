package com.winlator.star.playnite

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Unpacks a Playnite theme: a `.pthm` package (a zip), or a zip of a theme's folder or of a whole GitHub repo, which
 * may hold several themes. Only the kinds of files a theme's look is made of are kept. Pure logic, no Android classes.
 */
internal object PlayniteUnpack {
    private const val MAX_ENTRIES = 20_000
    private const val MAX_BYTES = 400L * 1024 * 1024
    private const val MAX_FILE = 40L * 1024 * 1024
    private val KEEP = PlayniteThemeReader.PICTURES + PlayniteThemeReader.FONTS + PlayniteThemeReader.SOUNDS + setOf("xaml", "yaml")

    /** The folders with a theme in [dest] after unpacking [zip] there. Throws with a message for the user. */
    fun unpack(zip: File, dest: File): List<File> {
        val root = dest.canonicalFile
        root.mkdirs()
        val budget = Budget()
        zip.inputStream().use { unzip(it, root, budget) }
        var found = themes(root)
        // A repo or a download with the finished package inside.
        if (found.isEmpty()) {
            root.walkTopDown().filter { it.extension.equals("pthm", true) }.toList().take(4).forEachIndexed { i, f ->
                val sub = File(root, "package-$i").apply { mkdirs() }
                f.inputStream().use { unzip(it, sub, budget) }
            }
            found = themes(root)
        }
        if (found.isEmpty()) throw IOException("no Playnite theme in this file")
        return found
    }

    private class Budget { var entries = 0; var bytes = 0L }

    private fun unzip(input: InputStream, root: File, b: Budget) {
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++b.entries > MAX_ENTRIES) throw IOException("too many files in this theme")
                // Playnite packs its themes with Windows' own separators.
                val name = e.name.replace('\\', '/')
                val out = File(root, name).canonicalFile
                val ext = out.extension.lowercase(Locale.ROOT)
                if (name.endsWith("/") || "/.git/" in "/$name" || !out.path.startsWith(root.path + File.separator) || (ext !in KEEP && ext != "pthm")) continue
                out.parentFile?.mkdirs()
                var size = 0L
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = z.read(buf)
                        if (n < 0) break
                        size += n
                        b.bytes += n
                        if (b.bytes > MAX_BYTES) throw IOException("this theme is larger than ${MAX_BYTES / (1024 * 1024)} MB")
                        if (size <= MAX_FILE) o.write(buf, 0, n)
                    }
                }
                if (size > MAX_FILE) out.delete()
            }
        }
    }

    private fun themes(root: File): List<File> = root.walkTopDown().maxDepth(6)
        .filter { it.name.equals(PlayniteTheme.YAML, true) && it.isFile }
        .mapNotNull { y -> y.parentFile?.takeIf { d -> d.walkTopDown().maxDepth(3).any { it.extension.equals("xaml", true) } } }
        .toList().let { all -> all.filter { d -> all.none { it != d && d.path.startsWith(it.path + File.separator) } } }.take(12)

    /** A web address the user typed, as the downloads to try in turn: a package, a zip, or a GitHub repo. */
    fun downloads(address: String): List<String> {
        val a = address.trim().let { if (it.startsWith("http://", true)) "https://" + it.substring(7) else if ("://" in it) it else "https://$it" }.trimEnd('/')
        if (!a.startsWith("https://", true)) return emptyList()
        val file = a.substringBefore('?').lowercase(Locale.ROOT).let { it.endsWith(".pthm") || it.endsWith(".zip") }
        val repo = if (file) null else Regex("^https://(?:www\\.)?github\\.com/([\\w.-]+)/([\\w.-]+?)(?:\\.git)?(?:/(?:tree|releases|wiki|issues).*)?$", RegexOption.IGNORE_CASE).find(a)
        if (repo != null) {
            val (owner, name) = repo.destructured
            return listOf("https://codeload.github.com/$owner/$name/zip/HEAD")
        }
        return if (a.substringBefore('?').substringAfter("https://").contains('/')) listOf(a) else emptyList()
    }

    fun slug(name: String): String = name.lowercase(Locale.ROOT).map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("")
        .replace(Regex("-+"), "-").trim('-').take(48).ifEmpty { "theme-" + Integer.toHexString(name.hashCode()) }
}
