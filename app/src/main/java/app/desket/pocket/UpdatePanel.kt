package app.desket.pocket

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
private fun updates() = (LocalContext.current.applicationContext as PocketApplication).updates

@Composable
internal fun updateSummary(): String {
    val state by updates().state.collectAsState()
    return when (state.phase) {
        UpdatePhase.Available -> stringResource(R.string.update_available, state.release?.version.orEmpty())
        UpdatePhase.Downloading -> stringResource(R.string.update_downloading, state.progress)
        UpdatePhase.Ready -> stringResource(R.string.update_ready)
        UpdatePhase.Current -> stringResource(R.string.update_current)
        UpdatePhase.Checking -> stringResource(R.string.update_checking)
        UpdatePhase.Failed -> stringResource(R.string.update_failed)
        UpdatePhase.Idle -> stringResource(R.string.update_check)
    }
}

@Composable
internal fun UpdatePanel() {
    val service = updates()
    val state by service.state.collectAsState()
    val context = LocalContext.current
    val access = remember { GithubAccess(context.applicationContext) }
    var mode by remember { mutableStateOf(access.mode) }
    var proxies by remember { mutableStateOf(access.proxies.joinToString("\n")) }
    GroupedSurface {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.update_auto), Modifier.weight(1f))
                Switch(checked = state.automatic, onCheckedChange = service::setAutomatic)
            }
            Text(stringResource(R.string.github_access_method))
            OutlinedButton(onClick = {
                mode = when (mode) { GithubAccessMode.Auto -> GithubAccessMode.Official; GithubAccessMode.Official -> GithubAccessMode.Proxy; GithubAccessMode.Proxy -> GithubAccessMode.Auto }
                access.configure(mode, proxies)
            }) { Text(stringResource(when (mode) { GithubAccessMode.Auto -> R.string.github_access_auto; GithubAccessMode.Official -> R.string.github_access_official; GithubAccessMode.Proxy -> R.string.github_access_proxy })) }
            if (mode == GithubAccessMode.Proxy) {
                OutlinedTextField(value = proxies, onValueChange = { proxies = it }, label = { Text(stringResource(R.string.github_access_proxies)) }, modifier = Modifier.fillMaxWidth())
                TextButton(onClick = { access.configure(mode, proxies) }) { Text(stringResource(R.string.github_access_save)) }
            }
            Text(stringResource(R.string.github_access_cache, 7), style = MaterialTheme.typography.bodySmall)
            if (state.phase != UpdatePhase.Idle) Text(updateSummary())
            when (state.phase) {
                UpdatePhase.Checking -> LinearProgressIndicator(Modifier.fillMaxWidth())
                UpdatePhase.Downloading -> LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                UpdatePhase.Available -> {
                    state.release?.notes?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Button(onClick = service::download) { Text(stringResource(R.string.update_download)) }
                }
                UpdatePhase.Ready -> {
                    Button(onClick = service::install) { Text(stringResource(R.string.update_install)) }
                    TextButton(onClick = service::discard) { Text(stringResource(R.string.update_discard)) }
                }
                UpdatePhase.Current, UpdatePhase.Failed, UpdatePhase.Idle ->
                    OutlinedButton(onClick = { service.checkUpdates() }) { Text(stringResource(R.string.update_check)) }
            }
        }
    }
}
