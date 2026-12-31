package com.atcmanager.app.ui.webtools

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private class WebTool(val title: String, val description: String, val url: String)

// In the order they have to be used.
private val WEB_TOOLS = listOf(
    WebTool(
        "Flash firmware",
        "TelinkOTA, for sensors with custom firmware. Battery above 40%.",
        "https://pvvx.github.io/ATC_MiThermometer/TelinkOTA.html"
    ),
    WebTool(
        "Edit settings",
        "TelinkMiFlasher, for sensors with pvvx firmware.",
        "https://pvvx.github.io/ATC_MiThermometer/TelinkMiFlasher.html"
    )
)

@Composable
fun WebToolsScreen() {
    val context = LocalContext.current
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("The official pvvx tools, opened in Chrome.")
        WEB_TOOLS.forEachIndexed { index, tool ->
            Card(onClick = { openInChrome(context, tool.url) }, modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("${index + 1}", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                    }
                    Column(modifier = Modifier.weight(1f).padding(horizontal = 16.dp)) {
                        Text(tool.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(tool.description, style = MaterialTheme.typography.bodyMedium)
                    }
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = "Open", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

/** Chrome explicitly: these pages need Web Bluetooth, which other browsers often lack. */
private fun openInChrome(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    try {
        context.startActivity(Intent(intent).setPackage("com.android.chrome"))
    } catch (e: ActivityNotFoundException) {
        context.startActivity(intent)
    }
}
