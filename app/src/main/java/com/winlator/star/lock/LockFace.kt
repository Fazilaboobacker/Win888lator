package com.winlator.star.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.hardware.input.InputManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.InputDevice
import android.view.TextureView
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import coil.compose.AsyncImage
import com.winlator.star.ui.deck.SoraFamily
import com.winlator.star.ui.simple.L
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val HOLD_MS = 450

/**
 * Shows [content] in landscape on a screen that stays upright. The picture's top is at the phone's right side, where it is in
 * ordinary landscape; [turned] puts it at the left side. A screen that is wide already shows it as it is.
 */
@Composable
internal fun Sideways(turned: Boolean, content: @Composable () -> Unit) {
    // The bottom of the picture is a side of the phone, where a swipe would otherwise be Android's "back".
    Box(
        Modifier.fillMaxSize().systemGestureExclusion().layout { m, c ->
            val w = c.maxWidth
            val h = c.maxHeight
            if (w >= h) { val p = m.measure(c); layout(w, h) { p.place(0, 0) } }
            else {
                val p = m.measure(Constraints.fixed(h, w))
                layout(w, h) { p.placeWithLayer((w - h) / 2, (h - w) / 2) { rotationZ = if (turned) -90f else 90f } }
            }
        },
    ) { content() }
}

/** The lock screen as it works: swiping lifts the clock away, the circle fills while it is held. */
@Composable
internal fun LockLive(look: LockThemes.Installed, cfg: LockConfig, playing: Boolean, again: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val open by rememberUpdatedState(onOpen)
    val up = remember { Animatable(0f) }
    val hold = remember { Animatable(0f) }
    LaunchedEffect(again) { hold.snapTo(0f); up.animateTo(0f, spring()) }
    val density = LocalDensity.current.density
    val swipe = if (!cfg.swipeOn) Modifier else Modifier.pointerInput(Unit) {
        val tracker = VelocityTracker()
        // Counted here and not read back from the animation, which runs behind while the phone is busy with a game.
        var pulled = 0f
        detectVerticalDragGestures(
            onDragStart = { tracker.resetTracking(); pulled = 0f },
            onDragEnd = {
                val h = size.height.toFloat()
                if (LockRules.swipeOpens(pulled, h, -tracker.calculateVelocity().y, density)) {
                    scope.launch { up.animateTo(1f, tween(160)) }
                    open()
                } else scope.launch { up.animateTo(0f, spring()) }
            },
            onDragCancel = { scope.launch { up.animateTo(0f, spring()) } },
        ) { change, dy ->
            change.consume()
            tracker.addPosition(change.uptimeMillis, change.position)
            pulled = (pulled - dy).coerceIn(0f, size.height.toFloat())
            val to = pulled / size.height
            scope.launch { up.snapTo(to) }
        }
    }
    val haptic = LocalHapticFeedback.current
    val circle = Modifier.pointerInput(cfg.circle) {
        awaitEachGesture {
            awaitFirstDown()
            if (cfg.circle == LockRules.Circle.TAP) {
                if (waitForUpOrCancellation() != null) open()
            } else {
                // Timed by the clock, not by the animation: with Android's animations turned off that would be over at once.
                var held = false
                val fill = scope.launch {
                    launch { hold.animateTo(1f, tween(HOLD_MS, easing = LinearEasing)) }
                    delay(HOLD_MS.toLong())
                    held = true
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    open()
                }
                waitForUpOrCancellation()
                if (!held) { fill.cancel(); scope.launch { hold.animateTo(0f, tween(160)) } }
            }
        }
    }
    LockFace(look, cfg, playing, live = true, lift = { up.value }, fill = { hold.value }, circle = circle, onOpen = { open() }, modifier = modifier.then(swipe))
}

/**
 * The picture, the clock and the ways in, sized to the box it gets: the whole screen, or a small preview in the settings
 * ([live] false: no video, no movement).
 */
