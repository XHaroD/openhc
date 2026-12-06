package io.github.gcbond.openhc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.gcbond.openhc.R
import io.github.gcbond.openhc.input.MediaKeys
import io.github.gcbond.openhc.platform.media.MediaKeyForwarder
import io.github.gcbond.openhc.platform.media.MediaKeyMapping
import io.github.gcbond.openhc.settings.MediaKeyPreferences

/**
 * 设置页「方向盘按键」一组：总开关（默认开）和按键映射。
 *
 * 映射解决车机实际键码和手机期望的媒体键码对不上的问题：录入时按下方向盘键，拿到它的真实键码，
 * 再指定当成「下一首」等哪个动作用。改动下一次按键立即生效，不需要重连。
 */
@Composable
internal fun MediaKeySettingsSection() {
    val context = LocalContext.current
    val prefs = remember(context) { MediaKeyPreferences(context) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var mappings by remember { mutableStateOf(prefs.mappings) }
    var showList by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }

    SettingsGroup(stringResource(R.string.settings_media_keys)) {
        SwitchRow(
            title = stringResource(R.string.settings_media_keys_enabled),
            summary = stringResource(R.string.settings_media_keys_summary),
            checked = enabled,
            description = stringResource(R.string.settings_media_keys_hint),
        ) {
            enabled = it
            prefs.enabled = it
        }
        ValueRow(
            title = stringResource(R.string.settings_media_key_mapping),
            value = mappings.size.toString(),
            summary = stringResource(R.string.settings_media_key_mapping_summary),
            description = stringResource(R.string.settings_media_key_mapping_hint),
        ) { showList = true }
    }

    if (showList) {
        MappingListDialog(
            mappings = mappings,
            onAdd = {
                showList = false
                adding = true
            },
            onRemove = { source ->
                val updated = LinkedHashMap(mappings).apply { remove(source) }
                prefs.mappings = updated
                mappings = updated
                MediaKeys.refreshMappings(context)
            },
            onDismiss = { showList = false },
        )
    }
    if (adding) {
        CaptureDialog(
            context = context,
            onSave = { source, target ->
                val updated = LinkedHashMap(mappings).apply { put(source, target) }
                prefs.mappings = updated
                mappings = updated
                MediaKeys.refreshMappings(context)
                adding = false
                showList = true
            },
            onDismiss = {
                adding = false
                showList = true
            },
        )
    }
}

/** 目标动作在零跑 C01 上对应的物理按钮；只标目标键，录入到的源键码不一定等于物理按钮。 */
@Composable
private fun buttonHint(keyCode: Int): String = when (keyCode) {
    MediaKeyForwarder.KEYCODE_MEDIA_NEXT -> stringResource(R.string.settings_media_key_button_next)
    MediaKeyForwarder.KEYCODE_MEDIA_PREVIOUS -> stringResource(R.string.settings_media_key_button_previous)
    MediaKeyForwarder.KEYCODE_MEDIA_PLAY_PAUSE -> stringResource(R.string.settings_media_key_button_play_pause)
    MediaKeyForwarder.KEYCODE_MEDIA_PLAY -> stringResource(R.string.settings_media_key_button_play)
    MediaKeyForwarder.KEYCODE_MEDIA_PAUSE -> stringResource(R.string.settings_media_key_button_pause)
    MediaKeyForwarder.KEYCODE_MEDIA_STOP, MediaKeyForwarder.KEYCODE_MEDIA_FAST_FORWARD, MediaKeyForwarder.KEYCODE_MEDIA_REWIND -> stringResource(R.string.settings_media_key_button_none)
    else -> ""
}

/** 弹框里的一行小字说明，比正文淡一档。 */
@Composable
private fun DialogNote(text: String) {
    Text(text, style = UiType.rowSummary(LocalCompact.current), color = Palette.Muted)
}

/** 已配置的映射列表：一行一条「按下的键 → 当成什么用」，可以删。 */
@Composable
private fun MappingListDialog(
    mappings: Map<Int, Int>,
    onAdd: () -> Unit,
    onRemove: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    DialogCard(
        title = stringResource(R.string.settings_media_key_mapping),
        onDismiss = onDismiss,
        buttons = {
            ActionButton(stringResource(R.string.settings_media_key_cancel), onClick = onDismiss)
            ActionButton(stringResource(R.string.settings_media_key_mapping_add), onClick = onAdd, kind = ActionKind.PRIMARY)
        },
    ) {
        if (mappings.isEmpty()) {
            DialogText(stringResource(R.string.settings_media_key_mapping_empty))
        } else {
            DialogNote(stringResource(R.string.settings_media_key_button_note))
            Spacer(Modifier.height(8.dp))
            mappings.forEach { (source, target) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${MediaKeyMapping.label(source)} → ${MediaKeyMapping.label(target)}${buttonHint(target)}",
                        style = UiType.rowTitle(LocalCompact.current),
                        color = Palette.Text,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    ActionButton(
                        stringResource(R.string.settings_media_key_remove),
                        onClick = { onRemove(source) },
                        kind = ActionKind.DANGER,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

/** 录入弹框：先按键拿到真实键码，再选要映射成的动作。离开弹框就停止录入。 */
@Composable
private fun CaptureDialog(context: android.content.Context, onSave: (Int, Int) -> Unit, onDismiss: () -> Unit) {
    var source by remember { mutableStateOf<Int?>(null) }
    var target by remember { mutableStateOf(MediaKeyMapping.TARGETS.first()) }
    DisposableEffect(context) {
        MediaKeys.beginCapture(context) { code -> source = code }
        onDispose { MediaKeys.cancelCapture() }
    }

    DialogCard(
        title = stringResource(R.string.settings_media_key_mapping_add),
        onDismiss = onDismiss,
        buttons = {
            ActionButton(stringResource(R.string.settings_media_key_cancel), onClick = onDismiss)
            ActionButton(
                stringResource(R.string.action_save),
                onClick = { source?.let { onSave(it, target) } },
                kind = ActionKind.PRIMARY,
                enabled = source != null,
            )
        },
    ) {
        val current = source
        if (current == null) {
            DialogText(stringResource(R.string.settings_media_key_capture_hint))
        } else {
            DialogText(stringResource(R.string.settings_media_key_captured) + " " + MediaKeyMapping.label(current))
            Spacer(Modifier.height(12.dp))
            DialogText(stringResource(R.string.settings_media_key_choose_action))
            Spacer(Modifier.height(4.dp))
            DialogNote(stringResource(R.string.settings_media_key_button_note))
            Spacer(Modifier.height(8.dp))
            MediaKeyMapping.TARGETS.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { code ->
                        val selected = code == target
                        Box(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 42.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) Palette.On else Palette.Button)
                                .clickable(role = androidx.compose.ui.semantics.Role.Button) { target = code }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                MediaKeyMapping.label(code) + buttonHint(code),
                                style = UiType.action(LocalCompact.current),
                                color = if (selected) Palette.OnAccent else Palette.ButtonText,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}
