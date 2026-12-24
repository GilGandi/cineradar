package com.gilgandi.appfilmes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import com.gilgandi.appfilmes.data.Prefs
import com.gilgandi.appfilmes.notify.DailyNotification
import com.gilgandi.appfilmes.ui.AppScreen
import com.gilgandi.appfilmes.ui.GamesViewModel
import com.gilgandi.appfilmes.ui.MainViewModel

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val games: GamesViewModel by viewModels()
    // Pedida só quando a pessoa toca em "Ativar". A resposta não importa aqui:
    // ao fechar o pedido, onResume agenda se foi permitido.
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                AppScreen(vm, games, onAllowNotifications = ::allowNotifications)
            }
        }
        if (savedInstanceState == null) openFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** Veio de uma notificação ou do widget: abre o título, ou a lista anunciada. */
    private fun openFrom(intent: Intent) {
        // Reaberto pelos apps recentes, o Android repete o toque antigo: ignora.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.getBooleanExtra(EXTRA_PASS, false)) return games.showPass()
        val id = intent.getStringExtra(EXTRA_ID)
        val ids = intent.getStringArrayExtra(EXTRA_IDS)
        if (id == null && ids == null) return
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        if (id?.startsWith(GAME) == true) return games.openById(id.removePrefix(GAME), title)
        games.setActive(false)
        if (id != null) vm.openById(id, title) else if (ids != null) vm.highlight(ids.toSet())
    }

    /** Pede a permissão. Se o Android já não deixa perguntar, abre a tela dela nas configurações. */
    private fun allowNotifications() {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val prefs = Prefs(this)
        val asked = prefs.get("pediu_notificacao", "") == "sim"
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED &&
            (!asked || shouldShowRequestPermissionRationale(permission))
        ) {
            prefs.put("pediu_notificacao", "sim")
            askNotifications.launch(permission)
        } else {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_TITLE = "titulo"
        const val EXTRA_IDS = "ids"
        const val EXTRA_PASS = "gamepass" // abre a lista do que entrou no Game Pass
        const val GAME = "xbox:" // antes do código, quando é um jogo
    }

    override fun onStart() {
        super.onStart()
        vm.load(force = false) // app que ficou aberto de ontem para hoje também se atualiza
        games.load(force = false)
    }

    override fun onResume() {
        super.onResume()
        if (DailyNotification.allowed(this)) DailyNotification.schedule(this)
    }
}
