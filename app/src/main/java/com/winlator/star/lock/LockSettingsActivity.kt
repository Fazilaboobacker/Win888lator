package com.winlator.star.lock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.winlator.star.home.HomeLauncher
import com.winlator.star.ui.simple.L
import com.winlator.star.ui.simple.LabBar
import com.winlator.star.ui.simple.LabButton
import com.winlator.star.ui.simple.LabDialog
import com.winlator.star.ui.simple.LabToolHeading
import com.winlator.star.ui.simple.LabToolRow
import com.winlator.star.ui.simple.labTile
import com.winlator.star.ui.theme.WinlatorTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Appearance > Lock screen, for every interface style: on or off, the ways to open it, and how it looks. */
class LockSettingsActivity : ComponentActivity() {
    /** While true the next controller button is the one that opens the lock screen. */
    private val learning = mutableStateOf(false)
    private val resumed = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.winlator.star.core.AppOrientation.apply(this)
        LockThemes.refresh(this)
        setContent {
            WinlatorTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    LockSettings(resumed.value, onLearn = { learning.value = true }, onBack = { finish() })
                    if (learning.value) LearnButton { learning.value = false }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        HomeLauncher.refresh()
        resumed.value++
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!learning.value) return super.dispatchKeyEvent(event)
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) learning.value = false
        else if (event.action == KeyEvent.ACTION_DOWN && LockRules.mayPick(event.keyCode)) learned(event.keyCode)
        else if (!LockRules.mayPick(event.keyCode) && event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        return true
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (!learning.value) return super.dispatchGenericMotionEvent(ev)
        LockActivity.motionKey(ev).takeIf { it != 0 }?.let { learned(it) }
        return true
    }

    private fun learned(key: Int) {
        LockScreen.set { it.copy(key = key) }
        // Its release still belongs to the question, not to the page behind it.
        window.decorView.postDelayed({ learning.value = false }, 350)
    }

    companion object {
        fun open(c: Context) = c.startActivity(Intent(c, LockSettingsActivity::class.java).apply { if (c !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }
}

@Composable
private fun LearnButton(onClose: () -> Unit) {
    val cfg by LockScreen.config.collectAsState()
    val cs = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f)).clickable(enabled = true, onClick = onClose), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(24.dp)) {
            Text(L("Press the controller button you want"), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            Text(if (cfg.key == 0) L("Now: none") else L("Now: %1\$s", LockRules.keyName(cfg.key)), color = cs.primary, fontSize = 18.sp)
            Text(L("Tap anywhere to keep it as it is"), color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp)
        }
    }
}

@Composable
private fun LockSettings(resumed: Int, onLearn: () -> Unit, onBack: () -> Unit) {
    var catalog by remember { mutableStateOf(false) }
    if (catalog) { BackHandler { catalog = false }; Catalog { catalog = false } } else Main(resumed, onLearn, onBack) { catalog = true }
}

