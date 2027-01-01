package com.miunlock.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.miunlock.app.ui.LocalLanguage
import com.miunlock.app.ui.RootScreen
import com.miunlock.app.ui.theme.MiUnlockTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val updater get() = (application as MiUnlockApp).container.updater

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MiUnlockTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                CompositionLocalProvider(LocalLanguage provides state.settings.language) {
                    RootScreen(state, vm::dispatch)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as MiUnlockApp).clearNeedsOpening()
        vm.resumeInterrupted()
        vm.renewSession()
        updater.checkIfDue()
        updater.setVisible(true)
    }

    override fun onStop() {
        updater.setVisible(false)
        super.onStop()
    }
}
