package com.winlator.star.lock

import android.view.KeyEvent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LockTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun touchAlwaysGetsIn() {
        for (c in LockRules.Circle.values()) for (s in listOf(true, false)) assertTrue("$c $s", LockRules.swipeOn(s, c) || c != LockRules.Circle.OFF)
        assertFalse(LockConfig(swipe = false, circle = LockRules.Circle.HOLD).swipeOn)
        assertTrue(LockConfig(swipe = false, circle = LockRules.Circle.OFF).swipeOn)
    }

    @Test fun showsOnlyAsHomeAndNeverInACall() {
        assertTrue(LockRules.show(on = true, isHome = true, inCall = false))
        assertFalse(LockRules.show(on = false, isHome = true, inCall = false))
        assertFalse(LockRules.show(on = true, isHome = false, inCall = false))
        assertFalse(LockRules.show(on = true, isHome = true, inCall = true))
    }

    @Test fun thePhoneOpensItOnlyWithAPin() {
        assertTrue(LockRules.openedByPhone(locked = true, hasPin = true))
        // Without a PIN Android says "unlocked" at every wake-up.
        assertFalse(LockRules.openedByPhone(locked = true, hasPin = false))
        assertFalse(LockRules.openedByPhone(locked = false, hasPin = true))
    }

    /** Closing the lock screen once ended the game under it. */
    @Test fun theGameSurvivesTheLockScreenGoing() {
        assertTrue(com.winlator.star.home.FrontTasks.isFront("com.winlator.star.lock.LockActivity"))
        assertTrue(com.winlator.star.home.FrontTasks.isFront("com.winlator.star.home.HomeActivity"))
        for (c in listOf("com.winlator.star.MainActivity", "com.winlator.star.XServerDisplayActivity", null)) assertFalse(com.winlator.star.home.FrontTasks.isFront(c))
    }

    @Test fun swipes() {
        val h = 1644f; val d = 4f
        assertTrue(LockRules.swipeOpens(500f, h, 0f, d))
        assertTrue("a quick flick", LockRules.swipeOpens(150f, h, 6000f, d))
        assertFalse("a slow, short one", LockRules.swipeOpens(150f, h, 500f, d))
        assertFalse("a twitch", LockRules.swipeOpens(20f, h, 9000f, d))
        assertFalse("downwards", LockRules.swipeOpens(0f, h, -9000f, d))
    }

    @Test fun axesAreButtons() {
        assertEquals(0, LockRules.axisKey(0f, 0f, 0f, 0f))
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, LockRules.axisKey(0f, -1f, 0f, 0f))
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, LockRules.axisKey(1f, 0f, 0f, 0f))
        assertEquals(KeyEvent.KEYCODE_BUTTON_L2, LockRules.axisKey(0f, 0f, 1f, 0f))
        assertEquals("a trigger resting on a finger", 0, LockRules.axisKey(0f, 0f, 0.3f, 0.3f))
    }

    @Test fun keysThatMayNotBePicked() {
        for (k in listOf(0, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER)) assertFalse(LockRules.mayPick(k))
        for (k in listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_BUTTON_3)) assertTrue(LockRules.mayPick(k))
        assertEquals("Button 3", LockRules.keyName(KeyEvent.KEYCODE_BUTTON_3))
        assertEquals("C", LockRules.keyName(KeyEvent.KEYCODE_C))
    }

    @Test fun picturesByTheHour() {
        assertEquals(listOf(3, 0, 1, 2, 3), listOf(2, 6, 12, 18, 23).map { LockRules.byHour(it, 4) })
        assertEquals(0, LockRules.byHour(23, 1))
        assertEquals(0, LockRules.byHour(5, 0))
        for (h in 0..23) for (n in 1..6) assertTrue(LockRules.byHour(h, n) in 0 until n)
    }

    @Test fun colours() {
        assertEquals(0xFFFAE8D8.toInt(), LockTheme.color("#fae8d8"))
        assertEquals(0x88FFFFFF.toInt(), LockTheme.color("#88ffffff"))
        assertEquals(0xFFFFFFFF.toInt(), LockTheme.color("white"))
        assertNull(LockTheme.color("root.fg"))
        assertNull(LockTheme.color(null))
        assertEquals(0xFF123456.toInt(), LockTheme.color(LockTheme.hex(0xFF123456.toInt())))
    }

    @Test fun pathsStayInside() {
        assertTrue(LockTheme.safe("font/a b.ttf"))
        for (p in listOf("", "/etc/x", "../x", "a/../../x", "a//b", "a\\b")) assertFalse(p, LockTheme.safe(p))
        assertEquals(emptyList<String>(), LockTheme.fromJson(JSONObject("""{"id":"x","bg":["../../secret.png"]}"""))!!.bg)
    }

    @Test fun roundTrip() {
        val a = LockTheme("x", "Näme", listOf("bg.mp4"), "font/f.ttf", LockTheme.Place.BR, LockTheme.Style.BAR, 0xFF010203.toInt(), 0xFF040506.toInt(), 123, false, 0xFF070809.toInt(), 99)
        val b = LockTheme.fromJson(JSONObject(a.toJson().toString()))!!
        assertEquals(a.toJson().toString(), b.toJson().toString())
        assertNull(LockTheme.fromJson(JSONObject("{}")))
    }

    @Test fun theListInTheApp() {
        val f = listOf("src/main/assets/lock/qylock.json", "app/src/main/assets/lock/qylock.json").map { File(it) }.first { it.isFile }
        val j = JSONObject(f.readText())
        assertTrue(Regex("[0-9a-f]{40}").matches(j.getString("commit")))
        val a = j.getJSONArray("themes")
        val all = (0 until a.length()).map { LockTheme.fromJson(a.getJSONObject(it))!! }
        assertEquals(44, all.size)
        assertEquals(44, all.map { "qylock-" + LockTheme.slug(it.id) }.toSet().size)
        assertEquals(40, all.count { it.bg.isNotEmpty() })
        for ((i, t) in all.withIndex()) {
            assertEquals("a file name was refused in ${t.id}", a.getJSONObject(i).getJSONArray("bg").length(), t.bg.size)
            assertTrue(t.id, t.bytes > 0 || (t.bg.isEmpty() && t.font.isEmpty()))
        }
        // Dark ink on a bright picture, bright ink on a dark one.
        assertFalse(all.first { it.id == "pixel-sakura" }.light)
        assertTrue(all.first { it.id == "winter" }.light)
    }

    private fun dir(vararg files: Pair<String, String>): File = tmp.newFolder().also { d -> files.forEach { (n, t) -> File(d, n).apply { parentFile!!.mkdirs(); writeText(t) } } }

    @Test fun picturesTopFollowsThePhone() {
        // Android counts clockwise from upright: 270 is ordinary landscape, 90 the other way round.
        assertFalse(LockRules.turned(270, was = true))
        assertTrue(LockRules.turned(90, was = false))
        // Upright, upside down, on the way there, or lying flat: as it was.
        for (d in listOf(0, 20, 180, 340, 359, -1)) for (was in listOf(true, false)) assertEquals("$d", was, LockRules.turned(d, was))
    }

    @Test fun readsAThemeFolder() {
        val d = dir(
            "theme.conf" to "[General]\n# a note\nbackground=bg.mp4\ntype=video\ncolor=#df7a8c\n", "bg.mp4" to "v", "preview.jpg" to "a much longer file than the video",
            "font/P.ttf" to "f", "metadata.desktop" to "[SddmGreeterTheme]\nName=sakura\n",
            "Main.qml" to "property color slate: \"#32354c\"\nText { id: c\n text: Qt.formatTime(new Date(), \"HH:mm\")\n color: root.slate; font.pixelSize: 9 }",
        )
        val t = LockThemeReader.read(d, "zip-x", "x")!!
        assertEquals(listOf("bg.mp4"), t.bg)
        assertEquals("font/P.ttf", t.font)
        assertEquals("sakura", t.name)
        assertEquals(0xFF32354C.toInt(), t.clock)
        assertEquals(0xFFDF7A8C.toInt(), t.second)
    }

    @Test fun readsAFolderWithOnlyAPicture() {
        assertEquals(listOf("sub/wall.png"), LockThemeReader.read(dir("sub/wall.png" to "p"), "a", "b")!!.bg)
        assertNull(LockThemeReader.read(dir("notes.conf" to "x"), "a", "b"))
        assertNotNull(LockThemeReader.read(dir("bg.png" to "p", "Main.qml" to "nothing here"), "a", "b"))
    }
}
