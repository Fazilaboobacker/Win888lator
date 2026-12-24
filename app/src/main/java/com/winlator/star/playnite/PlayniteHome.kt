package com.winlator.star.playnite

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.view.KeyEvent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.winlator.star.container.Shortcut
import com.winlator.star.home.HomeSwitchButton
import com.winlator.star.ui.deck.LibrarySort
import com.winlator.star.ui.deck.LocalDeckActions
import com.winlator.star.ui.deck.gameSortKeyOf
import com.winlator.star.ui.deck.lastPlayedLabel
import com.winlator.star.ui.deck.playtimeLabel
import com.winlator.star.ui.deck.readPlayStats
import com.winlator.star.ui.deck.settings.DeckSettingsRoutes
import com.winlator.star.ui.deck.sortGames
import com.winlator.star.ui.deck.storeLabelOf
import com.winlator.star.ui.screens.GameMenuAction
import com.winlator.star.ui.screens.GamesScreenRequests
import com.winlator.star.ui.screens.ShortcutActionDialogs
import com.winlator.star.ui.screens.ShortcutLaunchDialogs
import com.winlator.star.ui.screens.ShortcutsViewModel
import com.winlator.star.ui.screens.rememberShortcutActions
import com.winlator.star.ui.screens.rememberShortcutLauncher
import com.winlator.star.ui.simple.L
import com.winlator.star.ui.simple.LabArt
import com.winlator.star.ui.simple.LabGameMenu
import com.winlator.star.ui.simple.LabPicture
import com.winlator.star.ui.simple.LabRoutes
import com.winlator.star.ui.simple.LabTitles
import com.winlator.star.ui.simple.SimpleCover
import com.winlator.star.ui.simple.SimpleSession
import com.winlator.star.ui.simple.rememberLabDevice
import kotlinx.coroutines.delay
import java.io.File

/** The theme's font for this home, or Android's nearest to the Windows one it asks for. */
@Composable
private fun rememberThemeFont(t: PlayniteThemes.Installed): FontFamily = remember(t.id, t.theme.version) {
    fun font(rel: String?, w: FontWeight) = t.file(rel)?.let { f -> f.takeIf { runCatching { android.graphics.Typeface.createFromFile(it) }.getOrNull() != null }?.let { Font(it, w) } }
    val fonts = listOfNotNull(font(t.theme.fontLight, FontWeight.Light), font(t.theme.fontRegular, FontWeight.Normal), font(t.theme.fontBold, FontWeight.Bold))
    if (fonts.isEmpty()) FontFamily.SansSerif else FontFamily(fonts)
}

/** Behind the theme's home, edge to edge: the game's art, else the theme's own picture or colours. */
@Composable
internal fun PlayniteBackdrop(t: PlayniteThemes.Installed, modifier: Modifier = Modifier) {
    val state by PlayniteThemes.state.collectAsState()
    val th = t.theme
    val colors = th.background.map { Color(it) }
    val page = if (colors.size == 1) Brush.verticalGradient(listOf(colors[0], colors[0])) else Brush.verticalGradient(colors)
    val base = Color(th.background[th.background.size / 2])
    Box(modifier.background(page)) {
        val own = remember(t.id, th.picture) { t.file(th.picture) }
        if (own != null) AsyncImage(own, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        val sel = LabArt.selected
        val tick = LabArt.tick
        val look = remember(sel?.file?.path, tick, LabArt.mode) { sel?.let { LabArt.look(it) } }
        var shown by remember { mutableStateOf(look) }
        LaunchedEffect(look?.key) { delay(140); shown = look }
        val row = state.row
        Crossfade(targetState = shown, animationSpec = tween(420), label = "playniteArt") { l ->
            if (l != null) LabPicture(l.pics, Modifier.fillMaxSize().graphicsLayer { alpha = if (row) 1f else 0.45f })
        }
        // The theme's page colour over the art's edges, so its text stays readable on any picture.
        if (shown != null || own != null) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to base.copy(alpha = 0.72f), 0.3f to base.copy(alpha = 0.28f), 0.6f to base.copy(alpha = 0.3f), 1f to base.copy(alpha = 0.85f))))
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to base.copy(alpha = 0.6f), 0.55f to Color.Transparent)))
        }
    }
}

private val PRESS = setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