@Composable
internal fun LockFace(
    look: LockThemes.Installed,
    cfg: LockConfig,
    playing: Boolean,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    lift: () -> Float = { 0f },
    fill: () -> Float = { 0f },
    circle: Modifier = Modifier,
    onOpen: () -> Unit = {},
) {
    val t = look.theme
    val now = rememberMinute(playing)
    val cal = remember(now) { Calendar.getInstance().apply { timeInMillis = now } }
    val ink = Color(t.clock)
    val second = Color(t.second)
    val place = cfg.place ?: t.place
    val power = rememberPower()
    val pad = rememberPad()
    BoxWithConstraints(modifier.background(Color(t.plain))) {
        val k = constraints.maxHeight / 1080f
        val density = LocalDensity.current
        // [units] of a 1080-line screen; on the real screen never smaller than [least].
        fun len(units: Float, least: Dp = 0.dp): Dp = with(density) { (units * k).toDp() }.let { if (live) maxOf(it, least) else it }
        fun text(units: Float, least: Dp = 0.dp): TextUnit = with(density) { len(units, least).toSp() }

        Backdrop(look, cal.get(Calendar.HOUR_OF_DAY), playing, live, lift)
        // The clock stays readable over any picture.
        val shade = if (t.light) Color.Black else Color.White
        val strong = if (t.light) 0.42f else 0.28f
        if (t.drawn.isEmpty()) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to shade.copy(alpha = if (place.y < 0) strong else strong / 2), 0.42f to Color.Transparent, 0.62f to Color.Transparent, 1f to shade.copy(alpha = strong))))

        val side = len(96f, 28.dp)
        val edge = len(72f, 22.dp)
        Box(Modifier.fillMaxSize().graphicsLayer { val v = lift(); translationY = -v * size.height * 0.5f; alpha = (1f - v * 1.6f).coerceIn(0f, 1f) }) {
            LockClock(
                t, look, cal, place, big = (if (t.style == LockTheme.Style.STACK) t.size * 1.25f else t.size * 1.55f).coerceAtMost(if (t.style == LockTheme.Style.STACK) 250f else 270f),
                text = ::text, ring = len(880f),
                modifier = Modifier.align(BiasAlignment(place.x.toFloat(), place.y.toFloat()))
                    .padding(horizontal = side, vertical = if (place == LockTheme.Place.BC) len(210f, 84.dp) else edge),
            )

            Row(
                Modifier.align(if (place.x > 0 && place.y < 0) Alignment.TopStart else Alignment.TopEnd).padding(horizontal = side, vertical = edge),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(len(12f, 6.dp)),
            ) {
                val s = len(44f, 18.dp)
                if (pad) Icon(Icons.Filled.SportsEsports, contentDescription = L("Controller connected"), tint = ink, modifier = Modifier.size(s))
                if (power.percent >= 0) {
                    Icon(if (power.charging) Icons.Filled.Bolt else Icons.Filled.BatteryFull, contentDescription = null, tint = ink, modifier = Modifier.size(s))
                    Text("${power.percent}%", color = ink, fontFamily = SoraFamily, fontWeight = FontWeight.SemiBold, fontSize = text(34f, 14.dp), style = plainText(t.light))
                }
            }

            Column(
                Modifier.align(Alignment.BottomCenter).padding(bottom = len(44f, 14.dp)).semantics(mergeDescendants = true) { role = Role.Button; onClick(L("Open")) { onOpen(); true } },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(len(6f, 2.dp)),
            ) {
                if (cfg.swipeOn) {
                    Chevron(ink, len(64f, 28.dp), playing)
                    Text(L("Swipe up"), color = ink, fontFamily = SoraFamily, fontWeight = FontWeight.SemiBold, fontSize = text(34f, 14.dp), style = plainText(t.light))
                }
                if (cfg.key != 0 && (pad || !live)) Text(
                    L("Press %1\$s", LockRules.keyName(cfg.key)), color = ink, fontFamily = SoraFamily, fontWeight = FontWeight.SemiBold, fontSize = text(32f, 13.dp),
                    style = plainText(t.light),
                    modifier = Modifier.background((if (t.light) Color.Black else Color.White).copy(alpha = 0.32f), RoundedCornerShape(50)).padding(horizontal = len(28f, 12.dp), vertical = len(8f, 4.dp)),
                )
            }

            if (cfg.circle != LockRules.Circle.OFF) {
                val d = len(210f, 84.dp)
                val label = if (cfg.circle == LockRules.Circle.TAP) L("Tap to open") else L("Hold to open")
                Box(
                    Modifier.align(if (place.x > 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = side).size(d).then(circle)
                        .semantics { contentDescription = label; role = Role.Button; onClick(label) { onOpen(); true } },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val w = size.minDimension * 0.035f
                        drawCircle((if (t.light) Color.Black else Color.White).copy(alpha = 0.25f), radius = size.minDimension / 2 - w)
                        drawCircle(ink.copy(alpha = 0.55f), radius = size.minDimension / 2 - w, style = Stroke(w))
                        val f = fill()
                        if (f > 0f) drawArc(second, -90f, 360f * f, false, topLeft = Offset(w, w), size = Size(size.width - 2 * w, size.height - 2 * w), style = Stroke(w * 2.4f, cap = StrokeCap.Round))
                    }
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = ink, modifier = Modifier.size(d * 0.32f))
                }
            }
        }
    }
}

private fun plainText(light: Boolean) = TextStyle(
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    shadow = if (light) Shadow(Color.Black.copy(alpha = 0.45f), Offset(0f, 2f), 10f) else null,
)

