package dev.mycroblog.app.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mycroblog.app.R
import dev.mycroblog.core.designsystem.SectionHeader
import kotlinx.coroutines.launch

/**
 * The notifications that this device shows. [turnOn] asks for the permission or opens the settings of the system, as
 * far as the system lets the app, and [register] registers the device anew and answers whether that worked.
 */
@Stable
class DeviceNotifications(val turnOn: () -> Unit, val openSettings: () -> Unit, val register: suspend () -> Boolean) {
    var enabled by mutableStateOf(false)
}

private enum class Registering { IDLE, BUSY, DONE, FAILED }

@Composable
internal fun DeviceNotificationSettings(device: DeviceNotifications) {
    val scope = rememberCoroutineScope()
    var registering by remember { mutableStateOf(Registering.IDLE) }
    Column {
        SectionHeader(stringResource(R.string.push_device))
        if (!device.enabled) {
            ListItem(
                modifier = Modifier.clickable(onClick = device.turnOn),
                leadingContent = { Icon(Icons.Outlined.NotificationsOff, null) },
                supportingContent = { Text(stringResource(R.string.push_turn_on)) },
            ) { Text(stringResource(R.string.push_off)) }
            return@Column
        }
        ListItem(
            modifier = Modifier.clickable(onClick = device.openSettings),
            leadingContent = { Icon(Icons.Outlined.NotificationsActive, null) },
            supportingContent = { Text(stringResource(R.string.push_open_settings)) },
        ) { Text(stringResource(R.string.push_on)) }
        val busy = registering == Registering.BUSY
        ListItem(
            modifier = Modifier.clickable(enabled = !busy) {
                registering = Registering.BUSY
                scope.launch { registering = if (device.register()) Registering.DONE else Registering.FAILED }
            },
            leadingContent = { Icon(Icons.Outlined.Refresh, null) },
            trailingContent = if (busy) {
                { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
            } else {
                null
            },
            supportingContent = {
                val text = when (registering) {
                    Registering.IDLE -> R.string.push_register_help
                    Registering.BUSY -> R.string.push_registering
                    Registering.DONE -> R.string.push_registered
                    Registering.FAILED -> R.string.push_register_failed
                }
                Text(stringResource(text), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            },
        ) { Text(stringResource(R.string.push_register)) }
    }
}
