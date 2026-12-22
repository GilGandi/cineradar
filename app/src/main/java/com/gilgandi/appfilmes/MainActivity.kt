package com.gilgandi.appfilmes

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.gilgandi.appfilmes.notify.DailyNotification
import com.gilgandi.appfilmes.ui.MainScreen
import com.gilgandi.appfilmes.ui.MainViewModel

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    // A resposta não importa aqui: ao fechar o pedido, onResume agenda se foi permitido.
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                MainScreen(vm)
            }
        }
        if (savedInstanceState == null && Build.VERSION.SDK_INT >= 33 && !DailyNotification.allowed(this)) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onStart() {
        super.onStart()
        vm.load(force = false) // app que ficou aberto de ontem para hoje também se atualiza
    }

    override fun onResume() {
        super.onResume()
        if (DailyNotification.allowed(this)) DailyNotification.schedule(this)
    }
}
