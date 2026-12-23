package app.desket.pocket

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@Composable
internal fun SignatureBadge(status: SignatureStatus, compact: Boolean = false) {
    val (icon, label, color) = when (status) {
        SignatureStatus.Verified -> Triple(Icons.Default.CheckCircle, R.string.package_verified,
            if (isSystemInDarkTheme()) Color(0xFF74D79B) else Color(0xFF137443))
        SignatureStatus.Signed -> Triple(PocketIcons.PublisherShield, R.string.package_signed, MaterialTheme.colorScheme.tertiary)
        SignatureStatus.MissingKey -> Triple(PocketIcons.PublisherShield, R.string.package_missing_key, MaterialTheme.colorScheme.tertiary)
        SignatureStatus.Unsigned -> Triple(PocketIcons.UnknownPublisher, R.string.package_unsigned, MaterialTheme.colorScheme.onSurfaceVariant)
        SignatureStatus.Invalid -> Triple(PocketIcons.PublisherShield, R.string.package_invalid, MaterialTheme.colorScheme.error)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, if (compact) stringResource(label) else null, Modifier.size(20.dp), tint = color)
        if (!compact) Text(stringResource(label), color = color, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Fingerprint(key: PublisherKey) {
    Text(stringResource(R.string.package_fingerprint), style = MaterialTheme.typography.labelMedium)
    SelectionContainer {
        Text(key.fingerprint.chunked(8).joinToString(" "), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun RiskAcknowledgement(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.toggleable(checked, enabled, Role.Checkbox, onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Text(stringResource(R.string.package_ack))
    }
}

@Composable
internal fun PackageReview(model: PocketViewModel, preview: PackagePreview, enabled: Boolean) {
    val status = preview.trust.status
    val signed = status == SignatureStatus.Signed
    var review by remember(preview.token) { mutableStateOf(false) }
    var acknowledged by remember(preview.token) { mutableStateOf(false) }
    val keyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.previewPublisher(uri, preview.token)
    }
    val cancel = { if (enabled) model.command("package.cancel"); Unit }
    AlertDialog(
        onDismissRequest = cancel,
        icon = { SignatureBadge(status) },
        title = {
            if (review) Text(stringResource(if (signed) R.string.package_review_signed else R.string.package_review_unsigned))
            else Text(preview.entry.name)
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (review) Text(preview.entry.name, style = MaterialTheme.typography.titleMedium)
                Text("v${preview.entry.version} / " + stringResource(R.string.package_files, preview.files))
                Text(stringResource(R.string.package_publisher, preview.publisher))
                preview.trust.keyId?.let { Text(stringResource(R.string.package_key, it)) }
                preview.trust.key?.let { Fingerprint(it) }
                if (review) {
                    Text(stringResource(if (signed) R.string.package_risk_signed else R.string.package_risk_unsigned))
                    RiskAcknowledgement(acknowledged, enabled) { acknowledged = it }
                }
                model.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                when {
                    status == SignatureStatus.MissingKey -> keyPicker.launch(arrayOf("*/*"))
                    status != SignatureStatus.Verified && !review -> review = true
                    else -> model.command("package.install", json("token" to preview.token, "confirmed" to acknowledged))
                }
            }, enabled = enabled && (!review || acknowledged)) {
                Text(stringResource(when {
                    status == SignatureStatus.MissingKey -> R.string.package_verify_key
                    !review -> R.string.package_install
                    signed -> R.string.package_trust_install
                    else -> R.string.package_install_once
                }))
            }
        },
        dismissButton = { TextButton(onClick = cancel, enabled = enabled) { Text(stringResource(R.string.package_cancel)) } },
    )
}

@Composable
internal fun PublisherSettings(model: PocketViewModel, enabled: Boolean) {
    var revoke by remember { mutableStateOf<PublisherKey?>(null) }
    if (model.pendingPackages.isNotEmpty()) {
        SectionLabel(stringResource(R.string.package_pending))
        for (id in model.pendingPackages) {
            Row {
                TextButton(onClick = { model.command("package.pending", json("key" to id)) }, enabled = enabled) {
                    Text(stringResource(R.string.package_inspect, id.take(12)))
                }
                TextButton(onClick = { model.command("package.ignore", json("key" to id)) }, enabled = enabled) {
                    Text(stringResource(R.string.package_ignore))
                }
            }
        }
    }
    var expanded by remember { mutableStateOf(false) }
    val keyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.previewPublisher(uri)
    }
    TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.package_publishers)) }
    if (expanded) {
        TextButton(onClick = { keyPicker.launch(arrayOf("*/*")) }, enabled = enabled) { Text(stringResource(R.string.package_import_key)) }
        for (key in model.publishers) {
            Section(key.publisherId, key.keyId) {
                Fingerprint(key)
                TextButton(onClick = { revoke = key }, enabled = enabled) { Text(stringResource(R.string.package_revoke)) }
            }
        }
    }
    model.publisherPreview?.let { key ->
        var acknowledged by remember(key) { mutableStateOf(false) }
        val cancel = { model.command("package.dismissKey"); Unit }
        AlertDialog(onDismissRequest = cancel, title = { Text(key.publisherId) }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.package_key, key.keyId))
                Fingerprint(key)
                Text(stringResource(R.string.package_risk_signed))
                RiskAcknowledgement(acknowledged, enabled) { acknowledged = it }
            }
        }, confirmButton = {
            Button(onClick = { model.command("package.trust", json("fingerprint" to key.fingerprint)) }, enabled = enabled && acknowledged) {
                Text(stringResource(R.string.package_confirm_key))
            }
        }, dismissButton = { TextButton(onClick = cancel, enabled = enabled) { Text(stringResource(R.string.package_cancel)) } })
    }
    revoke?.let { key ->
        AlertDialog(onDismissRequest = { revoke = null }, title = { Text(key.publisherId) }, text = {
            Column { Fingerprint(key); Text(stringResource(R.string.package_revoke_confirm)) }
        }, confirmButton = {
            TextButton(onClick = {
                model.command("package.revoke", json("keyId" to key.keyId))
                revoke = null
            }, enabled = enabled) { Text(stringResource(R.string.package_revoke)) }
        }, dismissButton = {
            TextButton(onClick = { revoke = null }) { Text(stringResource(R.string.package_cancel)) }
        })
    }
}
