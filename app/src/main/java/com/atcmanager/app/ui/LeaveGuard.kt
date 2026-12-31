package com.atcmanager.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView

@Composable
fun KeepScreenOn(active: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, active) {
        view.keepScreenOn = active
        onDispose { view.keepScreenOn = false }
    }
}

/** While [working]: keeps the screen on and asks before leaving. Returns what a back button should do. */
@Composable
fun leaveGuard(working: Boolean, title: String, text: String, onBack: () -> Unit): () -> Unit {
    var asking by remember { mutableStateOf(false) }
    KeepScreenOn(working)
    BackHandler(enabled = working) { asking = true }
    LaunchedEffect(working) { if (!working) asking = false }
    if (asking && working) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(title) },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { asking = false }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { asking = false; onBack() }) { Text("Stop") } }
        )
    }
    return { if (working) asking = true else onBack() }
}
