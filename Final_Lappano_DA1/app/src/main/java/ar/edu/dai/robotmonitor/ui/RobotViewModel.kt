package ar.edu.dai.robotmonitor.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ar.edu.dai.robotmonitor.data.RobotRepository
import ar.edu.dai.robotmonitor.data.RobotRepositoryImpl
import ar.edu.dai.robotmonitor.model.EstadoSolicitud
import ar.edu.dai.robotmonitor.model.FalloConsulta
import ar.edu.dai.robotmonitor.model.Flota
import ar.edu.dai.robotmonitor.model.Robot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class EstadoFlota { CARGA_INICIAL, ERROR_SIN_DATOS, VACIA_CONFIRMADA, CON_DATOS }

data class RobotUi(
    val robot: Robot,
    val antiguedadSegundos: Long,
    val motivosBloqueo: List<String>,
    val solicitud: EstadoSolicitud?
)
data class RobotUiState(
    val estadoFlota: EstadoFlota = EstadoFlota.CARGA_INICIAL,
    val robots: List<RobotUi> = emptyList(),
    val totalFlota: Int = 0,
    val consultadaEn: Long? = null,
    val actualizando: Boolean = false,
    val fallo: FalloConsulta? = null, // Con estadoFlota distinto de ERROR_SIN_DATOS, hay datos guardados.
    val soloCriticos: Boolean = false,
    val operadorCargando: Boolean = false,
    val operadorMensaje: String = "Sin consulta"
)

class RobotViewModel(
    private val repository: RobotRepository,
    private val savedState: SavedStateHandle,
    private val ahora: () -> Long = System::currentTimeMillis
) : ViewModel() {

    /** Lo que no viene de Room y solo necesita vivir tanto como el ViewModel. */
    private data class Proceso(
        val actualizando: Boolean = false,
        val fallo: FalloConsulta? = null,
        val solicitudes: Map<String, EstadoSolicitud> = emptyMap(),
        val operadorCargando: Boolean = false,
        val operadorMensaje: String = "Sin consulta"
    )

    private val proceso = MutableStateFlow(Proceso())

    // Eagerly: solicitar() valida contra la última flota guardada, haya o no una pantalla mirando.
    private val flota: StateFlow<Flota?> =
        repository.flota.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val soloCriticos = savedState.getStateFlow(CLAVE_CRITICOS, false)

    /** Separado de uiState para que el campo de texto reciba cada tecla sin esperar al combine. */
    val busqueda: StateFlow<String> = savedState.getStateFlow(CLAVE_BUSQUEDA, "")

    // La antigüedad cambia aunque no lleguen datos, por eso el estado se recalcula cada segundo.
    private val reloj = flow {
        while (true) {
            emit(Unit)
            delay(1_000)
        }
    }

    val uiState: StateFlow<RobotUiState> =
        combine(flota, proceso, soloCriticos, busqueda, reloj) { flota, proceso, criticos, texto, _ ->
            armarEstado(flota, proceso, criticos, texto.trim())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RobotUiState())

    init {
        // Se ejecuta una vez por ViewModel: ni la recomposición ni la rotación repiten la consulta.
        actualizar()
    }

    fun actualizar() {
        if (proceso.value.actualizando) return
        proceso.update { it.copy(actualizando = true, fallo = null) }
        viewModelScope.launch {
            val fallo = repository.actualizar()
            proceso.update { it.copy(actualizando = false, fallo = fallo) }
        }
    }

    fun cambiarFiltro(soloCriticos: Boolean) {
        savedState[CLAVE_CRITICOS] = soloCriticos
    }

    fun cambiarBusqueda(texto: String) {
        savedState[CLAVE_BUSQUEDA] = texto
    }

    /**
     * Vuelve a validar al procesar la acción, sin confiar en el botón. Se ejecuta en el hilo
     * principal y marca EN_CURSO antes de lanzar la corrutina, así un doble toque envía un solo POST.
     */
    fun solicitar(id: String) {
        val robot = flota.value?.robots?.find { it.id == id } ?: return
        val enCurso = proceso.value.solicitudes[id] == EstadoSolicitud.EN_CURSO
        if (robot.motivosBloqueo(enCurso, ahora()).isNotEmpty()) return

        registrarSolicitud(id, EstadoSolicitud.EN_CURSO)
        viewModelScope.launch { registrarSolicitud(id, repository.solicitarOperacion(id)) }
    }

    fun consultarOperador() {
        if (proceso.value.operadorCargando) return
        proceso.update { it.copy(operadorCargando = true, operadorMensaje = "Consultando operador...") }
        viewModelScope.launch {
            val mensaje = repository.consultarOperador()?.let {
                "${if (it.esPublico) "HTTPS público" else "Mock local"}: ${it.nombre} (${it.usuario})"
            } ?: "No se pudo consultar el operador."
            proceso.update { it.copy(operadorCargando = false, operadorMensaje = mensaje) }
        }
    }

    private fun registrarSolicitud(id: String, estado: EstadoSolicitud) =
        proceso.update { it.copy(solicitudes = it.solicitudes + (id to estado)) }

    private fun armarEstado(flota: Flota?, proceso: Proceso, criticos: Boolean, texto: String): RobotUiState {
        val instante = ahora()
        val visibles = flota?.robots.orEmpty().filter {
            (!criticos || it.critico) &&
                (it.name.contains(texto, ignoreCase = true) || it.id.contains(texto, ignoreCase = true))
        }
        return RobotUiState(
            estadoFlota = when {
                flota == null && proceso.fallo != null -> EstadoFlota.ERROR_SIN_DATOS
                flota == null -> EstadoFlota.CARGA_INICIAL
                flota.robots.isEmpty() -> EstadoFlota.VACIA_CONFIRMADA
                else -> EstadoFlota.CON_DATOS
            },
            robots = visibles.map {
                val solicitud = proceso.solicitudes[it.id]
                RobotUi(
                    robot = it,
                    // Redondeo hacia arriba: 30,4 s se muestra como 31 s, coherente con el bloqueo.
                    antiguedadSegundos = (it.antiguedadMs(instante) + 999) / 1_000,
                    motivosBloqueo = it.motivosBloqueo(solicitud == EstadoSolicitud.EN_CURSO, instante),
                    solicitud = solicitud
                )
            },
            totalFlota = flota?.robots?.size ?: 0,
            consultadaEn = flota?.consultadaEn,
            actualizando = proceso.actualizando,
            fallo = proceso.fallo,
            soloCriticos = criticos,
            operadorCargando = proceso.operadorCargando,
            operadorMensaje = proceso.operadorMensaje
        )
    }

    companion object {
        private const val CLAVE_CRITICOS = "soloCriticos"
        private const val CLAVE_BUSQUEDA = "busqueda"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY])
                RobotViewModel(RobotRepositoryImpl.get(app), createSavedStateHandle())
            }
        }
    }
}