@Composable
private fun Chevron(ink: Color, size: Dp, moving: Boolean) {
    val y = if (moving) rememberInfiniteTransition(label = "chevron").animateFloat(0f, -0.28f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "chevronY") else remember { mutableFloatStateOf(0f) }
    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null, tint = ink, modifier = Modifier.size(size).graphicsLayer { translationY = y.value * this.size.height })
}

@Composable
private fun LockClock(
    t: LockTheme, look: LockThemes.Installed, cal: Calendar, place: LockTheme.Place, big: Float, text: (Float, Dp) -> TextUnit, ring: Dp, modifier: Modifier,
) {
    val context = LocalContext.current
    val font = remember(look.id, t.font) { lockFont(look.file(t.font)) }
    val day = DateFormat.is24HourFormat(context)
    val hour = DateFormat.format(if (day) "HH" else "h", cal).toString()
    val minute = DateFormat.format("mm", cal).toString()
    val date = remember(cal, t.caps) { DateFormat.format(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEMMMMd"), cal).toString().let { if (t.caps) it.uppercase() else it } }
    val ink = Color(t.clock)
    val second = Color(t.second)
    val side = when { t.style == LockTheme.Style.ORBIT || place.x == 0 -> Alignment.CenterHorizontally; place.x < 0 -> Alignment.Start; else -> Alignment.End }
    val align = when (side) { Alignment.Start -> TextAlign.Start; Alignment.End -> TextAlign.End; else -> TextAlign.Center }

    @Composable
    fun Digits(s: androidx.compose.ui.text.AnnotatedString, units: Float) {
        val px = text(units, 0.dp)
        Text(s, color = ink, fontFamily = font, fontSize = px, lineHeight = px, maxLines = 1, softWrap = false, textAlign = align, style = plainText(t.light))
    }

    @Composable
    fun Block() = Column(horizontalAlignment = side) {
        fun plain(s: String) = buildAnnotatedString { append(s) }
        when (t.style) {
            LockTheme.Style.STACK -> { Digits(plain(hour), big); Digits(buildAnnotatedString { withStyle(SpanStyle(color = second)) { append(minute) } }, big) }
            LockTheme.Style.BAR -> Digits(buildAnnotatedString { append(hour); withStyle(SpanStyle(color = ink.copy(alpha = 0.6f), fontWeight = FontWeight.Light)) { append("|") }; withStyle(SpanStyle(color = second)) { append(minute) } }, big)
            LockTheme.Style.SPACE -> Digits(plain("$hour $minute"), big)
            else -> Digits(plain("$hour:$minute"), big)
        }
        Text(date, color = second, fontFamily = font, fontSize = text((big * 0.2f).coerceIn(30f, 42f), 15.dp), textAlign = align, maxLines = 1, softWrap = false, style = plainText(t.light), modifier = Modifier.padding(top = 4.dp))
    }

    if (t.style != LockTheme.Style.ORBIT) { Box(modifier) { Block() }; return }
    // A ring of sixty marks, lit up to the minute.
    Box(modifier.size(ring), contentAlignment = Alignment.Center) {
        val m = cal.get(Calendar.MINUTE)
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2
            for (i in 0 until 60) {
                val a = (i / 60.0 * 2 * PI - PI / 2)
                val long = i % 5 == 0
                val from = r * if (long) 0.90f else 0.945f
                val dir = Offset(cos(a).toFloat(), sin(a).toFloat())
                val on = i <= m
                drawLine(if (i == m) second else ink.copy(alpha = if (on) 0.85f else 0.22f), center + dir * from, center + dir * (r * 0.985f), strokeWidth = r * if (i == m) 0.016f else 0.007f, cap = StrokeCap.Round)
            }
        }
        Block()
    }
}

/** The theme's own font, or the app's when it has none (or Android can't read it). */
private fun lockFont(f: File?): FontFamily =
    f?.takeIf { file -> runCatching { Typeface.createFromFile(file) }.getOrNull().let { it != null && it != Typeface.DEFAULT } }?.let { FontFamily(Font(it)) } ?: SoraFamily

// ── the picture ──

@Composable
private fun Backdrop(look: LockThemes.Installed, hour: Int, playing: Boolean, live: Boolean, lift: () -> Float) {
    val t = look.theme
    if (t.drawn.isNotEmpty()) {
        Canvas(Modifier.fillMaxSize()) { if (t.drawn == "ridge") ridge(lift()) }
        return
    }
    val file = remember(look.id, hour) { look.background(hour) } ?: return
    if (!LockTheme.isVideo(file.name)) {
        AsyncImage(file, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        return
    }
    AsyncImage(look.poster(file), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    if (live) LockVideo(file, playing, Modifier.fillMaxSize())
}

/** The theme's video: silent, looping, only while [playing]. */
@OptIn(UnstableApi::class)
@Composable
private fun LockVideo(file: File, playing: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    var shown by remember(file.path) { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(16f / 9f) }
    val player = remember(file.path) {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            volume = 0f
            // No sound track at all, so music that is playing goes on.
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
        }
    }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onRenderedFirstFrame() { shown = true }
            override fun onVideoSizeChanged(v: VideoSize) { if (v.height > 0) ratio = v.width * v.pixelWidthHeightRatio / v.height }
            override fun onPlayerError(error: PlaybackException) { shown = false; android.util.Log.w("LockScreen", "video", error) }
        }
        player.addListener(l)
        onDispose { player.removeListener(l); player.release() }
    }
    LaunchedEffect(player, playing) {
        if (playing) { if (player.playbackState == Player.STATE_IDLE) player.prepare(); player.play() } else player.pause()
    }
    // The screen went off: the decoder goes back to whoever needs it. The last picture stays the poster.
    LaunchedEffect(playing) { if (!playing) { delay(3000); shown = false; player.stop() } }
    val a by animateFloatAsState(if (shown) 1f else 0f, tween(350), label = "lockVideo")
    AndroidView(
        factory = { ctx ->
            AspectRatioFrameLayout(ctx).apply {
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                val v = TextureView(ctx)
                addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER))
                tag = v
            }
        },
        update = { it.setAspectRatio(ratio); player.setVideoTextureView(it.tag as TextureView) },
        modifier = modifier.graphicsLayer { alpha = a },
    )
}

