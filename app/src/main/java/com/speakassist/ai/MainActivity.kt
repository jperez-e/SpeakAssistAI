package com.speakassist.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.speakassist.ai.ui.AppRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AppRoot(app) }
    }

    override fun onStop() {
        super.onStop()
        // La práctica graba solo con la pantalla visible.
        if (!isChangingConfigurations) app.practice.cancel()
    }
}
