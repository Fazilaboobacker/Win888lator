package com.winlator.star.apps

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.winlator.star.ui.deck.LocalDeckActions
import com.winlator.star.ui.deck.SoraFamily
import com.winlator.star.ui.simple.L
import com.winlator.star.ui.simple.LabButton
import com.winlator.star.ui.simple.LabTextPrompt
import com.winlator.star.ui.simple.LabToolHeading
import com.winlator.star.ui.simple.MenuAction
import com.winlator.star.ui.simple.SimpleActionSheet
import com.winlator.star.ui.simple.SimpleMuted
import com.winlator.star.ui.simple.SimpleStrong
import com.winlator.star.ui.simple.labTile
import com.winlator.star.ui.simple.toast
import com.winlator.star.ui.theme.WinlatorTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the pane is searching for, kept by its host so that Y and B can reach it. */
internal class AppsSearch { var text by mutableStateOf(""); var open by mutableStateOf(false) }

/**
 * Every app on the phone in a grid: favourites, then A to Z. A opens one, X (or holding it) has the rest: favourites,
 * Games, app info, uninstall, hide. [title] is what the page puts at the top left.
 */
@Composable
internal fun AppsPane(search: AppsSearch, modifier: Modifier = Modifier, title: @Composable (line: String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    remember { PhoneApps.start(context) }
    val s by PhoneApps.state.collectAsState()
    var all by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<PhoneApps.App?>(null) }
    val (fav, rest) = remember(s, search.text, all) { PhoneApps.arrange(s, search.text, all) }
    val first = remember { FocusRequester() }
    LaunchedEffect(s.apps != null) { delay(120); runCatching { first.requestFocus() } }
    BackHandler(enabled = search.text.isNotEmpty()) { search.text = "" }
    val top = fav.firstOrNull() ?: rest.firstOrNull()
    // The grid keeps its place when something is added above it, which would hide a new favourite.
    val grid = rememberLazyGridState()
    LaunchedEffect(s.favourites, search.text) { grid.scrollToItem(0) }

    fun open(a: PhoneApps.App) { if (!PhoneApps.open(context, a)) toast(context, L("Couldn't open %1\$s", a.label)) }

    Column(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val line = if (search.text.isNotEmpty()) L("%1\$s found for \"%2\$s\"", rest.size, search.text) else if (s.apps == null) L("Reading the list") else L("%1\$s apps", fav.size + rest.size)
            val buttons: @Composable () -> Unit = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    if (search.text.isNotEmpty()) LabButton(L("Clear"), icon = Icons.Filled.Close) { search.text = "" }
                    LabButton(L("Search"), icon = Icons.Filled.Search) { search.open = true }
                    if (s.hidden.isNotEmpty()) LabButton(if (all) L("Hide again") else L("Show hidden"), icon = if (all) Icons.Filled.VisibilityOff else Icons.Filled.Visibility) { all = !all }
                }
            }
            if (maxWidth >= 560.dp) Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { title(line) }; buttons() }
            else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { title(line); buttons() }
        }
        LazyVerticalGrid(
            GridCells.Adaptive(96.dp), state = grid, contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize(),
        ) {
            if (fav.isNotEmpty()) {
                item(key = "h-fav", span = { GridItemSpan(maxLineSpan) }) { LabToolHeading(L("Favourites")) }
                items(fav, key = { "f-" + it.key }) { a -> Tile(a, false, if (a === top) first else null, { open(a) }, { menuFor = a }) }
                if (rest.isNotEmpty()) item(key = "h-all", span = { GridItemSpan(maxLineSpan) }) { LabToolHeading(L("All apps")) }
            }
            items(rest, key = { it.key }) { a -> Tile(a, a.key in s.hidden, if (a === top) first else null, { open(a) }, { menuFor = a }) }
        }
    }

    menuFor?.let { a ->
        val isFav = a.key in s.favourites
        val isHidden = a.key in s.hidden
        SimpleActionSheet(
            a.label,
            listOfNotNull(
                MenuAction(L("Open"), { open(a) }),
                MenuAction(if (isFav) L("Remove from favourites") else L("Add to favourites"), { PhoneApps.toggleFavourite(context, a) }),
                MenuAction(L("Add to Games"), {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { runCatching { PhoneApps.addToGames(context, a) }.getOrDefault(false) }
                        toast(context, if (ok) L("%1\$s is in Games now", a.label) else L("%1\$s is in Games already", a.label))
                    }
                }).takeIf { !a.work },
                MenuAction(L("App info"), { PhoneApps.details(context, a) }),
                MenuAction(if (isHidden) L("Stop hiding") else L("Hide"), { PhoneApps.toggleHidden(context, a) }),
                MenuAction(L("Uninstall"), { PhoneApps.uninstall(context, a) }, danger = true).takeIf { !a.system && !a.work },
            ),
            onDismiss = { menuFor = null },
        ) { m -> menuFor = null; m.run() }
    }
    if (search.open) LabTextPrompt(L("Search apps"), search.text, L("Done"), { search.open = false }, valid = { true }, onChange = { search.text = it }) { search.text = it; search.open = false }
}