/** The app's own picture: a moon over five rows of hills that part a little while swiping. */
private fun DrawScope.ridge(lift: Float) {
    val w = size.width
    val h = size.height
    drawRect(Brush.verticalGradient(0f to Color(0xFF10172B), 0.45f to Color(0xFF3A3557), 0.72f to Color(0xFFB4685A), 1f to Color(0xFFF0A66B)))
    // Stars: the same ones every time.
    var seed = 7L
    fun next(): Float { seed = (seed * 1103515245L + 12345L) and 0x7fffffffL; return seed / 2147483647f }
    repeat(90) { val x = next() * w; val y = next() * h * 0.46f; val r = (0.6f + next() * 1.3f) * h / 900f; drawCircle(Color.White.copy(alpha = 0.25f + next() * 0.55f), r, Offset(x, y)) }
    val moon = Offset(w * 0.68f, h * (0.34f - 0.10f * lift))
    drawCircle(Brush.radialGradient(listOf(Color(0x55FFE3BD), Color.Transparent), center = moon, radius = h * 0.34f), h * 0.34f, moon)
    drawCircle(Color(0xFFFBE9D2), h * 0.085f, moon)
    val rows = listOf(Color(0xFF8A5562), Color(0xFF5F4360), Color(0xFF3D3150), Color(0xFF241F3A), Color(0xFF120F20))
    rows.forEachIndexed { i, c ->
        val base = h * (0.60f + i * 0.085f) + lift * h * 0.05f * (i + 1)
        val high = h * (0.085f - i * 0.006f)
        val path = Path().apply {
            moveTo(0f, h)
            var x = 0f
            while (x <= w + 12f) {
                val u = x / h
                val y = sin(u * (2.1f + i * 0.7f) + i * 1.9f) * 0.55f + sin(u * (5.3f + i) + i * 0.7f) * 0.28f + sin(u * (11f + i * 2) + i * 3.1f) * 0.10f
                lineTo(x, base - y * high)
                x += 12f
            }
            lineTo(w, h)
            close()
        }
        drawPath(path, c)
    }
}

// ── what it shows ──

/** The time, new every minute. After the screen was off it is right at once. */
@Composable
private fun rememberMinute(awake: Boolean): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(awake) { while (true) { now = System.currentTimeMillis(); delay(60_000 - now % 60_000 + 30) } }
    return now
}

private class Power(val percent: Int, val charging: Boolean)

@Composable
private fun rememberPower(): Power {
    val context = LocalContext.current
    var p by remember { mutableStateOf(Power(-1, false)) }
    DisposableEffect(Unit) {
        fun read(i: Intent?) {
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) p = Power(level * 100 / scale, i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        }
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = read(i) }
        read(context.registerReceiver(r, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
        onDispose { runCatching { context.unregisterReceiver(r) } }
    }
    return p
}

@Composable
private fun rememberPad(): Boolean {
    val context = LocalContext.current
    var on by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val m = context.getSystemService(InputManager::class.java)
        fun read() {
            on = InputDevice.getDeviceIds().any { id -> InputDevice.getDevice(id)?.let { d -> !d.isVirtual && (d.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD || d.sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK) } == true }
        }
        val l = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) = read()
            override fun onInputDeviceRemoved(id: Int) = read()
            override fun onInputDeviceChanged(id: Int) = read()
        }
        read()
        m?.registerInputDeviceListener(l, Handler(Looper.getMainLooper()))
        onDispose { m?.unregisterInputDeviceListener(l) }
    }
    return on
}
