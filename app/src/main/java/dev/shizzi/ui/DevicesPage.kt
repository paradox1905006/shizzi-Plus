package dev.shizzi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.shizzi.ClientManager
import dev.shizzi.DeviceUi
import dev.shizzi.R
import dev.shizzi.Traffic
import dev.shizzi.parseSize
import dev.shizzi.ui.theme.ScreenPadding
import dev.shizzi.ui.theme.ShizziTheme
import dev.shizzi.ui.theme.Spacing

/**
 * Shizzi+: the hotspot devices screen. Opening it starts polling the helper;
 * leaving it stops, unless a session is running (which polls on its own).
 */
@Composable
fun DevicesPage(toasts: ToastState, onBack: () -> Unit, onOpenHistory: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { ClientManager.get(context) }
    val state by manager.state.collectAsState()

    DisposableEffect(manager) {
        manager.setScreenVisible(true)
        onDispose { manager.setScreenVisible(false) }
    }

    LaunchedEffect(manager) {
        manager.messages.collect { message -> toasts.show(Toast(key = DEVICES_TOAST, message = message)) }
    }

    var selectedMac by remember { mutableStateOf<String?>(null) }
    var isCapEditorOpen by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
        ScreenHeader(
            title = stringResource(R.string.hotspot_devices),
            onBack = onBack,
            action = {
                ShizziIconButton(
                    icon = Icons.Filled.History,
                    contentDescription = stringResource(R.string.history_title),
                    onClick = onOpenHistory,
                )
            },
        )

        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ScreenPadding),
        ) {
            SectionLabel(stringResource(R.string.devices_section_cap))
            SettingsChoice(
                label = SettingsText(
                    title = stringResource(R.string.devices_cap_title),
                    subtitle = when {
                        state.masterCapBytes > 0 && state.isSessionActive -> stringResource(
                            R.string.devices_cap_progress,
                            Traffic.format(state.sessionUsedBytes),
                            Traffic.format(state.masterCapBytes),
                        )
                        else -> stringResource(R.string.devices_cap_hint)
                    },
                ),
                value = if (state.masterCapBytes > 0) Traffic.format(state.masterCapBytes) else stringResource(R.string.devices_off),
                onClick = { isCapEditorOpen = true },
            )

            if (state.error.isNotEmpty()) Note(stringResource(R.string.devices_error, state.error))
            if (!state.isUsageAvailable && state.usageNote.isNotEmpty()) Note(state.usageNote)
            if (!state.isBlockAvailable && state.blockNote.isNotEmpty()) Note(state.blockNote)

            SectionLabel(stringResource(R.string.devices_section_devices))
            if (state.devices.isEmpty()) {
                Note(stringResource(if (state.hasLoaded) R.string.devices_empty else R.string.devices_loading))
                if (state.hasLoaded && state.debug.isNotEmpty()) Note(stringResource(R.string.devices_debug, state.debug))
            }
            state.devices.forEach { device ->
                DeviceRow(device = device, isUsageAvailable = state.isUsageAvailable) { selectedMac = device.mac }
            }

            SectionLabel(stringResource(R.string.devices_section_speed))
            SettingsLabel(
                title = stringResource(R.string.devices_speed_title),
                subtitle = stringResource(R.string.devices_speed_text),
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.md),
            )

            Spacer(Modifier.height(Spacing.xxl))
        }
    }

    state.devices.firstOrNull { device -> device.mac == selectedMac }?.let { device ->
        DeviceSheet(
            device = device,
            manager = manager,
            canBlock = state.isBlockAvailable,
            onDismiss = { selectedMac = null },
        )
    }

    if (isCapEditorOpen) {
        SizeSheet(
            title = stringResource(R.string.devices_cap_title),
            hint = stringResource(R.string.hint_size),
            initial = state.masterCapBytes,
            onSave = manager::setMasterCap,
            onDismiss = { isCapEditorOpen = false },
        )
    }
}

private const val DEVICES_TOAST = "devices"

@Composable
private fun Note(text: String) {
    Text(
        text = text,
        style = ShizziTheme.typography.body,
        color = ShizziTheme.colors.onSurfaceMuted,
        modifier = Modifier.padding(vertical = Spacing.sm),
    )
}

@Composable
private fun DeviceRow(device: DeviceUi, isUsageAvailable: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsLabel(
            title = device.title,
            subtitle = deviceSummary(device, isUsageAvailable),
            modifier = Modifier.weight(1f),
        )
        Text(
            text = statusText(device),
            style = ShizziTheme.typography.body,
            color = ShizziTheme.colors.onSurfaceMuted,
            modifier = Modifier.padding(start = Spacing.sm),
        )
    }
}

@Composable
private fun statusText(device: DeviceUi): String = stringResource(
    when {
        device.isBlockedByLimit -> R.string.devices_status_blocked_limit
        device.isBlocked -> R.string.devices_status_blocked
        device.isConnected -> R.string.devices_status_online
        else -> R.string.devices_status_offline
    },
)

