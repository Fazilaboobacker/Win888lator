package com.winlator.star.playnite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PlayniteThemeTest {
    @get:Rule val tmp = TemporaryFolder()

    private val head = "<ResourceDictionary xmlns=\"http://schemas.microsoft.com/winfx/2006/xaml/presentation\" xmlns:x=\"http://schemas.microsoft.com/winfx/2006/xaml\" xmlns:sys=\"clr-namespace:System;assembly=mscorlib\">"
    private fun xaml(body: String) = "\uFEFF$head$body</ResourceDictionary>"

    private fun zip(name: String, vararg files: Pair<String, String>): File = File(tmp.root, name).also { f ->
        ZipOutputStream(f.outputStream()).use { z -> files.forEach { (n, t) -> z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
    }

    private val yaml = "Name: Console\nAuthor: Someone\nVersion: 1.2\nMode: Fullscreen\n"
    private val constants = xaml(
        "<Color x:Key=\"TextColor\">#f5f5f5</Color><SolidColorBrush x:Key=\"TextBrush\" Color=\"{DynamicResource TextColor}\"/>" +
            "<Color x:Key=\"GlyphColor\">Lime</Color>" +
            "<LinearGradientBrush x:Key=\"MainBackgourndBrush\"><GradientStop Color=\"#181A1E\" Offset=\"0.9\"/><GradientStop Color=\"#090C13\" Offset=\"0.0\"/></LinearGradientBrush>" +
            "<Style x:Key=\"TextBlockBaseStyle\" TargetType=\"TextBlock\"><Setter Property=\"FontFamily\" Value=\"{DynamicResource Mine}\"/></Style>" +
            "<FontFamily x:Key=\"Mine\">./Fonts/#Some Font, Segoe UI</FontFamily>" +
            "<Style x:Key=\"RowStyle\"><Setter Property=\"Width\" Value=\"105\"/><Setter Property=\"Height\" Value=\"105\"/></Style>",
    )
    private val main = xaml("<Grid VerticalAlignment=\"Top\"><ListBox ItemContainerStyle=\"{DynamicResource RowStyle}\" SelectedValue=\"{Binding ElementName=PART_ListGameItems, Path=SelectedValue}\"/></Grid><ListBoxEx x:Name=\"PART_ListGameItems\"/>")

    @Test fun aPackageAsPlaynitePacksIt() {
        val z = zip("a.pthm", "theme.yaml" to yaml, "Constants.xaml" to constants, "Views\\Main.xaml" to main, "Fonts\\SomeFont-Light.ttf" to "x",
            "Fonts\\SomeFont-Regular.ttf" to "x", "audio\\navigation.wav" to "x", "Images\\debug.log" to "x")
        val dirs = PlayniteUnpack.unpack(z, File(tmp.root, "out"))
        assertEquals(1, dirs.size)
        assertFalse(File(dirs[0], "Images/debug.log").exists())
        val t = PlayniteTheme.read(dirs[0])!!
        assertEquals("Console", t.name)
        assertTrue(t.fullscreen)
        assertEquals(listOf(0xFF090C13.toInt(), 0xFF181A1E.toInt()), t.background)
        assertEquals(0xFFF5F5F5.toInt(), t.text)
        assertEquals(0xFF00FF00.toInt(), t.accent)
        assertEquals(PlayniteTheme.Layout.ROW, t.layout)
        assertEquals(PlayniteTheme.RowAt.TOP, t.rowAt)
        assertTrue(t.square)
        assertEquals("Fonts/SomeFont-Regular.ttf", t.fontRegular)
        assertEquals("Fonts/SomeFont-Light.ttf", t.fontLight)
        assertEquals("audio/navigation.wav", t.navigationSound)
        assertNull(t.picture)
    }

    @Test fun aRepoWithTwoThemes() {
        val z = zip("r.zip", "repo-HEAD/README.md" to "x", "repo-HEAD/one/theme.yaml" to yaml, "repo-HEAD/one/Constants.xaml" to constants,
            "repo-HEAD/two/theme.yaml" to yaml.replace("Console", "Two").replace("Fullscreen", "Desktop"), "repo-HEAD/two/Constants.xaml" to constants)
        val t = PlayniteUnpack.unpack(z, File(tmp.root, "out")).mapNotNull { PlayniteTheme.read(it) }
        assertEquals(setOf("Console", "Two"), t.map { it.name }.toSet())
        assertFalse(t.first { it.name == "Two" }.fullscreen)
    }

    @Test fun nothingLeavesTheFolder() {
        val z = zip("e.zip", "theme.yaml" to yaml, "Constants.xaml" to constants, "..\\..\\evil.xaml" to "x", "../evil2.xaml" to "x")
        PlayniteUnpack.unpack(z, File(tmp.root, "in/out"))
        assertFalse(File(tmp.root, "evil.xaml").exists() || File(tmp.root, "in/evil2.xaml").exists() || File(tmp.root, "in/evil.xaml").exists())
    }

    @Test fun notATheme() {
        try { PlayniteUnpack.unpack(zip("n.zip", "a.txt" to "x"), File(tmp.root, "out")); fail() } catch (e: IOException) { assertNotNull(e.message) }
        assertNull(PlayniteTheme.read(tmp.root))
    }

    /** A theme with broken files, a loop in its resources or an XML entity still gives a look, Playnite's own where it says nothing. */
    @Test fun aBrokenTheme() {
        val d = tmp.newFolder("b")
        File(d, "theme.yaml").writeText(yaml)
        File(d, "Constants.xaml").writeText(xaml("<SolidColorBrush x:Key=\"TextBrush\" Color=\"{DynamicResource A}\"/><SolidColorBrush x:Key=\"A\" Color=\"{DynamicResource TextBrush}\"/>"))
        File(d, "Media.xaml").writeText("<!DOCTYPE a [<!ENTITY b SYSTEM \"file:///etc/passwd\">]><a>&b;</a>")
        File(d, "Bad.xaml").writeText("<ResourceDictionary>")
        val t = PlayniteTheme.read(d)!!
        assertEquals(0xFFEBEBEB.toInt(), t.text)
        assertEquals(PlayniteTheme.Layout.GRID, t.layout)
    }

    @Test fun textIsAlwaysReadable() {
        val d = tmp.newFolder("c")
        File(d, "theme.yaml").writeText(yaml)
        File(d, "Constants.xaml").writeText(xaml("<Color x:Key=\"TextColor\">#222</Color><SolidColorBrush x:Key=\"MainBackgourndBrush\" Color=\"#111\"/>"))
        val t = PlayniteTheme.read(d)!!
        assertTrue(PlayniteTheme.contrast(t.text, t.background[0]) >= 4.5)
    }

    @Test fun addresses() {
        assertEquals(listOf("https://codeload.github.com/davidkgriggs/PS5ish/zip/HEAD"), PlayniteUnpack.downloads("https://github.com/davidkgriggs/PS5ish"))
        assertEquals(listOf("https://codeload.github.com/davidkgriggs/PS5ish/zip/HEAD"), PlayniteUnpack.downloads(" github.com/davidkgriggs/PS5ish/tree/main/ "))
        assertEquals(listOf("https://github.com/a/b/releases/download/v1/x.pthm"), PlayniteUnpack.downloads("https://github.com/a/b/releases/download/v1/x.pthm"))
        assertTrue(PlayniteUnpack.downloads("hello").isEmpty())
        assertTrue(PlayniteUnpack.downloads("file:///sdcard/a.zip").isEmpty())
    }
}
