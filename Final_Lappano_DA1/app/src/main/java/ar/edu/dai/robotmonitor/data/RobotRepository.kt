package ar.edu.dai.robotmonitor.data

import android.content.Context
import android.util.Log
import ar.edu.dai.robotmonitor.local.RobotDao
import ar.edu.dai.robotmonitor.local.RobotDatabase
import ar.edu.dai.robotmonitor.local.RobotEntity
import ar.edu.dai.robotmonitor.local.SincronizacionEntity
import ar.edu.dai.robotmonitor.mock.MockSettings
import ar.edu.dai.robotmonitor.mock.OperatorSource
import ar.edu.dai.robotmonitor.model.EstadoSolicitud
import ar.edu.dai.robotmonitor.model.FalloConsulta
import ar.edu.dai.robotmonitor.model.Flota
import ar.edu.dai.robotmonitor.model.Operador
import ar.edu.dai.robotmonitor.model.Robot
import ar.edu.dai.robotmonitor.remote.ApiClient
import ar.edu.dai.robotmonitor.remote.RobotDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import retrofit2.HttpException
import java.io.IOException

interface RobotRepository {
    val flota: Flow<Flota?>

    /** Devuelve null si salio bien. */
    suspend fun actualizar(): FalloConsulta?

    /** Envia una unica solicitud, sin reintentos Nunca devuelve EN_CURSO. */
    suspend fun solicitarOperacion(id: String): EstadoSolicitud

    /** Devuelve null si el directorio no responde. */
    suspend fun consultarOperador(): Operador?
}

class RobotRepositoryImpl(
    private val client: ApiClient,
    private val dao: RobotDao
) : RobotRepository {

    override val flota: Flow<Flota?> = dao.observarFlota().map { filas ->
        filas.entries.firstOrNull()?.let { (sincronizacion, robots) ->
            Flota(robots.map { it.toModel() }, sincronizacion.consultadaEn)
        }
    }

    override suspend fun actualizar(): FalloConsulta? = try {
        val robots = client.api.obtenerRobots().map { it.toEntity() }
        dao.reemplazarFlota(robots, SincronizacionEntity(consultadaEn = System.currentTimeMillis()))
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: HttpException) {
        FalloConsulta.SERVIDOR.also { Log.w(TAG, "Consulta de flota: HTTP ${e.code()}") }
    } catch (e: IOException) {
        FalloConsulta.COMUNICACION.also { Log.w(TAG, "Consulta de flota sin respuesta", e) }
    } catch (e: Exception) {
        FalloConsulta.RESPUESTA_INVALIDA.also { Log.w(TAG, "Respuesta de flota inválida", e) }
    }

    override suspend fun solicitarOperacion(id: String): EstadoSolicitud = try {
        if (client.api.solicitarOperacion(id).accepted) EstadoSolicitud.ACEPTADA
        else EstadoSolicitud.RECHAZADA
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        EstadoSolicitud.DESCONOCIDA.also { Log.w(TAG, "Solicitud de $id sin resultado", e) }
    }

    override suspend fun consultarOperador(): Operador? = try {
        val esPublico = client.operatorSource() == OperatorSource.PUBLIC
        val api = if (esPublico) client.publicOperator else client.mockOperator
        val ficha = api.consultarOperador()
        Operador(ficha.name, ficha.username, esPublico)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Consulta de operador fallida", e)
        null
    }

    companion object {
        private const val TAG = "RobotRepository"
        @Volatile private var instance: RobotRepository? = null

        fun get(context: Context): RobotRepository = instance ?: synchronized(this) {
            instance ?: RobotRepositoryImpl(
                ApiClient(MockSettings(context)),
                RobotDatabase.get(context).robotDao()
            ).also { instance = it }
        }
    }
}

private fun RobotDto.toEntity() = RobotEntity(id, name, sector, battery, status, updatedAt)
private fun RobotEntity.toModel() = Robot(id, name, sector, battery, status, updatedAt)
