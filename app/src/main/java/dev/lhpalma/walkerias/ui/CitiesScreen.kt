package dev.lhpalma.walkerias.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lhpalma.walkerias.data.cities.CitySearchResult
import dev.lhpalma.walkerias.ui.components.BlockButton
import dev.lhpalma.walkerias.ui.components.SectionLabel
import dev.lhpalma.walkerias.ui.theme.Walkerias

/**
 * CIDADES (nos Ajustes): buscar uma cidade e baixar bairros, ruas e pontos de ônibus dela sem
 * estar lá. Tudo vem do OpenStreetMap (as linhas de ônibus completas entram como as da
 * SPTrans); São Paulo já vem no app com as linhas da SPTrans.
 */
@Composable
fun CitiesScreen(
    cities: List<CityView>,
    search: CitySearch,
    status: String?,
    streetStatus: String?,
    isDownloaded: (CitySearchResult) -> Boolean,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onAdd: (CitySearchResult) -> Unit,
    onStreets: (CityView) -> Unit,
    onBus: (CityView) -> Unit,
    onBack: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = "Voltar aos ajustes", onClick = onBack), contentAlignment = Alignment.CenterStart) {
                    Text("< AJUSTES", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.TextSoft))
                }
                Spacer(Modifier.weight(1f))
                Text("CIDADES", style = Walkerias.pixel.copy(fontSize = 10.sp, color = Walkerias.Muted))
            }
        }
        item {
            Text(
                "Baixe bairros, ruas e ônibus de uma cidade antes de ir. Os dados vêm do OpenStreetMap e baixam agora, em qualquer rede. As linhas de ônibus de cada cidade também baixam sozinhas e se atualizam todo mês.",
                style = Walkerias.small.copy(color = Walkerias.TextSoft, lineHeight = 16.sp),
            )
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search.query, onValueChange = onQuery, singleLine = true, modifier = Modifier.weight(1f),
                    placeholder = { Text("Nome da cidade", style = Walkerias.body.copy(color = Walkerias.Muted)) },
                    textStyle = Walkerias.body, shape = RectangleShape,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Walkerias.Text, unfocusedBorderColor = Walkerias.LineStrong, cursorColor = Walkerias.Text),
                )
                BlockButton(if (search.busy) "…" else "BUSCAR", onClick = onSearch, enabled = !search.busy && search.query.trim().length >= 2, modifier = Modifier.width(96.dp))
            }
        }
        search.error?.let { e -> item { Text(e, style = Walkerias.small.copy(color = Walkerias.Yellow)) } }
        items(search.results, key = { "r-" + it.osmId }) { r ->
            val has = isDownloaded(r)
            Row(Modifier.fillMaxWidth().border(1.dp, Walkerias.Line).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    Text(r.name, style = Walkerias.body.copy(fontWeight = FontWeight.SemiBold))
                    if (r.state.isNotBlank()) Text(r.state, style = Walkerias.small)
                }
                Box(
                    Modifier.heightIn(min = 48.dp).clickable(enabled = !has, role = Role.Button, onClickLabel = "Baixar ${r.name}") { onAdd(r) }.padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(if (has) "JÁ ESTÁ" else "BAIXAR", style = Walkerias.pixel.copy(fontSize = 10.sp, color = if (has) Walkerias.Muted else Walkerias.Text)) }
            }
        }
        listOfNotNull(status, streetStatus).forEach { s -> item { Text(s, style = Walkerias.small.copy(color = Walkerias.TextSoft)) } }
        item { SectionLabel("SUAS CIDADES", Modifier.padding(top = 10.dp).semantics { heading() }) }
        if (cities.isEmpty()) item { Text("Nenhuma cidade carregada ainda.", style = Walkerias.small) }
        items(cities, key = { "c-" + it.set.osmAreaId }) { c -> CityCard(c, onStreets = { onStreets(c) }, onBus = { onBus(c) }) }
    }
}

@Composable
private fun CityCard(c: CityView, onStreets: () -> Unit, onBus: () -> Unit) {
    val total = c.set.districts.size
    Column(Modifier.fillMaxWidth().border(1.dp, Walkerias.LineStrong).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(c.set.city, style = Walkerias.body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f))
            Text("$total bairros", style = Walkerias.small)
        }
        Info("RUAS", if (c.streetsDone >= total) "todas baixadas" else "${c.streetsDone} de $total bairros")
        Info(
            "ÔNIBUS",
            when {
                c.busLines && c.busStops != null -> "linhas da SPTrans (no app) e mais ${c.osmLines} linhas do OpenStreetMap (EMTU e outras)" +
                    if (c.osmIncomplete > 0) "; ${c.osmIncomplete} incompleta${if (c.osmIncomplete == 1) "" else "s"}, com aviso" else ""
                c.busLines -> "linhas e pontos da SPTrans (no app); as outras linhas (EMTU) ainda não baixaram"
                c.busStops != null -> "${c.busStops} pontos e ${c.osmLines} linhas (OpenStreetMap)" +
                    if (c.osmIncomplete > 0) "; ${c.osmIncomplete} incompleta${if (c.osmIncomplete == 1) "" else "s"}, com aviso" else ""
                else -> "ainda não baixado"
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            if (c.streetsDone < total) BlockButton("BAIXAR RUAS", onClick = onStreets, primary = false, modifier = Modifier.weight(1f))
            BlockButton(if (c.busStops == null) "BAIXAR ÔNIBUS" else "ATUALIZAR ÔNIBUS", onClick = onBus, primary = false, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Walkerias.label.copy(fontSize = 9.sp), modifier = Modifier.width(64.dp))
        Text(value, style = Walkerias.small.copy(color = Walkerias.TextSoft))
    }
}
