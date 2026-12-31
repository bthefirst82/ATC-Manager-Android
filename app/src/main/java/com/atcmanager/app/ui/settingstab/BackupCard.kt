package com.atcmanager.app.ui.settingstab

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SaveAlt
import com.atcmanager.app.ui.GroupCard
import com.atcmanager.app.ui.TwoButtons
import com.atcmanager.app.firmware.readLimited
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.atcmanager.app.ui.KeepScreenOn
import java.time.LocalDate

@Composable
fun BackupCard(viewModel: BackupViewModel) {
    val state by viewModel.state.collectAsState()
    val resolver = LocalContext.current.contentResolver
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        state.fileToSave?.let { text ->
            viewModel.save(text, uri?.let { target ->
                { checkNotNull(resolver.openOutputStream(target, "wt")) { "the file could not be opened" }.use { out -> out.write(it.toByteArray()) } }
            })
        }
    }
    val opener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { source ->
            viewModel.load { checkNotNull(resolver.openInputStream(source)) { "the file could not be opened" }.use { it.readLimited().decodeToString() } }
        }
    }
    val busy = state.progress != null
    KeepScreenOn(busy)
    LaunchedEffect(state.fileToSave) { if (state.fileToSave != null) saver.launch("atc-manager-${LocalDate.now()}.json") }

    GroupCard("Backup", Icons.Filled.SaveAlt, state.progress ?: state.message ?: "Names and settings of all sensors") {
        Text("For all sensors nearby. Without Mi Tokens and BindKeys.")
        state.progress?.let {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text("$it Keep this tab open.")
        }
        state.message?.let { Text(it, color = if (state.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        TwoButtons(!busy, !busy, "Load", { viewModel.create() }, { opener.launch(arrayOf("*/*")) })
    }
}
