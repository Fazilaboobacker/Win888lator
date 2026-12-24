package com.winlator.star.lock

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * How one lock screen looks: its background files, its font, and where the clock sits in which colours. The lock screen
 * draws the clock and the ways to open it itself; from a qylock theme it takes these values and files. No Android classes.
 */
internal class LockTheme(
    val id: String,
    val name: String,
    /** Pictures or videos, relative to the theme's folder. More than one: by the time of day. */
    val bg: List<String> = emptyList(),
    val font: String = "",
    val place: Place = Place.TL,
    val style: Style = Style.LINE,
    val clock: Int = 0xFFFFFFFF.toInt(),
    val second: Int = 0xFFFFFFFF.toInt(),
    /** The clock's height on a screen 1080 lines high, as the theme has it for a monitor. */
    val size: Int = 96,
    val caps: Boolean = true,
    /** Behind the picture, and all there is without one. */
    val plain: Int = 0xFF000000.toInt(),
    val bytes: Long = 0,
    /** One of the app's own designs, drawn in code. */
    val drawn: String = "",
) {
    enum class Place(val x: Int, val y: Int) { TL(-1, -1), TC(0, -1), TR(1, -1), CL(-1, 0), C(0, 0), CR(1, 0), BL(-1, 1), BC(0, 1), BR(1, 1) }

    /** LINE 22:41, SPACE 22 41, BAR 22|41 with the minutes in the second colour, STACK one over the other, ORBIT with a ring. */
    enum class Style { LINE, SPACE, BAR, STACK, ORBIT }

    val light: Boolean get() = luminance(clock) > 0.45

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("bg", JSONArray(bg)).put("font", font).put("place", place.name)
        .put("style", style.name.lowercase(Locale.ROOT)).put("clock", hex(clock)).put("second", hex(second)).put("size", size).put("caps", caps)
        .put("plain", hex(plain)).put("bytes", bytes)

    companion object {
        val VIDEO = setOf("mp4", "webm", "mkv", "m4v", "mov", "3gp")
        val PICTURE = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif", "avif")
        val FONT = setOf("ttf", "otf")

        fun isVideo(path: String): Boolean = path.substringAfterLast('.', "").lowercase(Locale.ROOT) in VIDEO

        fun fromJson(j: JSONObject): LockTheme? {
            val id = j.optString("id").ifEmpty { return null }
            val files = j.optJSONArray("bg")
            return LockTheme(
                id = id,
                name = j.optString("name").ifEmpty { id },
                bg = if (files == null) emptyList() else List(files.length()) { files.optString(it) }.filter { safe(it) },
                font = j.optString("font").takeIf { safe(it) } ?: "",
                place = Place.values().firstOrNull { it.name == j.optString("place") } ?: Place.TL,
                style = Style.values().firstOrNull { it.name.equals(j.optString("style"), true) } ?: Style.LINE,
                clock = color(j.optString("clock")) ?: 0xFFFFFFFF.toInt(),
                second = color(j.optString("second")) ?: 0xFFFFFFFF.toInt(),
                size = j.optInt("size", 96).coerceIn(40, 240),
                caps = j.optBoolean("caps", true),
                plain = color(j.optString("plain")) ?: 0xFF000000.toInt(),
                bytes = j.optLong("bytes", 0),
            )
        }

        /** A path that stays inside the theme's folder. */
        fun safe(path: String): Boolean = path.isNotEmpty() && !path.startsWith("/") && '\\' !in path && path.split('/').none { it == ".." || it.isEmpty() }

        /** #rgb, #rrggbb or Qt's #aarrggbb, or the few names the themes use. */
        fun color(text: String?): Int? {
            val s = text?.trim()?.lowercase(Locale.ROOT) ?: return null
            when (s) { "white" -> return 0xFFFFFFFF.toInt(); "black" -> return 0xFF000000.toInt() }
            val h = s.removePrefix("#")
            if (h.length == s.length || h.any { it !in "0123456789abcdef" }) return null
            return when (h.length) {
                3 -> (0xFF000000L or h.map { "$it$it" }.joinToString("").toLong(16)).toInt()
                6 -> (0xFF000000L or h.toLong(16)).toInt()
                8 -> h.toLong(16).toInt()
                else -> null
            }
        }

        fun hex(c: Int): String = "#%08x".format(Locale.ROOT, c)

        fun luminance(c: Int): Double {
            fun f(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
            return 0.2126 * f(c shr 16 and 255) + 0.7152 * f(c shr 8 and 255) + 0.0722 * f(c and 255)
        }

        fun slug(name: String): String = name.lowercase(Locale.ROOT).map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("")
            .replace(Regex("-+"), "-").trim('-').take(48).ifEmpty { "theme-" + Integer.toHexString(name.hashCode()) }

        /** The app's own designs. */
        val OWN = listOf(
            LockTheme("ridge", "Ridge", place = Place.TL, clock = 0xFFF4EDE4.toInt(), second = 0xFFF0B48A.toInt(), size = 104, caps = false, plain = 0xFF141B2E.toInt(), drawn = "ridge"),
            LockTheme("orbit", "Orbit", place = Place.C, style = Style.ORBIT, clock = 0xFFFFFFFF.toInt(), second = 0xFF8FA3B8.toInt(), size = 130, caps = false, plain = 0xFF000000.toInt(), drawn = "orbit"),
        )
    }
}

/** Reads a theme's folder that is not in the app's list: qylock's own layout (theme.conf, Main.qml, font/), or just a picture. */
internal object LockThemeReader {
    private const val QML_MAX = 400_000L

    fun read(dir: File, id: String, name: String): LockTheme? {
        val files = dir.walkTopDown().maxDepth(4).filter { it.isFile && !it.name.startsWith(".") }.toList()
        fun rel(f: File) = f.relativeTo(dir).path.replace(File.separatorChar, '/')
        fun ext(f: File) = f.extension.lowercase(Locale.ROOT)
        val conf = files.firstOrNull { it.name == "theme.conf" }?.let { conf(it.readText()) }.orEmpty()
        val media = files.filter { (ext(it) in LockTheme.VIDEO || ext(it) in LockTheme.PICTURE) && it.nameWithoutExtension.lowercase(Locale.ROOT) != "preview" }
        val named = conf["background"]?.let { b -> media.firstOrNull { rel(it) == b.removePrefix("./") } }
        val bg = named ?: media.firstOrNull { it.nameWithoutExtension.lowercase(Locale.ROOT) in setOf("bg", "background") } ?: media.maxByOrNull { it.length() } ?: return null
        val qml = files.firstOrNull { it.name == "Main.qml" && it.length() < QML_MAX }?.readText().orEmpty()
        val time = clockColor(qml) ?: LockTheme.color(conf["color"]) ?: 0xFFFFFFFF.toInt()
        return LockTheme(
            id = id,
            name = meta(files.firstOrNull { it.name == "metadata.desktop" }) ?: name,
            bg = listOf(rel(bg)),
            font = files.firstOrNull { ext(it) in LockTheme.FONT }?.let { rel(it) } ?: "",
            clock = time or 0xFF000000.toInt(),
            second = (LockTheme.color(conf["color"]) ?: time) or 0xFF000000.toInt(),
            bytes = files.sumOf { it.length() },
        )
    }

    fun conf(text: String): Map<String, String> = text.lines().map { it.trim() }.filter { !it.startsWith("#") && !it.startsWith("[") && '=' in it }
        .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim().trim('"') }

    private fun meta(f: File?): String? = f?.takeIf { it.length() < 20_000 }?.let { conf(it.readText())["Name"] }?.takeIf { it.isNotBlank() }?.take(60)

    /** The colour of the text that shows the time: right after the first formatTime, by value or by a property's name. */
    fun clockColor(qml: String): Int? {
        val at = Regex("""\btext:\s*Qt\.formatTime\(""").find(qml)?.range?.first ?: return null
        val near = qml.substring(at, minOf(qml.length, at + 500))
        val v = Regex("""\bcolor:\s*("[^"]+"|[A-Za-z_][\w.]*)""").find(near)?.groupValues?.get(1) ?: return null
        if (v.startsWith("\"")) return LockTheme.color(v.trim('"'))
        val prop = Regex("""property color ${Regex.escape(v.substringAfterLast('.'))}:\s*"([^"]+)"""").find(qml)?.groupValues?.get(1)
        return LockTheme.color(prop)
    }
}
