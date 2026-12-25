package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.data.Missing
import com.gilgandi.appfilmes.data.Quota
import com.gilgandi.appfilmes.data.StreamingApi
import com.gilgandi.appfilmes.notify.DailyNotification
import com.gilgandi.appfilmes.notify.DailyNotification.Option
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.LocalTime
import java.util.Date

/** Configurações: a chave do áudio da Netflix e as notificações (o que avisar, que vale na hora, e a que horas). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDialog(state: UiState, vm: MainViewModel, onDismiss: () -> Unit, onAllow: () -> Unit, onSaved: (String) -> Unit) {
    val context = LocalContext.current
    var time by remember { mutableStateOf(DailyNotification.time(context)) }
    var picking by remember { mutableStateOf(false) }
    var editingKey by remember { mutableStateOf(false) }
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

    var details by remember { mutableStateOf(false) }
    if (editingKey) {
        AudioKeyDialog(state, vm, onDismiss = { editingKey = false })
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Configurações") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Áudio da Netflix", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                if (state.audioKey.isEmpty()) Text(
                    "O JustWatch não informa o áudio da Netflix. A Dublagem Wiki confirma ${state.wikiCount} dublados. O app lê no site da Netflix os lançamentos do dia e, aos poucos, os da última semana. Com uma chave grátis da Streaming Availability, o app descobre muitos outros.",
                    style = MaterialTheme.typography.bodySmall,
                ) else AudioUsage(state)
                state.audioError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { details = !details }, contentPadding = PaddingValues(0.dp)) { Text(if (details) "Esconder detalhes" else "Ver detalhes") }
                if (details) AudioDetails(state)
                OutlinedButton(onClick = { editingKey = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (state.audioKey.isEmpty()) "Colocar a chave" else "Trocar a chave")
                }
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("Notificações", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                if (!allowed) {
                    Text(
                        "O Android ainda não permite notificações do PlayRadar.",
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
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("Cópia de segurança", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    "Salvos, assistidos, áudio já descoberto, chave e ajustes entram no backup do Google deste celular, se ele estiver ligado no Android. Voltam quando o app é instalado de novo com a mesma conta.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Pronto") } },
    )
}

private fun date(ms: Long, pattern: String) = SimpleDateFormat(pattern, PT_BR).format(Date(ms))

private fun Missing?.text() = when (this) {
    null -> "chegaram há pouco ou falta a temporada nova"
    Missing.UNKNOWN -> "o serviço não conhece o título"
    Missing.NOT_ON_NETFLIX -> "conhece, mas não o lista na Netflix do Brasil"
    Missing.NO_LANGUAGES -> "está na lista, mas sem os idiomas"
}

/** "37 de 1.000 requisições usadas": só números que o próprio serviço mandou. */
private fun Quota.text(): String {
    val f = NumberFormat.getIntegerInstance(PT_BR)
    val u = used
    return if (u != null) "${f.format(u)} de ${f.format(limit)} requisições usadas" else "Restam ${f.format(remaining)} requisições"
}

@Composable
private fun AudioUsage(state: UiState) = Column(Modifier.padding(vertical = 4.dp)) {
    val small = MaterialTheme.typography.bodySmall
    val q = state.audioQuota
    if (q == null) Text("A chave está guardada. O serviço ainda não informou o uso; ele aparece no site.", style = small)
    else {
        Text(q.text(), style = MaterialTheme.typography.titleSmall)
        val used = q.used
        val limit = q.limit
        if (used != null && limit != null && limit > 0) LinearProgressIndicator(
            progress = { (used.toFloat() / limit).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
    }
}

/** De onde veio cada resposta e o que faltou: só aparece quando a pessoa pede. */
@Composable
private fun AudioDetails(state: UiState) = Column(Modifier.padding(bottom = 8.dp)) {
    val small = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    state.audioQuota?.let { q ->
        val reset = q.resetAt?.let { " Renova em ${date(it, "dd/MM")}." }.orEmpty()
        Text("Informado pelo serviço em ${date(q.seenAt, "dd/MM 'às' HH:mm")}.$reset", style = small, color = color)
    }
    val missing = state.audioMissing.values.sum()
    if (state.audioKnown + missing > 0) Text("Estreias da Netflix: ${state.audioKnown} com áudio" + (if (missing > 0) "; $missing sem resposta" else "") + ".", style = small)
    state.audioMissing.entries.sortedByDescending { it.value }.forEach { (why, n) -> Text("• $n: ${why.text()}", style = small, color = color) }
    if (state.wikiCount > 0) Text("A Dublagem Wiki confirma ${state.wikiCount} títulos dublados, contando populares e estreias futuras.", style = small)
    val (read, without) = state.siteCount
    if (read + without > 0) Text("Site da Netflix: áudio lido em $read ${if (read == 1) "página" else "páginas"}" + (if (without > 0) "; não achado em $without" else "") + ".", style = small)
    if (without > 0 && state.siteSeen.isNotEmpty()) Text("Última sem áudio: ${state.siteSeen}", style = small, color = color)
    if (state.audioLoading) Text("Buscando o áudio que falta…", style = small, color = color)
}

/** Colar, trocar ou apagar a chave. Só é guardada depois que o serviço a aceita. */
@Composable
private fun AudioKeyDialog(state: UiState, vm: MainViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var key by remember { mutableStateOf(state.audioKey) }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun save(value: String) {
        checking = true
        error = null
        vm.saveAudioKey(value) { e -> checking = false; if (e == null) onDismiss() else error = e }
    }
    AlertDialog(
        onDismissRequest = { if (!checking) onDismiss() },
        title = { Text("Chave do áudio da Netflix") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Crie uma conta grátis na Streaming Availability, copie a chave (API key) e cole aqui. Chaves da RapidAPI também servem.", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { context.openUrl(StreamingApi.SITE) }, contentPadding = PaddingValues(0.dp)) { Text("Abrir o site") }
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it; error = null },
                    label = { Text("Chave") },
                    singleLine = true,
                    enabled = !checking,
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Fica só neste aparelho e no backup dele, e continua aqui quando o app é atualizado. Conferir a chave gasta uma requisição.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (checking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = { save(key) }, enabled = !checking && key.isNotBlank()) { Text("Conferir e salvar") } },
        dismissButton = {
            Row {
                if (state.audioKey.isNotEmpty()) TextButton(onClick = { save("") }, enabled = !checking) { Text("Apagar") }
                TextButton(onClick = onDismiss, enabled = !checking) { Text("Cancelar") }
            }
        },
    )
}