@Composable
private fun Main(resumed: Int, onLearn: () -> Unit, onBack: () -> Unit, onCatalog: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cfg by LockScreen.config.collectAsState()
    val s by LockThemes.state.collectAsState()
    val home by HomeLauncher.isHome.collectAsState()
    var circleOpen by remember { mutableStateOf(false) }
    var keyOpen by remember { mutableStateOf(false) }
    var placeOpen by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<LockThemes.Installed?>(null) }
    val cs = MaterialTheme.colorScheme
    val pin = remember(resumed) { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true }
    val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { HomeLauncher.settle(context) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        HomeLauncher.refresh()
        if (HomeLauncher.isHome.value) HomeLauncher.settle(context)
        else if (r.resultCode != Activity.RESULT_OK) runCatching { settings.launch(HomeLauncher.settingsIntent()) }
    }
    fun becomeHome() = scope.launch {
        HomeLauncher.prepare(context)
        delay(400)
        runCatching { ask.launch(HomeLauncher.askIntent(context)) }.onFailure { runCatching { settings.launch(HomeLauncher.settingsIntent()) } }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) LockThemes.importFile(context, uri) { id -> LockScreen.set { it.copy(theme = id) } }
    }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(150); runCatching { first.requestFocus() } }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LabButton(L("Back"), icon = Icons.AutoMirrored.Filled.ArrowBack, onClick = onBack)
                Text(L("Lock screen"), color = cs.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            val look = remember(cfg.theme, s.installed) { LockThemes.find(context, cfg.theme) }
            LockFace(look, cfg, playing = false, modifier = Modifier.fillMaxWidth().aspectRatio(21f / 9f).clip(RoundedCornerShape(6.dp)))
            LabToolRow(
                L("Win888lator's lock screen"),
                L("Shows when you press the power button. Sony's own lock and PIN stay underneath."),
                toggle = cfg.on, requester = first,
            ) {
                LockScreen.set { it.copy(on = !cfg.on) }
                if (!cfg.on) { if (home) HomeLauncher.settle(context) else becomeHome() }
            }
            if (cfg.on && !home) LabToolRow(L("Not working yet: Win888lator has to be the home screen"), L("Tap to choose it"), danger = true) { becomeHome() }
            if (cfg.tripped) Text(L("It switched itself off after it failed to open three times."), color = cs.error, fontSize = 14.sp)
            Row { LabButton(L("Show it now"), icon = Icons.Filled.PlayArrow) { (context as? Activity)?.let { LockScreen.preview(it) } } }

            LabToolHeading(L("Ways to open it"))
            val only = cfg.circle == LockRules.Circle.OFF
            LabToolRow(L("Swipe up"), if (only) L("Stays on while the circle is off, so you can always get in by touch") else null, toggle = cfg.swipeOn) {
                if (!only) LockScreen.set { it.copy(swipe = !cfg.swipe) }
            }
            LabToolRow(L("Circle"), circleName(cfg.circle)) { circleOpen = true }
            LabToolRow(L("Controller button"), if (cfg.key == 0) L("Off") else LockRules.keyName(cfg.key)) { keyOpen = true }

            LabToolHeading(L("The phone's PIN"))
            Text(
                if (pin) L("You type the PIN on Sony's own page, never here. It comes after this lock screen when Sony's lock has closed. For up to 30 minutes without it, set in Android: Security, the gear next to Screen lock, \"Lock after screen timeout\" to 30 minutes and \"Power button instantly locks\" off. Anyone holding the phone can open it in that time.")
                else L("This phone has no PIN, so anyone can open this lock screen."),
                color = cs.onSurfaceVariant, fontSize = 13.sp,
            )
            LabToolRow(L("Open Android's security settings")) {
                runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }.onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
            }

            LabToolHeading(L("Look"))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LabButton(L("qylock themes"), primary = true, icon = Icons.Filled.PhotoLibrary, onClick = onCatalog)
                LabButton(L("My picture or video"), icon = Icons.Filled.Image) { if (s.busy == null) runCatching { picker.launch(arrayOf("image/*", "video/*", "application/zip")) } }
            }
            Text(L("Also takes a theme packed as a .zip"), color = cs.onSurfaceVariant, fontSize = 12.sp)
            if (s.busy == "") Text(L("Importing"), color = cs.onBackground, fontSize = 14.sp)
            s.error?.let { Text(L("Import failed: %1\$s", it), color = cs.error, fontSize = 14.sp) }
            LockTheme.OWN.forEach { t -> LabToolRow(t.name, L("Drawn by the app, no video"), selected = cfg.theme == t.id) { LockScreen.set { it.copy(theme = t.id) } } }
            s.installed.forEach { t -> LabToolRow(t.theme.name, size(t.theme.bytes), selected = cfg.theme == t.id) { menuFor = t } }
            LabToolRow(L("Clock position"), cfg.place?.let { placeName(it) } ?: L("As the theme has it")) { placeOpen = true }
        }
    }

    if (circleOpen) LabDialog(L("Circle"), { circleOpen = false }) {
        LockRules.Circle.values().forEach { c -> LabToolRow(circleName(c), selected = cfg.circle == c) { circleOpen = false; LockScreen.set { it.copy(circle = c) } } }
    }
    if (keyOpen) LabDialog(L("Controller button"), { keyOpen = false }) {
        LabToolRow(L("Choose the button"), if (cfg.key == 0) null else L("Now: %1\$s", LockRules.keyName(cfg.key))) { keyOpen = false; onLearn() }
        LabToolRow(L("Off"), selected = cfg.key == 0) { keyOpen = false; LockScreen.set { it.copy(key = 0) } }
    }
    if (placeOpen) LabDialog(L("Clock position"), { placeOpen = false }) {
        LabToolRow(L("As the theme has it"), selected = cfg.place == null) { placeOpen = false; LockScreen.set { it.copy(place = null) } }
        LockTheme.Place.values().filter { it != LockTheme.Place.CR }.forEach { p -> LabToolRow(placeName(p), selected = cfg.place == p) { placeOpen = false; LockScreen.set { it.copy(place = p) } } }
    }
    menuFor?.let { t ->
        LabDialog(t.theme.name, { menuFor = null }) {
            LabToolRow(L("Use this look")) { menuFor = null; LockScreen.set { it.copy(theme = t.id) } }
            LabToolRow(L("Delete"), danger = true) {
                menuFor = null
                if (cfg.theme == t.id) LockScreen.set { it.copy(theme = LockTheme.OWN.first().id) }
                LockThemes.delete(context, t)
            }
        }
    }
}

