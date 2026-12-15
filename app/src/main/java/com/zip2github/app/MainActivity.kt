package com.zip2github.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.zip2github.app.ui.MainScreen
import com.zip2github.app.ui.theme.Zip2GitHubTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            Zip2GitHubTheme {
                MainScreen()
            }
        }
    }
}
