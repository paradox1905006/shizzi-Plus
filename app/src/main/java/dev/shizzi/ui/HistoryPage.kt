package dev.shizzi.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.shizzi.ClientManager
import dev.shizzi.HistoryEntry
import dev.shizzi.R
import dev.shizzi.Traffic
import dev.shizzi.ui.theme.ScreenPadding
import dev.shizzi.ui.theme.ShizziTheme
import dev.shizzi.ui.theme.Spacing
import java.text.DateFormat
import java.util.Date

/** Shizzi+: the log of finished hotspot sessions, newest first. */
@Composable
fun HistoryPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { ClientManager.get(context) }
    val state by manager.state.collectAsState()

    Column(modifier = Modifier.fillMaxSize().systemBarsPadding()) {
        ScreenHeader(
            title = stringResource(R.string.history_title),
            onBack = onBack,
            action = {
                if (state.history.isNotEmpty()) {
                    ShizziIconButton(
                        icon = Icons.Filled.Delete,
                        contentDescription = stringResource(R.string.history_clear),
                        onClick = manager::clearHistory,
                    )
                }
            },
        )

        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = ScreenPadding),
        ) {
            if (state.history.isEmpty()) {
                Text(
                    text = stringResource(R.string.history_empty),
                    style = ShizziTheme.typography.body,
                    color = ShizziTheme.colors.onSurfaceMuted,
                    modifier = Modifier.padding(vertical = Spacing.lg),
                )
            }
            state.history.forEach { entry -> HistoryRow(entry) }
            Spacer(Modifier.height(Spacing.xxl))
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry) {
    val started = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.startedAt))
    val resources = LocalResources.current
    val devices = entry.devices.joinToString("\n") { device ->
        resources.getString(R.string.history_device_line, device.name, Traffic.format(device.tx), Traffic.format(device.rx))
    }
    val summary = listOf(
        stringResource(
            R.string.history_totals,
            durationText(entry.durationMs),
            Traffic.format(entry.bytesDown),
            Traffic.format(entry.bytesUp),
            entry.peakDevices,
        ),
        entry.endReason,
        devices,
    ).filter(String::isNotEmpty).joinToString("\n")

    SettingsLabel(
        title = started,
        subtitle = summary,
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.md),
    )
}

private fun durationText(millis: Long): String {
    val totalMinutes = millis / MILLIS_PER_MINUTE
    val hours = totalMinutes / MINUTES_PER_HOUR
    val minutes = totalMinutes % MINUTES_PER_HOUR
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}

private const val MILLIS_PER_MINUTE = 60_000L
private const val MINUTES_PER_HOUR = 60L