@Composable
private fun deviceSummary(device: DeviceUi, isUsageAvailable: Boolean): String {
    val address = listOf(device.address, device.mac).filter(String::isNotEmpty).joinToString(" · ")
    val usage = when {
        !isUsageAvailable -> stringResource(R.string.devices_usage_unavailable)
        else -> stringResource(
            R.string.devices_usage,
            Traffic.format(device.sessionTx),
            Traffic.format(device.sessionRx),
            Traffic.format(device.totalTx),
            Traffic.format(device.totalRx),
        )
    }
    val limit = if (device.limitBytes > 0) stringResource(R.string.devices_limit, Traffic.format(device.limitBytes)) else ""
    return listOf(address, usage, limit).filter(String::isNotEmpty).joinToString("\n")
}

private enum class DeviceEditor { NONE, LIMIT, NAME }

@Composable
private fun DeviceSheet(device: DeviceUi, manager: ClientManager, canBlock: Boolean, onDismiss: () -> Unit) {
    var editor by remember { mutableStateOf(DeviceEditor.NONE) }

    ThemedBottomSheet(onDismiss = onDismiss) {
        Text(
            text = device.title,
            style = ShizziTheme.typography.heading,
            color = ShizziTheme.colors.onSurface,
        )
        Text(
            text = deviceSummary(device, isUsageAvailable = true),
            style = ShizziTheme.typography.body,
            color = ShizziTheme.colors.onSurfaceMuted,
            modifier = Modifier.padding(top = Spacing.sm, bottom = Spacing.md),
        )

        when (editor) {
            DeviceEditor.LIMIT -> SizeEditor(
                hint = stringResource(R.string.hint_size),
                initial = device.limitBytes,
                onSave = { bytes ->
                    manager.setLimit(device.mac, bytes)
                    editor = DeviceEditor.NONE
                },
                onCancel = { editor = DeviceEditor.NONE },
            )
            DeviceEditor.NAME -> NameEditor(
                initial = device.nickname,
                onSave = { name ->
                    manager.setNickname(device.mac, name)
                    editor = DeviceEditor.NONE
                },
                onCancel = { editor = DeviceEditor.NONE },
            )
            DeviceEditor.NONE -> Column(horizontalAlignment = Alignment.Start) {
                if (canBlock || device.isBlocked) {
                    GhostButton(
                        label = stringResource(if (device.isBlocked) R.string.action_unblock else R.string.action_block),
                        onClick = {
                            manager.setBlocked(device.mac, !device.isBlocked)
                            onDismiss()
                        },
                    )
                }
                GhostButton(label = stringResource(R.string.action_set_limit), onClick = { editor = DeviceEditor.LIMIT })
                GhostButton(label = stringResource(R.string.action_rename), onClick = { editor = DeviceEditor.NAME })
                GhostButton(
                    label = stringResource(R.string.action_reset_usage),
                    onClick = {
                        manager.resetUsage(device.mac)
                        onDismiss()
                    },
                )
                if (device.isBlockedByLimit) Note(stringResource(R.string.devices_unblock_note))
            }
        }
        Spacer(Modifier.height(Spacing.lg))
    }
}

@Composable
private fun SizeSheet(title: String, hint: String, initial: Long, onSave: (Long) -> Unit, onDismiss: () -> Unit) {
    ThemedBottomSheet(onDismiss = onDismiss) {
        Text(text = title, style = ShizziTheme.typography.heading, color = ShizziTheme.colors.onSurface)
        Spacer(Modifier.height(Spacing.md))
        SizeEditor(
            hint = hint,
            initial = initial,
            onSave = { bytes ->
                onSave(bytes)
                onDismiss()
            },
            onCancel = onDismiss,
        )
        Spacer(Modifier.height(Spacing.lg))
    }
}

@Composable
private fun SizeEditor(hint: String, initial: Long, onSave: (Long) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(if (initial > 0) Traffic.format(initial) else "") }
    val parsed = parseSize(text)

    Column {
        ThemedTextField(
            value = text,
            onValueChange = { text = it },
            decoration = TextFieldDecoration(
                placeholder = hint,
                error = if (parsed == null) stringResource(R.string.invalid_size) else null,
                keyboard = KeyboardOptions(keyboardType = KeyboardType.Text),
            ),
        )
        EditorButtons(canSave = parsed != null, onSave = { parsed?.let(onSave) }, onCancel = onCancel)
    }
}

@Composable
private fun NameEditor(initial: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }

    Column {
        ThemedTextField(
            value = text,
            onValueChange = { text = it },
            decoration = TextFieldDecoration(placeholder = stringResource(R.string.hint_name)),
        )
        EditorButtons(canSave = true, onSave = { onSave(text) }, onCancel = onCancel)
    }
}

@Composable
private fun EditorButtons(canSave: Boolean, onSave: () -> Unit, onCancel: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.md),
        horizontalArrangement = Arrangement.End,
    ) {
        GhostButton(label = stringResource(R.string.action_cancel), onClick = onCancel)
        GhostButton(label = stringResource(R.string.action_save), onClick = { if (canSave) onSave() }, isActive = canSave)
    }
}
