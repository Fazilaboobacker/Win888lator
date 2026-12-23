package com.winlator.star.playnite

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * What an imported Playnite theme gives this app: its colours, pictures, fonts and sounds, and the shape of its game list.
 *
 * Playnite themes are WPF screens (XAML), which only run inside Playnite on Windows. This reads the parts that carry
 * over; [com.winlator.star.playnite.PlayniteHome] draws a home screen from them. Pure logic, no Android classes.
 * Colours are ARGB. Paths are relative to the theme's folder.
 */
data class PlayniteTheme(
    val name: String,
    val author: String,
    val version: String,
    val fullscreen: Boolean,
    /** The page's background, top to bottom (one colour or more). */
    val background: List<Int>,
    val panel: Int,
    val panelLight: Int,
    val accent: Int,
    val text: Int,
    val textDim: Int,
    /** The outline of the focused game. */
    val focus: Int,
    val picture: String?,
    val fontRegular: String?,
    val fontLight: String?,
    val fontBold: String?,
    val navigationSound: String?,
    val activationSound: String?,
    val music: String?,
    val layout: Layout,
    val rowAt: RowAt,
    val square: Boolean,
    /** Corner radius of a cover and how much the focused one grows, for a 1080-line screen. */
    val corner: Int,
    val focusScale: Float,
) {
    enum class Layout { ROW, GRID }
    enum class RowAt { TOP, CENTER, BOTTOM }

    val light: Boolean get() = luminance(background.first()) > 0.5

    companion object {
        const val YAML = "theme.yaml"

        /** WCAG relative luminance, 0 (black) to 1 (white). */
        fun luminance(argb: Int): Double {
            fun ch(v: Int): Double { val c = v / 255.0; return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch(argb shr 16 and 255) + 0.7152 * ch(argb shr 8 and 255) + 0.0722 * ch(argb and 255)
        }

        fun contrast(a: Int, b: Int): Double {
            val x = luminance(a); val y = luminance(b)
            return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
        }

        /** [top] painted over the opaque [under]. */
        fun over(top: Int, under: Int): Int {
            val a = (top ushr 24) / 255.0
            fun mix(s: Int) = Math.round((top shr s and 255) * a + (under shr s and 255) * (1 - a)).toInt()
            return (255 shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }

        /** The theme in [dir] (the folder with theme.yaml), or null when it is not one. */
        fun read(dir: File): PlayniteTheme? = PlayniteThemeReader(dir).read()
    }
}

internal class PlayniteThemeReader(dir: File) {
    private val root = dir.canonicalFile
    private val res = HashMap<String, Element>()
    private val files: List<File> by lazy { root.walkTopDown().maxDepth(8).filter { it.isFile }.toList() }

    fun read(): PlayniteTheme? {
        val yaml = File(root, PlayniteTheme.YAML).takeIf { it.isFile } ?: return null
        val info = yaml.readText().removePrefix("\uFEFF").lineSequence().mapNotNull { l ->
            val i = l.indexOf(':')
            if (i <= 0 || l[0].isWhitespace()) null else l.substring(0, i).trim() to l.substring(i + 1).trim().trim('\'', '"')
        }.toMap()
        val name = info["Name"]?.takeIf { it.isNotBlank() } ?: root.name
        val fullscreen = !info["Mode"].equals("Desktop", true)
        loadResources()

        val textRaw = color("TextBrush", "TextColor") ?: DEFAULT_TEXT
        val bgStops = (brush("MainBackgourndBrush", "MainBackgroundBrush", "WindowBackgourndBrush", "WindowBackgroundBrush", "BackgroundColor")
            ?: DEFAULT_BG).map { PlayniteTheme.over(it, BLACK) }
        val base = bgStops[bgStops.size / 2]
        val panel = (color("ControlBackgroundDarkBrush", "ControlBackgroundColorDark", "PopupBackgroundBrush", "ControlBackgroundBrush", "ControlBackgroundColor") ?: DEFAULT_PANEL)
            .let { PlayniteTheme.over(it, base) }
        val panelLight = (color("ControlBackgroundBrush", "ControlBackgroundColor", "ButtonBackgroundBrush") ?: DEFAULT_PANEL_LIGHT)
            .let { PlayniteTheme.over(it, base) }
        // Text a person can read on the page, whatever the theme meant it for.
        val text = readable(PlayniteTheme.over(textRaw, base), bgStops, 4.5) ?: if (PlayniteTheme.luminance(base) > 0.4) 0xFF111111.toInt() else 0xFFF2F2F2.toInt()
        val dim = readable(PlayniteTheme.over(color("TextBrushDarker", "TextBrushDark", "TextColorDark") ?: 0, base), bgStops, 3.0) ?: PlayniteTheme.over((text and 0xFFFFFF) or (0xB0 shl 24), base)
        val accents = listOf("GlyphBrush", "GlyphColor", "GlyphLightBrush", "GlyphLightColor", "SelectionBrush", "HighlightGlyphBrush", "SelectionLightBrush", "SelectionLightColor")
        val accent = accents.firstNotNullOfOrNull { k -> color(k)?.let { PlayniteTheme.over(it, base) }?.takeIf { PlayniteTheme.contrast(it, base) >= 2.0 } } ?: text

        val main = parse(find("Views/Main.xaml"))
        val item = listOfNotNull(parse(find("DerivedStyles/ListGameItemStyle.xaml")), parse(find("DerivedStyles/ListGameItemTemplate.xaml")))
        val shape = listShape(main)
        val fonts = fonts()
        return PlayniteTheme(
            name = name, author = info["Author"].orEmpty(), version = info["Version"].orEmpty(), fullscreen = fullscreen,
            background = bgStops, panel = panel, panelLight = panelLight, accent = accent, text = text, textDim = dim,
            focus = color("SelectionBorderBrush", "FocusBorderBrush", "BorderBright")?.let { PlayniteTheme.over(it, base) }?.takeIf { PlayniteTheme.contrast(it, base) >= 3 }
                ?: accent.takeIf { PlayniteTheme.contrast(it, base) >= 3 } ?: text,
            picture = picture(main),
            fontRegular = fonts.first, fontLight = fonts.second, fontBold = fonts.third,
            navigationSound = sound("navigation"), activationSound = sound("activation"), music = sound("background"),
            layout = shape.layout, rowAt = shape.at, square = shape.square,
            corner = item.firstNotNullOfOrNull(::corner) ?: 6,
            focusScale = shape.grow ?: (item + listOfNotNull(main?.takeIf { shape.layout == PlayniteTheme.Layout.ROW })).firstNotNullOfOrNull(::scale) ?: 1.06f,
        )
    }

    private fun readable(c: Int, on: List<Int>, need: Double) = c.takeIf { on.all { b -> PlayniteTheme.contrast(c, b) >= need } }

    // ── files ──

    private fun rel(f: File) = f.path.removePrefix(root.path).trimStart('/')

    /** A file of the theme by its Windows-style path, upper and lower case alike. Never outside the theme's folder. */
    private fun find(path: String): File? {
        val want = path.replace('\\', '/').replace("../", "").trimStart('.', '/').lowercase(Locale.ROOT)
        if (want.isEmpty()) return null
        return files.firstOrNull { rel(it).lowercase(Locale.ROOT) == want }
    }

    private fun parse(f: File?): Element? {
        if (f == null || f.length() > MAX_XAML) return null
        return try {
            val text = f.readText().removePrefix("\uFEFF")
            if (text.contains("<!DOCTYPE", true) || text.contains("<!ENTITY", true)) return null
            val b = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            b.setErrorHandler(null)
            b.parse(text.byteInputStream()).documentElement
        } catch (_: Exception) { null }
    }

    private fun loadResources() {
        // The theme's own dictionaries first. App.xaml and the like are the author's design-time copies of Playnite's.
        val last = setOf("app.xaml", "globalresources.xaml", "locsource.xaml")
        val first = listOf("constants.xaml", "media.xaml")
        val order = files.filter { it.extension.equals("xaml", true) }.sortedWith(compareBy(
            { f -> val n = f.name.lowercase(Locale.ROOT); when { rel(f).contains('/').not() && n in first -> first.indexOf(n); n in last -> 9; else -> 2 + minOf(rel(f).count { it == '/' }, 5) } }, { rel(it) }))
        for (f in order.take(400)) {
            val r = parse(f) ?: continue
            if (r.localTag() != "ResourceDictionary" && r.localTag() != "Application") continue
            r.children().flatMap { if (it.localTag().contains('.') || it.localTag() == "ResourceDictionary") it.children() else listOf(it) }
                .forEach { e -> e.getAttribute("x:Key").takeIf { it.isNotEmpty() }?.let { k -> res.putIfAbsent(k, e) } }
        }
    }

    // ── colours ──

    private fun color(vararg keys: String): Int? = brush(*keys)?.let { it[it.size / 2] }
    private fun brush(vararg keys: String): List<Int>? = keys.firstNotNullOfOrNull { res[it]?.let { e -> colorsOf(e, 0) } }

    private fun colorsOf(e: Element, depth: Int): List<Int>? {
        if (depth > 8) return null
        fun value(s: String): Int? = parseColor(s) ?: refKey(s)?.let { res[it] }?.let { colorsOf(it, depth + 1) }?.let { it[it.size / 2] }
        val fade = e.getAttribute("Opacity").toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
        fun faded(c: Int) = (((c ushr 24) * fade).toInt() shl 24) or (c and 0xFFFFFF)
        return when (e.localTag()) {
            "Color" -> value(e.textContent.trim())?.let { listOf(it) }
            "SolidColorBrush" -> value(e.getAttribute("Color").ifEmpty { e.textContent.trim() })?.let { listOf(faded(it)) }
            "LinearGradientBrush", "RadialGradientBrush" -> e.all("GradientStop").mapNotNull { s ->
                value(s.getAttribute("Color"))?.let { (s.getAttribute("Offset").trim().toFloatOrNull() ?: 0f) to faded(it) }
            }.sortedBy { it.first }.map { it.second }.takeIf { it.isNotEmpty() }
            "StaticResource", "DynamicResource" -> res[e.getAttribute("ResourceKey")]?.let { colorsOf(it, depth + 1) }
            else -> null
        }
    }

    // ── pictures ──

    private fun picture(main: Element?): String? {
        fun score(f: File): Int {
            val n = f.nameWithoutExtension.lowercase(Locale.ROOT)
            if (BAD_PICTURE.any { it in n }) return 0
            return if ("background" in n || n.startsWith("bg") || n.endsWith("bg") || "wallpaper" in n || "backdrop" in n) 2 else 0
        }
        val used = main?.let { m ->
            m.everything().flatMap { e -> listOf(e.getAttribute("Source"), e.getAttribute("ImageSource")) }.filter { it.isNotEmpty() }.mapNotNull(::fileOf).toList()
        }.orEmpty().filter { it.extension.lowercase(Locale.ROOT) in PICTURES }.toList()
        val named = used.filter { score(it) > 0 }.ifEmpty { files.filter { it.extension.lowercase(Locale.ROOT) in PICTURES && score(it) > 0 && it.length() > 40_000 } }
        return named.maxByOrNull { it.length() }?.let(::rel)
    }

    /** The file of "{ThemeFile 'Images/a.png'}" or "../Images/a.png". */
    private fun fileOf(s: String): File? {
        val m = Regex("ThemeFile\\s+(?:RelativePath\\s*=\\s*)?'?([^'}]+)'?").find(s)
        return if (m != null) find(m.groupValues[1].trim()) else if (s.startsWith("{") || s.contains("://")) null else find(s)
    }

    private fun sound(name: String): String? = SOUNDS.firstNotNullOfOrNull { find("audio/$name.$it") }?.let(::rel)

    // ── fonts ──

    private fun fonts(): Triple<String?, String?, String?> {
        val style = res["TextBlockBaseStyle"]
        val asked = style?.all("Setter")?.firstOrNull { it.getAttribute("Property") == "FontFamily" }?.getAttribute("Value").orEmpty()
        val spec = refKey(asked)?.let { res[it]?.textContent } ?: asked
        val picked = fontFiles(spec).ifEmpty { listOf("FontMain", "FontFamily", "FontTitilliumWeb").firstNotNullOfOrNull { k -> fontFiles(res[k]?.textContent.orEmpty()).ifEmpty { null } }.orEmpty() }
        if (picked.isEmpty()) return Triple(null, null, null)
        fun pick(vararg words: String) = words.firstNotNullOfOrNull { w -> picked.firstOrNull { f -> style(f) == w } }?.let(::rel)
        val regular = pick("regular", "", "medium", "variable") ?: rel(picked.first())
        return Triple(regular, pick("light", "extralight"), pick("bold", "semibold"))
    }

    private fun style(f: File) = f.nameWithoutExtension.lowercase(Locale.ROOT).let { n -> if ('-' in n) n.substringAfterLast('-') else "" }

    /** "/Fonts/A-Light.ttf#A" or "./Fonts/#A, Segoe UI" as the family's files. Windows' own fonts are not in the theme. */
    private fun fontFiles(spec: String): List<File> {
        val one = spec.split(',').map { it.trim() }.firstOrNull { '#' in it } ?: return emptyList()
        val path = one.substringBefore('#').substringAfterLast("component").trim()
        val family = one.substringAfter('#').filter { it.isLetterOrDigit() }.lowercase(Locale.ROOT)
        val all = files.filter { it.extension.lowercase(Locale.ROOT) in FONTS }
        val same = all.filter { it.nameWithoutExtension.substringBefore('-').filter(Char::isLetterOrDigit).lowercase(Locale.ROOT) == family }
        return same.ifEmpty { listOfNotNull(find(path)?.takeIf { it.extension.lowercase(Locale.ROOT) in FONTS }) }
    }

    // ── the game list ──

    /** [grow]: how much bigger the focused game of a row is than the others, when the row shrinks those. */
    private class Shape(val layout: PlayniteTheme.Layout, val at: PlayniteTheme.RowAt, val square: Boolean, val grow: Float? = null)

    private fun listShape(main: Element?): Shape {
        val grid = Shape(PlayniteTheme.Layout.GRID, PlayniteTheme.RowAt.CENTER, false)
        val lists = main?.everything()?.filter { e -> e.localTag().let { it.startsWith("ListBox") || it.startsWith("ListView") || it.startsWith("ItemsControl") } }?.toList() ?: return grid
        val own = lists.firstOrNull { it.name() == LIST }
        // A second list that shows the same games, or the list itself scrolling sideways: a row.
        val twin = lists.firstOrNull { e ->
            e !== own && (listOf("SelectedValue", "SelectedItem", "SelectedIndex", "ItemsSource").any { LIST in e.getAttribute(it) } ||
                ("GamesView" in e.getAttribute("ItemsSource") && e.getAttribute("IsSynchronizedWithCurrentItem").isNotEmpty()) || CAROUSEL.any { it in e.name().lowercase(Locale.ROOT) })
        }
        val style = own?.children()?.firstOrNull { it.localTag().endsWith(".Style") }?.children()?.firstOrNull() ?: own?.getAttribute("Style")?.let(::refKey)?.let { res[it] }
        val sideways = own != null && (attr(own, style, "ScrollViewer.VerticalScrollBarVisibility") == "Disabled" && attr(own, style, "ScrollViewer.HorizontalScrollBarVisibility") != "Disabled" ||
            own.all("ItemsPanelTemplate").any { p -> p.everything().any { it.getAttribute("Orientation") == "Horizontal" && "Stack" in it.localTag() } } ||
            (attr(own, style, "Height").toFloatOrNull() ?: 9999f) < 620f)
        val row = twin ?: own.takeIf { sideways } ?: return grid
        var at: String? = null
        var n: Node? = row
        while (n is Element && at == null) { at = n.getAttribute("VerticalAlignment").takeIf { it in listOf("Top", "Center", "Bottom") }; n = n.parentNode }
        // The row's own item: as wide as high means icons, not covers.
        val item = refKey(row.getAttribute("ItemContainerStyle"))?.let { res[it] } ?: main.all("Style").firstOrNull { it.getAttribute("x:Key") == refKey(row.getAttribute("ItemContainerStyle")) }
        val square = item?.everything()?.any { e ->
            val w = size(e, "Width"); val h = size(e, "Height")
            (w != null && h != null && w >= 60 && kotlin.math.abs(w - h) < w * 0.05f) || (w != null && h == null && e.localTag() == "Image" && w in 60f..200f)
        } == true
        val rest = item?.everything()?.filter { it.localTag() == "DoubleAnimation" && it.getAttribute("Storyboard.TargetProperty").endsWith("ScaleX") }
            ?.flatMap { listOf(it.getAttribute("From"), it.getAttribute("To")) }?.mapNotNull { it.toFloatOrNull() }?.firstOrNull { it >= 0.4f && it < 0.96f }
        return Shape(PlayniteTheme.Layout.ROW, when (at) { "Top" -> PlayniteTheme.RowAt.TOP; "Bottom" -> PlayniteTheme.RowAt.BOTTOM; else -> PlayniteTheme.RowAt.CENTER }, square, rest?.let { 1f / it })
    }

    private fun attr(e: Element, style: Element?, name: String): String =
        e.getAttribute(name).ifEmpty { style?.children()?.firstOrNull { it.localTag() == "Setter" && it.getAttribute("Property") == name }?.getAttribute("Value").orEmpty() }

    private fun size(e: Element, name: String): Float? =
        e.getAttribute(name).toFloatOrNull() ?: e.children().firstOrNull { it.localTag() == "Setter" && it.getAttribute("Property") == name }?.getAttribute("Value")?.toFloatOrNull()

    private fun corner(e: Element): Int? = e.everything().map { it.getAttribute("CornerRadius").ifEmpty { if (it.getAttribute("Property") == "CornerRadius") it.getAttribute("Value") else "" } }
        .mapNotNull { v -> (refKey(v)?.let { res[it]?.textContent } ?: v).split(',', ' ').firstOrNull()?.trim()?.toFloatOrNull() }
        .firstOrNull { it > 0 }?.toInt()?.coerceIn(1, 60)

    private fun scale(e: Element): Float? = e.everything().filter { it.localTag() == "DoubleAnimation" && it.getAttribute("Storyboard.TargetProperty").endsWith("ScaleX") }
        .mapNotNull { it.getAttribute("To").toFloatOrNull() }.firstOrNull { it > 1f && it < 2f }

    companion object {
        private const val LIST = "PART_ListGameItems"
        private const val MAX_XAML = 4L * 1024 * 1024
        private const val BLACK = 0xFF000000.toInt()
        private val CAROUSEL = listOf("carousel", "rowofgames")
        private val BAD_PICTURE = listOf("nobackground", "overlay", "cover", "store", "trophy", "achievement", "login", "level", "button", "thumb", "screenshot")
        val PICTURES = setOf("png", "jpg", "jpeg", "webp", "bmp")
        val FONTS = setOf("ttf", "otf")
        val SOUNDS = listOf("wav", "mp3", "ogg", "flac", "m4a")

        // Playnite's own look, for what a theme leaves out.
        private val DEFAULT_BG = listOf(0xFF091F51.toInt(), 0xFF0B1027.toInt())
        private const val DEFAULT_TEXT = 0xFFEBEBEB.toInt()
        private const val DEFAULT_PANEL = 0xFF121830.toInt()
        private const val DEFAULT_PANEL_LIGHT = 0xFF2B354D.toInt()

        private fun refKey(s: String?): String? = Regex("^\\{(?:Static|Dynamic)Resource\\s+(?:ResourceKey\\s*=\\s*)?([^}]+)\\}$").find(s?.trim().orEmpty())?.groupValues?.get(1)?.trim()

        /** #RGB, #ARGB, #RRGGBB, #AARRGGBB or a colour's name, as WPF reads them. */
        fun parseColor(s: String): Int? {
            val v = s.trim()
            if (!v.startsWith("#")) return NAMES[v.lowercase(Locale.ROOT)]
            val h = v.substring(1).let { if (it.length == 3 || it.length == 4) it.flatMap { c -> listOf(c, c) }.joinToString("") else it }
            val n = h.toLongOrNull(16) ?: return null
            return when (h.length) { 6 -> (n or 0xFF000000L).toInt(); 8 -> n.toInt(); else -> null }
        }

        private val NAMES: Map<String, Int> by lazy {
            NAMED.split(',').associate { val (k, h) = it.split(':'); k to (h.toLong(16) or 0xFF000000L).toInt() } + ("transparent" to 0x00FFFFFF)
        }
        private const val NAMED = "aliceblue:f0f8ff,antiquewhite:faebd7,aqua:00ffff,aquamarine:7fffd4,azure:f0ffff,beige:f5f5dc,bisque:ffe4c4,black:000000,blanchedalmond:ffebcd,blue:0000ff,blueviolet:8a2be2,brown:a52a2a,burlywood:deb887,cadetblue:5f9ea0,chartreuse:7fff00,chocolate:d2691e,coral:ff7f50,cornflowerblue:6495ed,cornsilk:fff8dc,crimson:dc143c,cyan:00ffff,darkblue:00008b,darkcyan:008b8b,darkgoldenrod:b8860b,darkgray:a9a9a9,darkgrey:a9a9a9,darkgreen:006400,darkkhaki:bdb76b,darkmagenta:8b008b,darkolivegreen:556b2f,darkorange:ff8c00,darkorchid:9932cc,darkred:8b0000,darksalmon:e9967a,darkseagreen:8fbc8f,darkslateblue:483d8b,darkslategray:2f4f4f,darkslategrey:2f4f4f,darkturquoise:00ced1,darkviolet:9400d3,deeppink:ff1493,deepskyblue:00bfff,dimgray:696969,dimgrey:696969,dodgerblue:1e90ff,firebrick:b22222,floralwhite:fffaf0,forestgreen:228b22,fuchsia:ff00ff,gainsboro:dcdcdc,ghostwhite:f8f8ff,gold:ffd700,goldenrod:daa520,gray:808080,grey:808080,green:008000,greenyellow:adff2f,honeydew:f0fff0,hotpink:ff69b4,indianred:cd5c5c,indigo:4b0082,ivory:fffff0,khaki:f0e68c,lavender:e6e6fa,lavenderblush:fff0f5,lawngreen:7cfc00,lemonchiffon:fffacd,lightblue:add8e6,lightcoral:f08080,lightcyan:e0ffff,lightgoldenrodyellow:fafad2,lightgreen:90ee90,lightgray:d3d3d3,lightgrey:d3d3d3,lightpink:ffb6c1,lightsalmon:ffa07a,lightseagreen:20b2aa,lightskyblue:87cefa,lightslategray:778899,lightslategrey:778899,lightsteelblue:b0c4de,lightyellow:ffffe0,lime:00ff00,limegreen:32cd32,linen:faf0e6,magenta:ff00ff,maroon:800000,mediumaquamarine:66cdaa,mediumblue:0000cd,mediumorchid:ba55d3,mediumpurple:9370db,mediumseagreen:3cb371,mediumslateblue:7b68ee,mediumspringgreen:00fa9a,mediumturquoise:48d1cc,mediumvioletred:c71585,midnightblue:191970,mintcream:f5fffa,mistyrose:ffe4e1,moccasin:ffe4b5,navajowhite:ffdead,navy:000080,oldlace:fdf5e6,olive:808000,olivedrab:6b8e23,orange:ffa500,orangered:ff4500,orchid:da70d6,palegoldenrod:eee8aa,palegreen:98fb98,paleturquoise:afeeee,palevioletred:db7093,papayawhip:ffefd5,peachpuff:ffdab9,peru:cd853f,pink:ffc0cb,plum:dda0dd,powderblue:b0e0e6,purple:800080,rebeccapurple:663399,red:ff0000,rosybrown:bc8f8f,royalblue:4169e1,saddlebrown:8b4513,salmon:fa8072,sandybrown:f4a460,seagreen:2e8b57,seashell:fff5ee,sienna:a0522d,silver:c0c0c0,skyblue:87ceeb,slateblue:6a5acd,slategray:708090,slategrey:708090,snow:fffafa,springgreen:00ff7f,steelblue:4682b4,tan:d2b48c,teal:008080,thistle:d8bfd8,tomato:ff6347,turquoise:40e0d0,violet:ee82ee,wheat:f5deb3,white:ffffff,whitesmoke:f5f5f5,yellow:ffff00,yellowgreen:9acd32"

        private fun Element.localTag() = tagName.substringAfter(':')
        private fun Element.name() = getAttribute("x:Name").ifEmpty { getAttribute("Name") }
        private fun Element.children(): List<Element> = (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }
        private fun Element.everything(): Sequence<Element> = sequence { yield(this@everything); for (c in children()) yieldAll(c.everything()) }
        private fun Element.all(tag: String): List<Element> = everything().filter { it.localTag() == tag }.toList()
    }
}
