package com.zarul.nope

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.zarul.nope.ui.settings.SettingsDashboardScreen
import com.zarul.nope.ui.theme.NopeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NopeTheme {
                SettingsDashboardScreen()
            }
        }
    }
}
