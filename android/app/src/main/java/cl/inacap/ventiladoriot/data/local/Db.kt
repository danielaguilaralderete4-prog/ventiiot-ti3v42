package cl.inacap.ventiladoriot.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** Lectura de telemetria; `synced` indica si ya se subio a Firestore. */
@Entity(tableName = "readings")
data class ReadingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val seq: Long,
    val t: Double,
    val h: Double,
    val fan: Boolean,
    val mode: String,
    val th: Double,
    val bat: Int,
    val ts: Long,
    val buf: Boolean,
    val intervalSec: Int = 0,
    val synced: Boolean = false
)

/** Evento de seguridad / operacion (comandos, ACK, tramas rechazadas, logins). */
@Entity(tableName = "events")
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val detail: String,
    val ts: Long,
    val uid: String,
    val synced: Boolean = false
)

/** Comando emitido sin conexion; se envia al reconectar si no supera 5 min. */
@Entity(tableName = "pending_commands")
data class PendingCommandEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val op: String,
    val value: String,
    val createdAt: Long
)

@Dao
interface ReadingDao {
    @Insert suspend fun insert(r: ReadingEntity): Long
    @Query("SELECT * FROM readings ORDER BY ts DESC LIMIT 1") fun latest(): Flow<ReadingEntity?>
    @Query("SELECT * FROM readings WHERE ts >= :since ORDER BY ts ASC LIMIT 5000")
    fun since(since: Long): Flow<List<ReadingEntity>>
    @Query("SELECT * FROM readings WHERE synced = 0 ORDER BY ts ASC LIMIT :limit")
    suspend fun unsynced(limit: Int): List<ReadingEntity>
    @Query("UPDATE readings SET synced = 1 WHERE id IN (:ids)") suspend fun markSynced(ids: List<Long>)
    @Query("DELETE FROM readings WHERE synced = 1 AND ts < :before") suspend fun deleteSyncedBefore(before: Long)
    @Query("SELECT COUNT(*) FROM readings WHERE synced = 0") fun unsyncedCount(): Flow<Int>
}

@Dao
interface EventDao {
    @Insert suspend fun insert(e: EventEntity): Long
    @Query("SELECT * FROM events ORDER BY ts DESC LIMIT 300") fun recent(): Flow<List<EventEntity>>
    @Query("SELECT COUNT(*) FROM events WHERE type = 'FRAME_REJECTED'") fun rejectedCount(): Flow<Int>
    @Query("SELECT * FROM events WHERE synced = 0 ORDER BY ts ASC LIMIT :limit")
    suspend fun unsynced(limit: Int): List<EventEntity>
    @Query("UPDATE events SET synced = 1 WHERE id IN (:ids)") suspend fun markSynced(ids: List<Long>)
    @Query("DELETE FROM events WHERE synced = 1 AND ts < :before") suspend fun deleteSyncedBefore(before: Long)
}

@Dao
interface PendingCommandDao {
    @Insert suspend fun insert(c: PendingCommandEntity): Long
    @Query("SELECT * FROM pending_commands ORDER BY createdAt ASC") suspend fun all(): List<PendingCommandEntity>
    @Query("DELETE FROM pending_commands WHERE id = :id") suspend fun delete(id: Long)
    @Query("SELECT COUNT(*) FROM pending_commands") fun count(): Flow<Int>
}

@Database(
    entities = [ReadingEntity::class, EventEntity::class, PendingCommandEntity::class],
    version = 1,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun readings(): ReadingDao
    abstract fun events(): EventDao
    abstract fun pending(): PendingCommandDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "ventiiot.db").build()
    }
}