/** Something on the theme's home a controller can reach: the theme's outline and growth on focus, A and X as elsewhere. */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.themeTile(
    focus: Color, shape: Shape, grow: Float, requester: FocusRequester? = null,
    onFocus: (() -> Unit)? = null, onMenu: (() -> Unit)? = null, onTap: (() -> Unit)? = null, onPress: () -> Unit,
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val p by animateFloatAsState(if (focused) 1f else 0f, tween(150), label = "themeFocus")
    this.then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
        .onFocusChanged {
            if (it.isFocused && !focused) { onFocus?.invoke(); com.winlator.star.sound.UiSounds.focusGained() }
            focused = it.isFocused
        }
        .graphicsLayer { val k = 1f + (grow - 1f) * p; scaleX = k; scaleY = k }
        .border(2.5.dp, focus.copy(alpha = p), shape)
        .onKeyEvent { ev ->
            val k = ev.nativeKeyEvent
            val first = k.action == KeyEvent.ACTION_DOWN && k.repeatCount == 0
            when {
                k.keyCode in PRESS -> { if (first) onPress(); true }
                k.keyCode == KeyEvent.KEYCODE_BUTTON_X && onMenu != null -> { if (first) onMenu(); true }
                else -> false
            }
        }
        .combinedClickable(remember { MutableInteractionSource() }, indication = null, onClick = onTap ?: onPress, onLongClick = onMenu)
}

/**
 * The home screen in the look of the imported Playnite theme: a row of games with the chosen one large (PS5ish and other
 * console themes) or a grid of covers. Same games, launch and menus as Lab's home.
 */
