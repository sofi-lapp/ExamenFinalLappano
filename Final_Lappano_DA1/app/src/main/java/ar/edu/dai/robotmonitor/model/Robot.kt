package ar.edu.dai.robotmonitor.model

const val BATERIA_MINIMA = 20
const val ANTIGUEDAD_MAXIMA_MS = 30_000L

/** Modelo de la app. No conoce Room, Retrofit ni Compose. */
data class Robot(
    val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
) {
    val critico: Boolean get() = status == "ERROR" || battery < BATERIA_MINIMA

    fun antiguedadMs(ahora: Long): Long = (ahora - updatedAt).coerceAtLeast(0)

    fun motivosBloqueo(solicitudEnCurso: Boolean, ahora: Long): List<String> = buildList {
        if (solicitudEnCurso) add("ya hay una solicitud en curso")
        if (status != "IDLE") add("el estado es $status y se requiere IDLE")
        if (battery < BATERIA_MINIMA) add("la batería es menor al $BATERIA_MINIMA%")
        if (antiguedadMs(ahora) > ANTIGUEDAD_MAXIMA_MS) add("la telemetría tiene más de 30 s")
    }
}
data class Flota(val robots: List<Robot>, val consultadaEn: Long)
data class Operador(val nombre: String, val usuario: String, val esPublico: Boolean)
enum class FalloConsulta { SERVIDOR, COMUNICACION, RESPUESTA_INVALIDA }
enum class EstadoSolicitud { EN_CURSO, ACEPTADA, RECHAZADA, DESCONOCIDA }
