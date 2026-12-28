// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import local.music.core.Server
import local.music.core.Settings
import local.music.core.serverAddress
import java.io.IOException
import java.util.UUID

@Composable
fun SettingsScreen() {
    val saved by Library.saved.collectAsStateWithLifecycle()
    Page(stringResource(R.string.settings)) { SettingsContent(saved.settings, saved.servers) }
}

@Composable
fun ColumnScope.SettingsContent(settings: Settings, servers: List<Server>) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val resources = LocalResources.current
    var forgetting by remember { mutableStateOf(false) }
    Section(stringResource(R.string.set_playing)) {
        row { SwitchLine(stringResource(R.string.set_offload), stringResource(R.string.set_offload_detail), settings.offload, R.drawable.sym_battery_saver) { on -> Library.set { it.copy(offload = on) } } }
        row { SwitchLine(stringResource(R.string.set_float), stringResource(R.string.set_float_detail), settings.float, R.drawable.sym_high_quality) { on -> Library.set { it.copy(float = on) } } }
        row { SwitchLine(stringResource(R.string.set_silence), stringResource(R.string.set_silence_detail), settings.skipSilence, R.drawable.sym_hearing) { on -> Library.set { it.copy(skipSilence = on) } } }
        row { SwitchLine(stringResource(R.string.set_stop), stringResource(R.string.set_stop_detail), settings.stopWithApp, R.drawable.sym_exit_to_app) { on -> Library.set { it.copy(stopWithApp = on) } } }
    }
    Section(stringResource(R.string.set_look)) {
        row { SwitchLine(stringResource(R.string.bars), stringResource(R.string.set_bars_detail), settings.bars, R.drawable.sym_graphic_eq) { on -> Library.set { it.copy(bars = on) } } }
        row { SwitchLine(stringResource(R.string.set_fullscreen), stringResource(R.string.set_fullscreen_detail), settings.fullscreen, R.drawable.sym_fullscreen) { on -> Library.set { it.copy(fullscreen = on) } } }
    }
    Section(stringResource(R.string.set_library)) {
        row { Line(stringResource(R.string.servers), servers.joinToString(", ") { it.name }.ifEmpty { stringResource(R.string.server_none) }, R.drawable.sym_dns, onClick = { nav.go(Screen.Servers) }) }
        row {
            Line(stringResource(R.string.set_rescan), stringResource(R.string.set_rescan_detail), R.drawable.sym_folder, onClick = {
                Library.rescan()
                nav.say(resources.getString(R.string.set_rescan_done))
            })
        }
        row { Line(stringResource(R.string.set_forget), stringResource(R.string.set_forget_detail), R.drawable.sym_history, onClick = { forgetting = true }) }
    }
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    Text("${stringResource(R.string.music)} $version", Modifier.padding(24.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (forgetting) Confirm(stringResource(R.string.set_forget), stringResource(R.string.set_forget_ask), stringResource(R.string.set_forget_do), { forgetting = false }, Library::forgetPlays)
}

@Composable
fun ServersScreen() {
    val saved by Library.saved.collectAsStateWithLifecycle()
    Page(stringResource(R.string.servers)) { ServersContent(saved.servers) }
}

@Composable
fun ColumnScope.ServersContent(servers: List<Server>) {
    val nav = LocalNav.current
    if (servers.isEmpty()) return Empty(R.drawable.sym_dns, stringResource(R.string.server_none)) { Act(stringResource(R.string.server_add), R.drawable.sym_add, main = true) { nav.go(Screen.Server(null)) } }
    Section {
        for (server in servers) row { Line(server.name, joined(stringResource(server.type.title), server.user), R.drawable.sym_dns, onClick = { nav.go(Screen.Server(server.id)) }) }
        row { Line(stringResource(R.string.server_add), icon = R.drawable.sym_add, onClick = { nav.go(Screen.Server(null)) }) }
    }
}

private val Server.Type.title get() = if (this == Server.Type.Subsonic) R.string.server_type_subsonic else R.string.server_type_jellyfin

/** Adds a server, or changes the one with this [id]. */
@Composable
fun ServerScreen(id: String?) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val old = remember(id) { Library.saved.value.servers.firstOrNull { it.id == id } }
    var type by rememberSaveable { mutableStateOf(old?.type ?: Server.Type.Subsonic) }
    var url by rememberSaveable { mutableStateOf(old?.url.orEmpty()) }
    var user by rememberSaveable { mutableStateOf(old?.user.orEmpty()) }
    var name by rememberSaveable { mutableStateOf(old?.name.orEmpty()) }
    var plain by rememberSaveable { mutableStateOf(old?.plain == true) }
    // Not saved with the rest: Android would write it down
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val address = serverAddress(url)
    val wrong = url.isNotBlank() && address == null

    fun connect() {
        address ?: return
        busy = true
        error = null
        scope.launch {
            try {
                val server = Server(old?.id ?: UUID.randomUUID().toString(), name.trim().ifEmpty { address.substringAfter("://").substringBefore('/').substringBefore(':') }, type, address, user.trim(), old?.secret.orEmpty(), plain && type == Server.Type.Subsonic)
                val greeting = Library.keep(server, password.takeIf { it.isNotEmpty() || old == null })
                nav.stack.removeAll { it is Screen.Server || it == Screen.Servers || it == Screen.Settings }
                nav.say(resources.getString(R.string.server_connected, greeting))
            } catch (e: IOException) {
                error = reason(context, e)
            }
            busy = false
        }
    }

    Page(stringResource(if (old == null) R.string.server_add else R.string.server_edit), actions = { if (old != null) SymButton(R.drawable.sym_delete, stringResource(R.string.delete)) { deleting = true } }) {
        Column(Modifier.padding(horizontal = 12.dp)) {
            Choices(Server.Type.entries.map { stringResource(it.title) }, type.ordinal) { type = Server.Type.entries[it] }
            if (type == Server.Type.Subsonic) Text(stringResource(R.string.server_types), Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Section {
            row {
                Column(Modifier.padding(16.dp)) {
                    Entry(url, { url = it }, stringResource(R.string.server_url), error = if (wrong) stringResource(R.string.server_no_address) else null, support = if (address?.startsWith("http://", ignoreCase = true) == true) stringResource(R.string.server_http) else null)
                    Entry(user, { user = it }, stringResource(R.string.server_user), Modifier.padding(top = 8.dp))
                    Entry(password, { password = it }, stringResource(if (old == null) R.string.server_password else R.string.server_password_same), Modifier.padding(top = 8.dp), secret = true)
                    Entry(name, { name = it }, stringResource(R.string.server_name), Modifier.padding(top = 8.dp), action = ImeAction.Done, words = true, onDone = ::connect)
                }
            }
            if (type == Server.Type.Subsonic) row { SwitchLine(stringResource(R.string.server_plain), stringResource(R.string.server_plain_detail), plain, R.drawable.sym_key) { plain = it } }
        }
        error?.let { Banner(it, R.drawable.sym_error, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), bad = true) }
        Row(Modifier.fillMaxWidth().padding(12.dp)) {
            if (busy) Box(Modifier.padding(12.dp)) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp) }
            Act(stringResource(if (busy) R.string.server_connecting else R.string.server_connect), if (busy) null else R.drawable.sym_link, Modifier.weight(1f), main = true, enabled = !busy && address != null && user.isNotBlank(), onClick = ::connect)
        }
    }
    if (deleting && old != null) Confirm(stringResource(R.string.server_edit), stringResource(R.string.server_delete_ask, old.name), stringResource(R.string.remove), { deleting = false }) {
        nav.back()
        Library.forget(old)
    }
}