@Composable
internal fun PlayniteHome(
    t: PlayniteThemes.Installed,
    onNavigate: (String) -> Unit,
    onOpenContainer: (Int) -> Unit,
    onDrawer: () -> Unit,
    onSearch: () -> Unit,
    vm: ShortcutsViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by PlayniteThemes.state.collectAsState()
    val th = t.theme
    val font = rememberThemeFont(t)
    val ink = Color(th.text)
    val dim = Color(th.textDim)
    val focus = Color(th.focus)

    val shortcuts by vm.shortcuts.collectAsState(initial = SimpleSession.lastShortcuts)
    LaunchedEffect(shortcuts) { if (shortcuts.isNotEmpty()) SimpleSession.lastShortcuts = shortcuts }
    val launcher = rememberShortcutLauncher()
    LaunchedEffect(shortcuts) { launcher.resumePendingRelaunch(shortcuts) }
    val actions = rememberShortcutActions(vm)
    val deckActions = LocalDeckActions.current
    val owner = LocalLifecycleOwner.current
    var resumeTick by remember { mutableIntStateOf(0) }
    var resumed by remember { mutableStateOf(true) }
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) { vm.refresh(); resumeTick++; resumed = true }
            if (e == Lifecycle.Event.ON_PAUSE) resumed = false
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val stats = remember(shortcuts, resumeTick) { readPlayStats(context, shortcuts) }
    LaunchedEffect(shortcuts) { LabTitles.refresh(context, shortcuts) }
    val games = remember(shortcuts, stats) { sortGames(shortcuts, LibrarySort.RECENT) { gameSortKeyOf(it, stats) } }
    LaunchedEffect(games) { games.forEach { LabArt.resolve(context, it) } }
    var selPath by rememberSaveable { mutableStateOf<String?>(null) }
    val game = games.firstOrNull { it.file.path == selPath } ?: games.firstOrNull()
    LaunchedEffect(game?.file?.path) { LabArt.selected = game }
    var menuFor by remember { mutableStateOf<Shortcut?>(null) }
    val first = remember { FocusRequester() }
    val enter = deckActions.enterTick.intValue
    // Nothing can hold the focus while the screen is used by touch; the first press of a controller starts at the first game.
    val keys = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    LaunchedEffect(resumeTick, enter, games.isNotEmpty(), keys) { delay(if (keys) 30 else 120); runCatching { first.requestFocus() } }
    val dev = rememberLabDevice()
    if (state.music) ThemeMusic(t.file(th.music), resumed)

    val addGame = { GamesScreenRequests.pending = GamesScreenRequests.Request(GameMenuAction.ADD_GAME) }
    val play: (Shortcut) -> Unit = { launcher.requestLaunch(it) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val portrait = maxHeight > maxWidth
        // Playnite's themes are drawn for a 1080-line screen; small things are kept big enough for a finger.
        val u = (if (portrait) maxWidth else maxHeight) / 1080f
        val side = if (portrait) 16.dp else (u * 110f).coerceIn(24.dp, 72.dp)
        val shape = RoundedCornerShape((u * th.corner.toFloat() * 1.6f).coerceIn(2.dp, 18.dp))

        @Composable
        fun icon(i: ImageVector, label: String, onClick: () -> Unit) = Box(
            Modifier.size(42.dp).clip(CircleShape).themeTile(focus, CircleShape, 1f, onPress = onClick), contentAlignment = Alignment.Center,
        ) { Icon(i, contentDescription = label, tint = ink, modifier = Modifier.size(22.dp)) }

        @Composable
        fun TopBar() = Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = side), verticalAlignment = Alignment.CenterVertically) {
            icon(Icons.Filled.Menu, L("Menu"), onDrawer)
            Spacer(Modifier.width(10.dp))
            Text(L("Games"), color = ink, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1)
            if (!portrait) {
                Spacer(Modifier.width(22.dp))
                Box(Modifier.themeTile(focus, RoundedCornerShape(6.dp), 1f) { com.winlator.star.ui.simple.LabLibrary.apps = false; onNavigate(LabRoutes.LIBRARY) }.padding(horizontal = 8.dp, vertical = 5.dp)) {
                    Text(L("Library"), color = dim, fontFamily = font, fontSize = 20.sp, maxLines = 1)
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.themeTile(focus, RoundedCornerShape(6.dp), 1f) { com.winlator.star.ui.simple.LabLibrary.apps = true; onNavigate(LabRoutes.LIBRARY) }.padding(horizontal = 8.dp, vertical = 5.dp)) {
                    Text(L("Apps"), color = dim, fontFamily = font, fontSize = 20.sp, maxLines = 1)
                }
            }
            Spacer(Modifier.weight(1f))
            icon(Icons.Filled.Search, L("Search"), onSearch)
            icon(Icons.Filled.Settings, L("Settings")) { onNavigate(DeckSettingsRoutes.APP) }
            HomeSwitchButton(size = 42.dp, icon = 22.dp, off = dim)
            Spacer(Modifier.width(10.dp))
            if (dev != null) {
                if (dev.battery >= 0 && !portrait) Text("${dev.battery}%", color = dim, fontFamily = font, fontSize = 15.sp, modifier = Modifier.padding(end = 12.dp))
                Text(dev.time, color = ink, fontFamily = font, fontSize = 18.sp, maxLines = 1)
            }
        }

        @Composable
        fun Cover(s: Shortcut, m: Modifier, square: Boolean) {
            val tick = LabArt.tick
            val pics = remember(s.file.path, tick, square) { ((if (square) LabArt.models(s, "icon") else emptyList()) + LabArt.models(s, "cover")).map { LabArt.Pic(it) } }
            Box(m.clip(shape).background(Color(th.panel))) { LabPicture(pics, Modifier.fillMaxSize(), onNone = { SimpleCover(s, Modifier.fillMaxSize(), title = false) }) }
        }

        @Composable
        fun AddTile(m: Modifier) = Box(m.clip(shape).background(Color(th.panel).copy(alpha = 0.8f)).themeTile(focus, shape, 1f, requester = if (games.isEmpty()) first else null, onPress = addGame), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Add, contentDescription = L("Add a game"), tint = ink, modifier = Modifier.size(26.dp))
        }

        @Composable
        fun Buttons(s: Shortcut) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val pill = RoundedCornerShape(50)
            // Playnite's console themes turn the chosen button bright: here the theme's text colour with its page colour on it.
            Box(Modifier.height(48.dp).clip(pill).background(ink).themeTile(focus, pill, 1f) { play(s) }.padding(horizontal = 36.dp), contentAlignment = Alignment.Center) {
                Text(L("Play game"), color = Color(th.background[th.background.size / 2]), fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1)
            }
            Box(Modifier.size(48.dp).clip(CircleShape).background(Color(th.panelLight).copy(alpha = 0.85f)).themeTile(focus, CircleShape, 1f) { menuFor = s }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MoreHoriz, contentDescription = L("Game menu"), tint = ink, modifier = Modifier.size(24.dp))
            }
        }

        @Composable
        fun Info(s: Shortcut) = Column(Modifier.padding(horizontal = side), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val tick = LabArt.tick
            val logo = remember(s.file.path, tick) { LabArt.models(s, "logo").map { LabArt.Pic(it) } }
            val name: @Composable () -> Unit = {
                Text(LabTitles.of(s), color = ink, fontFamily = font, fontWeight = FontWeight.Bold, fontSize = 30.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (logo.isEmpty()) name() else LabPicture(logo, Modifier.widthIn(max = 340.dp).fillMaxWidth().height((u * 210f).coerceIn(56.dp, 130.dp)), ContentScale.Fit, Alignment.BottomStart, onNone = name)
            val st = stats[s.file.path]
            Text(listOfNotNull(playtimeLabel(st?.ms ?: 0L), lastPlayedLabel(context, st?.lastPlayed ?: 0L), storeLabelOf(s)).joinToString("  ·  "), color = dim, fontFamily = font, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Buttons(s)
        }

        @Composable
        fun GameRow() {
            val list = rememberLazyListState()
            val big = if (th.square) (u * 190f).coerceIn(76.dp, 120.dp) else (u * 290f).coerceIn(96.dp, 200.dp)
            // The others: as much smaller as the theme makes them.
            val small = big / th.focusScale.coerceIn(1.12f, 1.7f)
            val ratio = if (th.square) 1f else 0.7f
            LaunchedEffect(games.firstOrNull()?.file?.path) { if (selPath == null && games.isNotEmpty()) list.scrollToItem(0) }
            Column {
                LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(horizontal = side),
                    verticalAlignment = if (th.rowAt == PlayniteTheme.RowAt.BOTTOM) Alignment.Bottom else Alignment.Top, modifier = Modifier.fillMaxWidth().height(big + 4.dp)) {
                    itemsIndexed(games, key = { _, s -> s.file.path }) { i, s ->
                        val on = s.file.path == game?.file?.path
                        val h: Dp by animateDpAsState(if (on) big else small, tween(170), label = "themeRow")
                        Cover(s, Modifier.height(h).width(h * ratio).themeTile(focus, shape, 1f, requester = if (i == 0) first else null,
                            onFocus = { selPath = s.file.path }, onMenu = { menuFor = s }, onTap = { if (on) onNavigate(LabRoutes.game(s.file.path)) else selPath = s.file.path }) { play(s) }, th.square)
                    }
                    item(key = "add") { AddTile(Modifier.height(small).width(small * ratio)) }
                }
                if (game != null) Text(LabTitles.of(game), color = ink, fontFamily = font, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = side, end = side, top = 6.dp))
            }
        }

        if (state.row) {
            Column(Modifier.fillMaxSize().padding(bottom = (u * 70f).coerceIn(12.dp, 34.dp))) {
                TopBar()
                Spacer(Modifier.height(6.dp))
                val low = th.rowAt == PlayniteTheme.RowAt.BOTTOM
                if (th.rowAt == PlayniteTheme.RowAt.CENTER) Spacer(Modifier.weight(0.5f))
                if (!low) GameRow()
                Spacer(Modifier.weight(1f))
                if (game != null) Info(game)
                if (low) { Spacer(Modifier.height(16.dp)); GameRow() }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                TopBar()
                val cell = (u * 250f).coerceIn(96.dp, 150.dp)
                LazyVerticalGrid(GridCells.Adaptive(cell), Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = side, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(games, key = { _, s -> s.file.path }) { i, s ->
                        val on = s.file.path == game?.file?.path
                        Cover(s, Modifier.fillMaxWidth().height(cell * 1.42f).themeTile(focus, shape, th.focusScale.coerceIn(1.02f, 1.15f), requester = if (i == 0) first else null,
                            onFocus = { selPath = s.file.path }, onMenu = { menuFor = s }, onTap = { if (on) onNavigate(LabRoutes.game(s.file.path)) else selPath = s.file.path }) { play(s) }, false)
                    }
                    item(key = "add") { AddTile(Modifier.fillMaxWidth().height(cell * 1.42f)) }
                }
                if (game != null) Row(Modifier.fillMaxWidth().background(Color(th.panel).copy(alpha = 0.82f)).padding(horizontal = side, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(LabTitles.of(game), color = ink, fontFamily = font, fontSize = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(end = 16.dp))
                    Buttons(game)
                }
            }
        }
    }

    menuFor?.let { s ->
        LabGameMenu(
            shortcut = s,
            subtitle = storeLabelOf(s) + " · " + playtimeLabel(stats[s.file.path]?.ms ?: 0L),
            onDismiss = { menuFor = null },
            onPlay = { menuFor = null; play(s) },
            onAction = { menuFor = null; actions.perform(it, s) },
            onContainer = { menuFor = null; onOpenContainer(s.container.id) },
            onDetails = { tab -> menuFor = null; onNavigate(LabRoutes.details(s.file.path, tab)) },
        )
    }
    ShortcutActionDialogs(actions)
    ShortcutLaunchDialogs(launcher, onRemove = { vm.remove(it, context) })
}

/** The theme's music, softly and in a loop, only while its home is on screen. */
@Composable
private fun ThemeMusic(file: File?, playing: Boolean) {
    if (file == null || !playing) return
    DisposableEffect(file) {
        val mp = MediaPlayer()
        runCatching {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            mp.setDataSource(file.path)
            mp.isLooping = true
            mp.setVolume(0.3f, 0.3f)
            mp.setOnPreparedListener { runCatching { it.start() } }
            mp.prepareAsync()
        }
        onDispose { runCatching { mp.release() } }
    }
}
