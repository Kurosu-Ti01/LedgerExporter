package com.kurosu.ledgerexporter

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kurosu.ledgerexporter.ui.SettingsScreen
import com.kurosu.ledgerexporter.ui.theme.LedgerExporterTheme
import io.github.libxposed.service.XposedService

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LedgerExporterTheme {
                SettingsRoot()
            }
        }
    }
}

@Composable
private fun SettingsRoot() {
    var moduleActive by remember { mutableStateOf(LedgerApp.isServiceBound) }

    DisposableEffect(Unit) {
        val listener = object : LedgerApp.ServiceStateListener {
            override fun onServiceStateChanged(service: XposedService?) {
                moduleActive = service != null
            }
        }
        LedgerApp.addServiceStateListener(listener, notifyImmediately = true)
        onDispose { LedgerApp.removeServiceStateListener(listener) }
    }

    Scaffold { innerPadding ->
        SettingsScreen(
            moduleActive = moduleActive,
            modifier = Modifier.padding(innerPadding),
        )
    }
}
