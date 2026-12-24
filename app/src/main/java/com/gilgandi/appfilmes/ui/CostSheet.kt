package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gilgandi.appfilmes.data.Costs
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

/** Quanto custa ter tudo o que a aba Estreias mostra com os filtros escolhidos. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CostSheet(state: UiState, costs: Costs, today: LocalDate, onPeriod: (Period) -> Unit, onRefresh: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        CostContent(state, costs, today, onPeriod, onRefresh)
    }
}

@Composable
fun CostContent(state: UiState, costs: Costs, today: LocalDate, onPeriod: (Period) -> Unit, onRefresh: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PeriodPicker(state.period, onPeriod, today)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val n = costs.subscribed + costs.store + costs.free
            Column {
                val filters = listOfNotNull(state.section.label, "em português".takeIf { state.dubbedOnly }, state.genre)
                Text("Para ter tudo · ${filters.joinToString()}", style = MaterialTheme.typography.titleSmall)
                Text(formatPrice(costs.total), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Note(titles(n) + if (costs.subscriptions.isEmpty()) "" else ", com um mês de cada assinatura, sem anúncios")
            }
            if (costs.subscriptions.isNotEmpty()) {
                HorizontalDivider()
                Line("Assinaturas · ${titles(costs.subscribed)}", costs.monthly, header = true)
            }
            if (state.plans.isEmpty()) {
                HorizontalDivider()
                Note("Os preços das assinaturas ainda não chegaram, então a soma só tem as lojas. Puxe a lista para baixo para atualizar.")
            }
            if (costs.store > 0) {
                HorizontalDivider()
                Line("Comprar o que falta · ${titles(costs.store)}", costs.storeBuy, header = true)
                Line("Se preferir alugar", costs.storeRent)
                if (costs.rentOnly > 0) Note("Na compra, ${titles(costs.rentOnly)} entra${if (costs.rentOnly == 1) "" else "m"} pelo preço do aluguel, porque só dá para alugar.")
            }
            if (costs.free > 0) {
                HorizontalDivider()
                Line("De graça · ${titles(costs.free)}", 0.0, header = true)
                if (costs.freeWithAds > 0) Note("${titles(costs.freeWithAds)} com anúncios: não há versão por assinatura.")
            }
            if (costs.forSale > 0) {
                HorizontalDivider()
                Line("Comprar sem assinar nada · ${titles(costs.forSale)}", costs.forSaleTotal, header = true)
                Note("Todos os que estão à venda. O resto só existe por assinatura, aluguel ou de graça.")
            }
            if (costs.unpriced > 0) {
                HorizontalDivider()
                Note("Fora da soma: ${titles(costs.unpriced)} sem preço informado.")
            }
            // Por último, porque a lista pode ser longa.
            if (costs.subscriptions.isNotEmpty()) {
                HorizontalDivider()
                Text("Quais assinaturas", style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                Note("A combinação mais barata que tem todos os títulos, com o menor plano mensal sem anúncios de cada plataforma. O número é quantos ela tem; um título pode estar em mais de uma.")
                costs.subscriptions.forEach { (plan, n) ->
                    Line(listOfNotNull(plan.name, plan.tier?.let { "($it)" }).joinToString(" ") + (if (plan.checkedAt == null) "*" else "") + " · $n", plan.price)
                }
                if (costs.subscriptions.any { it.plan.checkedAt == null }) Note("* Preço do JustWatch, que pode estar desatualizado ou incluir anúncios.")
            }
            HorizontalDivider()
            Prices(state, onRefresh)
        }
    }
}

/** De quando são os preços das assinaturas, e o botão para consultar de novo. */
@Composable
private fun Prices(state: UiState, onRefresh: () -> Unit) = Column {
    state.prices?.let { p ->
        val day = SimpleDateFormat("dd/MM/yyyy", PT_BR).format(Date(p.loadedAt))
        Note("Preços das assinaturas consultados em $day. O app consulta de novo uma vez por mês.")
        // As páginas que não responderam ou estavam atrasadas nesta consulta.
        val loaded = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(p.loadedAt))
        val old = p.plans.filter { it.checkedAt != null && it.checkedAt!! < loaded }
        if (old.isNotEmpty()) Note("Sem confirmação nessa consulta, com o último preço conhecido: " + old.joinToString { "${it.name} (${formatIsoDate(it.checkedAt)})" } + ".")
    }
    state.pricesError?.let { Text("Não consegui atualizar: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    TextButton(onClick = onRefresh, enabled = !state.pricesLoading) { Text(if (state.pricesLoading) "Consultando os preços…" else "Atualizar preços agora") }
}

private fun titles(n: Int) = if (n == 1) "1 título" else "$n títulos"

@Composable
private fun Line(label: String, price: Double, header: Boolean = false) = Row(
    Modifier.fillMaxWidth().then(if (header) Modifier.semantics { heading() } else Modifier),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val style = if (header) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium
    Text(label, style = style, modifier = Modifier.weight(1f))
    Text(formatPrice(price), style = style)
}

@Composable
private fun Note(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
