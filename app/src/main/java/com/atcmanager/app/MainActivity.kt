package com.atcmanager.app

import android.graphics.Color
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import com.atcmanager.app.settings.AppSettings
import com.atcmanager.app.settings.AppTheme
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.bluetooth.BluetoothManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.atcmanager.app.ble.BlePermissions
import com.atcmanager.app.firmware.FirmwareSourceResolver
import com.atcmanager.app.firmware.GithubBinUpdater
import com.atcmanager.app.registry.AppDatabase
import com.atcmanager.app.registry.DeviceRepository
import com.atcmanager.app.ui.AtcManagerNavHost
import com.atcmanager.app.ui.scan.ScanViewModel
import com.atcmanager.app.ui.theme.AtcManagerTheme
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

class MainActivity : ComponentActivity() {
    private var onPermissionsResult: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val requestPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            onPermissionsResult?.invoke()
        }

        setContent {
            var granted by remember { mutableStateOf(BlePermissions.allGranted(this)) }
            if (!granted) {
                LaunchedEffect(Unit) {
                    onPermissionsResult = { granted = BlePermissions.allGranted(this@MainActivity) }
                    requestPermissions.launch(BlePermissions.required())
                }
            }
            // Also after granting it in Android's settings.
            LifecycleResumeEffect(Unit) {
                granted = BlePermissions.allGranted(this@MainActivity)
                onPauseOrDispose { }
            }
            val app by AppSettings.get(this).options.collectAsState()
            val dark = when (app.theme) {
                AppTheme.SYSTEM -> isSystemInDarkTheme()
                AppTheme.LIGHT -> false
                AppTheme.DARK -> true
            }
            // The icons in Android's bars have to follow the app's theme, not the phone's.
            SideEffect {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            AtcManagerTheme(dark) {
                if (!granted) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.safeDrawingPadding().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("ATC Manager needs permission to find and connect to nearby Bluetooth devices.")
                            Button(onClick = {
                                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                            }) { Text("Open app settings") }
                        }
                    }
                } else {
                    val repository = remember {
                        DeviceRepository(AppDatabase.get(this).deviceDao())
                    }
                    val bluetoothManager = remember {
                        getSystemService(BluetoothManager::class.java)
                    }
                    val githubBinUpdater = remember {
                        GithubBinUpdater(HttpClient(OkHttp))
                    }
                    val firmwareResolver = remember {
                        FirmwareSourceResolver(this, downloadBytes = githubBinUpdater::downloadAsset)
                    }
                    val viewModel: ScanViewModel = viewModel(factory = ScanViewModel.factory(this, repository, bluetoothManager))
                    AtcManagerNavHost(
                        context = this,
                        scanViewModel = viewModel,
                        deviceRepository = repository,
                        firmwareResolver = firmwareResolver,
                        githubBinUpdater = githubBinUpdater
                    )
                }
            }
        }
    }
}
