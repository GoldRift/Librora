package com.goldrift.librora

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.goldrift.librora.data.settings.LibroraSettings
import com.goldrift.librora.data.settings.libroraSettingsDataStore
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current.applicationContext
            val settings = remember { LibroraSettings(context.libroraSettingsDataStore) }
            LibroraApp(settings)
        }
    }
}
