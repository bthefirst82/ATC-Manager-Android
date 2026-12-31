package com.atcmanager.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.DecimalFormatSymbols

/** Asks for a place and saves [csv] there. [count]: the number of measurements in it. */
@Composable
fun CsvButton(fileName: String, count: Int, enabled: Boolean = true, csv: (decimalComma: Boolean) -> String) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var result by remember(count) { mutableStateOf<String?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch {
            result = try {
                withContext(Dispatchers.IO) {
                    val text = csv(DecimalFormatSymbols.getInstance().decimalSeparator == ',')
                    (resolver.openOutputStream(uri, "wt") ?: throw IOException("the file could not be opened")).use { it.write(text.toByteArray()) }
                }
                "$count measurements saved"
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                "Not saved: ${e.message}"
            }
        }
    }
    OutlinedButton(onClick = { saver.launch(fileName) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text("Save as CSV") }
    result?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
}
