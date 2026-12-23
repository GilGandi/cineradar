package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.notify.DailyNotification
import com.gilgandi.appfilmes.notify.DailyNotification.Option
import java.time.LocalTime

/** Configurações das notificações: o que avisar (vale na hora) e a que horas. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDialog(onDismiss: () -> Unit, onAllow: () -> Unit, onSaved: (String) -> Unit) {
    val context = LocalContext.current
    var time by remember { mutableStateOf(DailyNotification.time(context)) }
    var picking by remember { mutableStateOf(false) }
    val allowed = remember { DailyNotification.allowed(context) }
    val options = remember { mutableStateMapOf<Option, Boolean>().apply { Option.entries.forEach { put(it, DailyNotification.isOn(context, it)) } } }

    if (picking) {
        val picker = rememberTimePickerState(initialHour = time.hour, initialMinute = time.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Hora da notificação") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { TimePicker(picker) } },
            confirmButton = {
                TextButton(onClick = {
                    time = LocalTime.of(picker.hour, picker.minute)
                    onSaved(DailyNotification.setTime(context, time))
                    onDismiss()
                }) { Text("Salvar") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancelar") } },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Notificações") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!allowed) {
                    Text(
                        "O Android ainda não permite notificações do CineRadar.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = { onAllow(); onDismiss() }) { Text("Permitir notificações") }
                }
                val on = options[Option.ALL] == true
                Option.entries.forEach { o ->
                    val enabled = o == Option.ALL || on
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = options[o] == true, enabled = enabled, role = Role.Switch) {
                            options[o] = it
                            DailyNotification.set(context, o, it)
                        }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(o.label, style = MaterialTheme.typography.titleSmall)
                            Text(o.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = options[o] == true, onCheckedChange = null, enabled = enabled)
                    }
                    if (o == Option.ALL) OutlinedButton(onClick = { picking = true }, enabled = on, modifier = Modifier.fillMaxWidth()) { Text("Todo dia às $time") }
                }
                Text(
                    "Os lembretes de \"Em breve\" chegam na mesma hora.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Pronto") } },
    )
}
