package ar.edu.dai.robotmonitor.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "robots")
data class RobotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
)

@Entity(tableName = "sincronizacion")
data class SincronizacionEntity(
    @PrimaryKey val clave: Int = 0,
    val consultadaEn: Long
)

@Dao
interface RobotDao {

    @Query("SELECT * FROM sincronizacion LEFT JOIN robots ON 1 ORDER BY robots.id")
    fun observarFlota(): Flow<Map<SincronizacionEntity, List<RobotEntity>>>

    @Query("DELETE FROM robots")
    suspend fun eliminarTodos()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertarTodos(robots: List<RobotEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun guardarSincronizacion(sincronizacion: SincronizacionEntity)

    /** Se aplica todo o nada: si falla una inserción, se conserva la flota anterior. */
    @Transaction
    suspend fun reemplazarFlota(robots: List<RobotEntity>, sincronizacion: SincronizacionEntity) {
        eliminarTodos()
        insertarTodos(robots)
        guardarSincronizacion(sincronizacion)
    }
}

@Database(
    entities = [RobotEntity::class, SincronizacionEntity::class],
    version = 2,
    exportSchema = false
)
abstract class RobotDatabase : RoomDatabase() {
    abstract fun robotDao(): RobotDao

    companion object {
        @Volatile private var instance: RobotDatabase? = null

        // Agrega la tabla nueva y conserva los robots que ya estuvieran guardados.
        val MIGRACION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `sincronizacion` (`clave` INTEGER NOT NULL, `consultadaEn` INTEGER NOT NULL, PRIMARY KEY(`clave`))")
                db.execSQL("INSERT INTO sincronizacion SELECT 0, ultima FROM (SELECT MAX(updatedAt) AS ultima FROM robots) WHERE ultima IS NOT NULL")
            }
        }

        fun get(context: Context): RobotDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                RobotDatabase::class.java, "robots.db")
                .addMigrations(MIGRACION_1_2)
                .build().also { instance = it }
        }
    }
}