/** qylock's themes with their own preview pictures, straight from its GitHub page. */
@Composable
private fun Catalog(onBack: () -> Unit) {
    val context = LocalContext.current
    val cfg by LockScreen.config.collectAsState()
    val s by LockThemes.state.collectAsState()
    val cs = MaterialTheme.colorScheme
    val cat by produceState<LockThemes.Catalog?>(null) { value = withContext(Dispatchers.IO) { runCatching { LockThemes.catalog(context) }.getOrNull() } }
    val first = remember { FocusRequester() }
    LaunchedEffect(cat != null) { delay(150); runCatching { first.requestFocus() } }
    val have = s.installed.map { it.id }.toSet()
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 18.dp)) {
        Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LabButton(L("Back"), icon = Icons.AutoMirrored.Filled.ArrowBack, onClick = onBack)
            Text(L("qylock themes"), color = cs.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            if (s.busy != null) LabButton(L("Stop")) { LockThemes.cancel() }
        }
        Text(
            L("Made by Darkkal44 for Linux. Picking one downloads its picture or video and font to this phone; the clock is drawn by Win888lator, so it won't match exactly."),
            color = cs.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp),
        )
        if (s.busy != null) { Text(L("Downloading %1\$s", cat?.themes?.firstOrNull { it.id == s.busy }?.name ?: ""), color = cs.onBackground, fontSize = 14.sp); LabBar(s.progress, Modifier.fillMaxWidth()) }
        s.error?.let { Text(L("Download failed: %1\$s", it), color = cs.error, fontSize = 14.sp) }
        LazyVerticalGrid(
            GridCells.Adaptive(158.dp), contentPadding = PaddingValues(top = 10.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize(),
        ) {
            val list = cat?.themes.orEmpty()
            items(list, key = { it.id }) { t ->
                val id = LockThemes.localId(t)
                val got = id in have
                Column(
                    Modifier.labTile(
                        onClick = {
                            if (got) LockScreen.set { it.copy(theme = id) }
                            else if (s.busy == null) LockThemes.fetch(context, t) { new -> LockScreen.set { it.copy(theme = new) } }
                        },
                        requester = if (t === list.first()) first else null,
                    ).padding(6.dp),
                ) {
                    AsyncImage(
                        cat?.let { LockThemes.preview(it, t) }, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(4.dp)).background(Color(t.plain)),
                    )
                    Text(t.name, color = cs.onBackground, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
                    Text(
                        when { cfg.theme == id -> L("In use"); got -> L("On this phone"); t.bg.isEmpty() -> L("Clock and colours only") + " · " + size(t.bytes); else -> size(t.bytes) },
                        color = if (cfg.theme == id) cs.primary else cs.onSurfaceVariant, fontSize = 12.sp, maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun size(bytes: Long): String = if (bytes >= 1_000_000) "${(bytes + 500_000) / 1_000_000} MB" else "${maxOf(1, bytes / 1000)} kB"

private fun circleName(c: LockRules.Circle): String = when (c) { LockRules.Circle.OFF -> L("Off"); LockRules.Circle.TAP -> L("Tap it"); LockRules.Circle.HOLD -> L("Hold it for half a second") }

private fun placeName(p: LockTheme.Place): String = when (p) {
    LockTheme.Place.TL -> L("Top left"); LockTheme.Place.TC -> L("Top middle"); LockTheme.Place.TR -> L("Top right")
    LockTheme.Place.CL -> L("Left"); LockTheme.Place.C -> L("Middle"); LockTheme.Place.CR -> L("Right")
    LockTheme.Place.BL -> L("Bottom left"); LockTheme.Place.BC -> L("Bottom middle"); LockTheme.Place.BR -> L("Bottom right")
}