@Composable
private fun Tile(a: PhoneApps.App, faint: Boolean, requester: FocusRequester?, onOpen: () -> Unit, onMenu: () -> Unit) {
    val px = with(LocalDensity.current) { 56.dp.roundToPx() }
    val icon by produceState(PhoneApps.cachedIcon(a, px), a.key, a.info) { if (value == null) value = withContext(Dispatchers.IO) { PhoneApps.icon(a, px) } }
    Column(
        Modifier.fillMaxWidth().height(108.dp).labTile(onClick = onOpen, onMenu = onMenu, requester = requester).alpha(if (faint) 0.45f else 1f).padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(56.dp)) { icon?.let { Image(it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize()) } }
        Text(a.label, color = SimpleStrong, fontSize = 12.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** The Library's two halves as one line of titles: the one shown is bright, the other one is a press (or L2 / R2) away. */
@Composable
internal fun LibraryTabs(apps: Boolean, line: String, onPick: (Boolean) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(false to L("Games"), true to L("Apps")).forEach { (v, label) ->
                Column(Modifier.labTile(onClick = { onPick(v) }).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text(label, color = if (v == apps) SimpleStrong else SimpleMuted, fontFamily = SoraFamily, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                    Box(Modifier.size(width = 34.dp, height = 3.dp).background(if (v == apps) accent else Color.Transparent))
                }
            }
        }
        Text(line, color = SimpleMuted, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

/** The Library's Apps tab, in the Lab frame: the frame's own hints, Y and L2 / R2. */
@Composable
internal fun LabAppsPage(onPick: (Boolean) -> Unit) {
    val search = remember { AppsSearch() }
    val deck = LocalDeckActions.current
    DisposableEffect(deck) {
        val legend = listOf("B" to L("Back"), "A" to L("Open"), "X" to L("App menu"), "Y" to L("Search"), "L2 R2" to L("Games"), "L1 R1" to L("Section"))
        val find = { search.open = true }
        deck.ownLegend.value = legend
        deck.search.value = find
        onDispose { if (deck.ownLegend.value === legend) deck.ownLegend.value = null; if (deck.search.value === find) deck.search.value = null }
    }
    AppsPane(search, Modifier.padding(horizontal = 18.dp)) { line -> LibraryTabs(apps = true, line = line, onPick = onPick) }
}

/** The same grid on a page of its own, for the interface styles without a Library page (Deck, XMB, Classic). */
class AppsActivity : ComponentActivity() {
    private val search = AppsSearch()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.winlator.star.core.AppOrientation.apply(this)
        open = this
        setContent {
            WinlatorTheme {
                AppsPane(search, Modifier.background(MaterialTheme.colorScheme.background).systemBarsPadding().padding(start = 18.dp, end = 18.dp, top = 12.dp)) { line ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        LabButton(L("Back"), icon = Icons.AutoMirrored.Filled.ArrowBack) { finish() }
                        Column {
                            Text(L("Apps"), color = SimpleStrong, fontFamily = SoraFamily, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                            Text(line, color = SimpleMuted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_Y) { if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) search.open = true; return true }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() { if (open === this) open = null; super.onDestroy() }

    companion object {
        private var open: AppsActivity? = null
        fun show(c: Context) = c.startActivity(Intent(c, AppsActivity::class.java))
        /** The home button goes to the first page, not back to this one. */
        fun close() { open?.finish() }
    }
}

/** The button for it in the top bars, next to the home switch. */
@Composable
fun AppsButton(size: Dp = 40.dp, icon: Dp = 24.dp, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, dpad: Boolean = true) {
    val context = LocalContext.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(size).clip(CircleShape).then(if (dpad) Modifier else Modifier.focusProperties { canFocus = false }).clickable { AppsActivity.show(context) },
    ) { Icon(Icons.Filled.Apps, contentDescription = L("All apps"), tint = tint, modifier = Modifier.size(icon)) }
}
