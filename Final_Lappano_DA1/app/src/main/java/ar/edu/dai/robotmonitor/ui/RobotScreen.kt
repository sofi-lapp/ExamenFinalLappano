package ar.edu.dai.robotmonitor.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ar.edu.dai.robotmonitor.model.EstadoSolicitud
import ar.edu.dai.robotmonitor.model.FalloConsulta
import java.text.DateFormat
import java.util.Date

@Composable
fun RobotScreen(viewModel: RobotViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val busqueda by viewModel.busqueda.collectAsStateWithLifecycle()

    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Robot Operations Monitor", style = MaterialTheme.typography.headlineSmall)
            }
            item { OperadorCard(state, onConsultar = viewModel::consultarOperador) }
            item {
                OutlinedTextField(value = busqueda, onValueChange = viewModel::cambiarBusqueda,
                    label = { Text("Buscar por nombre o ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !state.soloCriticos,
                        onClick = { viewModel.cambiarFiltro(false) }, label = { Text("Todos") })
                    FilterChip(selected = state.soloCriticos,
                        onClick = { viewModel.cambiarFiltro(true) }, label = { Text("Críticos") })
                }
            }
            item { EstadoConsulta(state, onActualizar = viewModel::actualizar) }
            if (state.estadoFlota == EstadoFlota.CON_DATOS) {
                item {
                    Text("Robots: ${state.robots.size} de ${state.totalFlota}",
                        style = MaterialTheme.typography.titleMedium)
                    if (state.robots.isEmpty()) Text("Ningún robot coincide con el filtro o la búsqueda.")
                }
            }
            items(state.robots, key = { it.robot.id }) { item ->
                RobotCard(item, onSolicitar = { viewModel.solicitar(item.robot.id) })
            }
        }
    }
}

@Composable
private fun OperadorCard(state: RobotUiState, onConsultar: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Operador", style = MaterialTheme.typography.titleSmall)
            OutlinedButton(onClick = onConsultar, enabled = !state.operadorCargando) {
                Text("Consultar operador")
            }
            if (state.operadorCargando) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(state.operadorMensaje, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EstadoConsulta(state: RobotUiState, onActualizar: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Button(onClick = onActualizar, enabled = !state.actualizando,
            modifier = Modifier.fillMaxWidth()) { Text("Actualizar") }
        if (state.actualizando) LinearProgressIndicator(Modifier.fillMaxWidth())

        state.fallo?.let { fallo ->
            val causa = when (fallo) {
                FalloConsulta.SERVIDOR -> "El servidor respondió con un error."
                FalloConsulta.COMUNICACION -> "No hubo respuesta del servidor."
                FalloConsulta.RESPUESTA_INVALIDA -> "La respuesta recibida no es válida."
            }
            val consecuencia = if (state.estadoFlota == EstadoFlota.ERROR_SIN_DATOS) {
                "Todavía no hay información guardada."
            } else "Se muestra la última información guardada."
            Text("$causa $consecuencia", color = MaterialTheme.colorScheme.error)
        }
        when (state.estadoFlota) {
            EstadoFlota.CARGA_INICIAL -> Text("Cargando la flota por primera vez...")
            EstadoFlota.VACIA_CONFIRMADA -> Text("La flota está vacía, confirmado por el servidor.")
            EstadoFlota.ERROR_SIN_DATOS, EstadoFlota.CON_DATOS -> Unit
        }
        state.consultadaEn?.let {
            Text("Última consulta exitosa: ${DateFormat.getDateTimeInstance().format(Date(it))}",
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RobotCard(item: RobotUi, onSolicitar: () -> Unit) {
    val robot = item.robot
    val colorCritico = if (robot.critico) MaterialTheme.colorScheme.error else Color.Unspecified
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${robot.id} · ${robot.name}", style = MaterialTheme.typography.titleMedium)
            Text("Sector: ${robot.sector}")
            Text("Batería: ${robot.battery}% · Estado: ${robot.status}" +
                if (robot.critico) " · CRÍTICO" else "", color = colorCritico)
            LinearProgressIndicator(progress = { (robot.battery / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth())
            Text("Antigüedad de la telemetría: ${item.antiguedadSegundos} s",
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = onSolicitar, enabled = item.motivosBloqueo.isEmpty(),
                modifier = Modifier.fillMaxWidth()) { Text("Solicitar operación") }
            if (item.motivosBloqueo.isNotEmpty()) {
                Text("No se puede solicitar porque ${item.motivosBloqueo.joinToString(" y ")}.",
                    style = MaterialTheme.typography.bodySmall)
            }
            item.solicitud?.let { ResultadoSolicitud(it) }
        }
    }
}

@Composable
private fun ResultadoSolicitud(solicitud: EstadoSolicitud) {
    if (solicitud == EstadoSolicitud.EN_CURSO) LinearProgressIndicator(Modifier.fillMaxWidth())
    Text(
        text = when (solicitud) {
            EstadoSolicitud.EN_CURSO -> "Enviando solicitud..."
            EstadoSolicitud.ACEPTADA -> "Solicitud aceptada. No confirma que el robot la haya ejecutado."
            EstadoSolicitud.RECHAZADA -> "Solicitud rechazada por el gateway."
            EstadoSolicitud.DESCONOCIDA -> "Resultado desconocido, no hubo respuesta. " +
                "La solicitud pudo haberse recibido y no se reenvía sola."
        },
        color = when (solicitud) {
            EstadoSolicitud.RECHAZADA, EstadoSolicitud.DESCONOCIDA -> MaterialTheme.colorScheme.error
            else -> Color.Unspecified
        },
        style = MaterialTheme.typography.bodyMedium
    )
}
