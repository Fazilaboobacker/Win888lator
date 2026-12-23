package com.winlator.star.playnite

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.winlator.star.ui.simple.L
import com.winlator.star.ui.simple.LabBar
import com.winlator.star.ui.simple.LabButton
import com.winlator.star.ui.simple.LabDialog
import com.winlator.star.ui.simple.LabTextPrompt
import com.winlator.star.ui.simple.LabToolHeading
import com.winlator.star.ui.simple.LabToolRow
import com.winlator.star.ui.theme.WinlatorTheme

/** Appearance > Playnite themes, for every interface style: import, choose, options, delete. */
class PlayniteThemesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { WinlatorTheme { Page { finish() } } }
    }

    companion object {
        fun open(c: Context) = c.startActivity(Intent(c, PlayniteThemesActivity::class.java))
    }
}

@Composable
private fun Page(onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val s by PlayniteThemes.state.collectAsState()
    var linkOpen by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<PlayniteThemes.Installed?>(null) }
    // Any file type: Android has no type for .pthm.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) PlayniteThemes.importFile(context, uri) }
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().background(cs.background).systemBarsPadding().verticalScroll(rememberScrollState()).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LabButton(L("Back"), icon = Icons.AutoMirrored.Filled.ArrowBack, onClick = onBack)
                Text(L("Playnite themes"), color = cs.onBackground, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                L("Gives Home the look of a Playnite theme: its colours, background, fonts, sounds and a row or grid of games. Playnite's own screens only run on Windows, so buttons and animations differ from the original."),
                color = cs.onSurfaceVariant, fontSize = 13.sp,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LabButton(L("Import a file"), primary = true, icon = Icons.Filled.FileOpen) { if (!s.busy) runCatching { picker.launch(arrayOf("*/*")) } }
                LabButton(L("Import from a link"), icon = Icons.Filled.Link) { if (!s.busy) linkOpen = true }
            }
            Text(L("A .pthm file, a .zip, or the theme's GitHub page"), color = cs.onSurfaceVariant, fontSize = 12.sp)
            if (s.busy) { Text(L("Importing"), color = cs.onBackground, fontSize = 14.sp); LabBar(s.progress, Modifier.fillMaxWidth()) }
            s.error?.let { Text(L("Import failed: %1\$s", it), color = cs.error, fontSize = 14.sp) }
            s.message?.let { Text(it, color = cs.primary, fontSize = 14.sp) }

            LabToolHeading(L("Theme"))
            LabToolRow(L("Win888lator's own look"), selected = s.active == null) { PlayniteThemes.off(context) }
            s.themes.forEach { t ->
                val on = s.active?.id == t.id
                LabToolRow(
                    t.theme.name,
                    listOfNotNull(t.theme.author.takeIf { it.isNotEmpty() }, t.theme.version.takeIf { it.isNotEmpty() }, L("Desktop theme: colours and pictures only").takeIf { !t.theme.fullscreen }).joinToString(" · "),
                    selected = on,
                ) { menuFor = t }
            }

            val a = s.active
            if (a != null) {
                LabToolHeading(L("Options"))
                listOf(PlayniteThemes.LAYOUT_AUTO to L("As the theme has it"), PlayniteThemes.LAYOUT_ROW to L("Row of games"), PlayniteThemes.LAYOUT_GRID to L("Grid of covers")).forEach { (v, l) ->
                    LabToolRow(l, selected = s.layout == v) { PlayniteThemes.setLayout(context, v) }
                }
                if (a.theme.navigationSound != null || a.theme.activationSound != null) LabToolRow(L("Theme sounds"), toggle = s.sounds) { PlayniteThemes.setSounds(context, !s.sounds) }
                if (a.theme.music != null) LabToolRow(L("Theme music on Home"), L("Uses a little battery"), toggle = s.music) { PlayniteThemes.setMusic(context, !s.music) }
            }
        }
    }
    menuFor?.let { t ->
        LabDialog(t.theme.name, { menuFor = null }) {
            LabToolRow(L("Use this theme")) { menuFor = null; PlayniteThemes.use(context, t) }
            LabToolRow(L("Delete"), danger = true) { menuFor = null; PlayniteThemes.delete(context, t) }
        }
    }
    if (linkOpen) LabTextPrompt(L("Import from a link"), "", L("Import"), { linkOpen = false }, message = L("A .pthm file, a .zip, or the theme's GitHub page"), placeholder = "https://github.com/davidkgriggs/PS5ish") {
        linkOpen = false
        PlayniteThemes.importLink(context, it)
    }
}
