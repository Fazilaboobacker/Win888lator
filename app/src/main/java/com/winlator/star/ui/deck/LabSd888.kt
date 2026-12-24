package com.winlator.star.ui.deck

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.winlator.star.sd888.Sd888Prefs
import com.winlator.star.ui.Sd888Ui

/** The Deck / Lab in-game menu's look for the Snapdragon 888 options (ui.Sd888Panel). Saved for every game or for this one. */
internal object LabSd888Ui : Sd888Ui {
    private val scopes: List<SaveScope>
        @Composable get() {
            val own by Sd888Prefs.own.collectAsState()
            return listOf(if (own) SaveScope.GAME else SaveScope.ALL)
        }

    @Composable override fun Group(title: String, content: @Composable () -> Unit) {
        IgSectionLabel(title)
        IgCard { content() }
    }

    @Composable override fun Toggle(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
        IgToggleRow(title, checked, hint = hint, scopes = scopes, onChange = onChange)

    @Composable override fun Choice(title: String, hint: String?, options: List<String>, selected: Int, onPick: (Int) -> Unit) {
        IgDivider()
        IgRow(title, hint = hint, scopes = scopes, wideControl = true) {
            IgChips(options.mapIndexed { i, o -> i to o }, selected) { onPick(it) }
        }
    }

    @Composable override fun Number(title: String, hint: String?, value: Float, range: ClosedFloatingPointRange<Float>,
                                    step: Float, format: (Float) -> String, onPick: (Float) -> Unit) {
        var live by remember(value) { mutableFloatStateOf(value) }
        IgDivider()
        IgSliderRow(title = title, value = live, range = range, step = step, format = format,
            onChange = { live = it }, onFinished = { onPick(live); live = value }, hint = hint, scopes = scopes)
    }

    @Composable override fun Note(text: String) = IgNote(text)

    @Composable override fun Action(title: String, hint: String?, label: String, onClick: () -> Unit) {
        IgDivider()
        IgRow(title, hint = hint) { IgButton(label, null, onClick) }
    }
}
