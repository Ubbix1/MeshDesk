package com.example.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import com.example.network.WireProtocol
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

@Entity(tableName = "saved_peers")
data class SavedPeerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val alias: String,
    val deskId: String,
    val tailscaleIp: String,
    val port: Int = WireProtocol.DEFAULT_PORT,
    val osType: String = "android",
    val isFavorite: Boolean = false,
    val lastConnectedAtMs: Long = System.currentTimeMillis(),
)

@Entity(tableName = "session_logs")
data class SessionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val peerName: String,
    val peerIp: String,
    val role: String, // "HOST" or "CONTROLLER"
    val authMethod: String, // "PIN" or "UNATTENDED"
    val startedAtMs: Long,
    val durationSeconds: Long,
    val avgRttMs: Long,
    val outcome: String, // "COMPLETED", "REJECTED", "AUTH_FAILED", "DISCONNECTED"
)

@Dao
interface PeerDao {
    @Query("SELECT * FROM saved_peers ORDER BY isFavorite DESC, lastConnectedAtMs DESC")
    fun observeAllPeers(): Flow<List<SavedPeerEntity>>

    @Query("SELECT * FROM saved_peers WHERE tailscaleIp = :ip LIMIT 1")
    suspend fun findByIp(ip: String): SavedPeerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeer(peer: SavedPeerEntity): Long

    @Query("UPDATE saved_peers SET isFavorite = :favorite WHERE id = :id")
    suspend fun setFavorite(id: Long, favorite: Boolean)

    @Query("DELETE FROM saved_peers WHERE id = :id")
    suspend fun deletePeer(id: Long)
}

@Dao
interface SessionLogDao {
    @Query("SELECT * FROM session_logs ORDER BY startedAtMs DESC LIMIT 100")
    fun observeRecentLogs(): Flow<List<SessionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: SessionLogEntity)

    @Query("DELETE FROM session_logs")
    suspend fun clearLogs()
}

@Database(
    entities = [SavedPeerEntity::class, SessionLogEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class MeshDeskDatabase : RoomDatabase() {
    abstract fun peerDao(): PeerDao
    abstract fun sessionLogDao(): SessionLogDao
}

class PeerRepository(
    private val peerDao: PeerDao,
    private val sessionLogDao: SessionLogDao,
) {
    val savedPeers: Flow<List<SavedPeerEntity>> = peerDao.observeAllPeers()
    val sessionLogs: Flow<List<SessionLogEntity>> = sessionLogDao.observeRecentLogs()

    suspend fun saveOrUpdatePeer(
        alias: String,
        deskId: String,
        tailscaleIp: String,
        port: Int,
        osType: String,
        isFavorite: Boolean = false,
    ) {
        val existing = peerDao.findByIp(tailscaleIp.trim())
        val entity = if (existing != null) {
            existing.copy(
                alias = alias.ifBlank { existing.alias },
                deskId = deskId.ifBlank { existing.deskId },
                port = port,
                osType = osType.ifBlank { existing.osType },
                lastConnectedAtMs = System.currentTimeMillis(),
            )
        } else {
            SavedPeerEntity(
                alias = alias.ifBlank { tailscaleIp.trim() },
                deskId = deskId.ifBlank { "--- --- ---" },
                tailscaleIp = tailscaleIp.trim(),
                port = port,
                osType = osType.ifBlank { "android" },
                isFavorite = isFavorite,
                lastConnectedAtMs = System.currentTimeMillis(),
            )
        }
        peerDao.upsertPeer(entity)
    }

    suspend fun toggleFavorite(peer: SavedPeerEntity) {
        peerDao.setFavorite(peer.id, !peer.isFavorite)
    }

    suspend fun deletePeer(id: Long) {
        peerDao.deletePeer(id)
    }

    suspend fun logSession(log: SessionLogEntity) {
        sessionLogDao.insertLog(log)
    }

    suspend fun clearSessionLogs() {
        sessionLogDao.clearLogs()
    }

    fun serializePeersToJson(peers: List<SavedPeerEntity>): String {
        val array = JSONArray()
        for (p in peers) {
            array.put(
                JSONObject().apply {
                    put("alias", p.alias)
                    put("deskId", p.deskId)
                    put("tailscaleIp", p.tailscaleIp)
                    put("port", p.port)
                    put("osType", p.osType)
                    put("isFavorite", p.isFavorite)
                }
            )
        }
        return JSONObject().apply {
            put("schema", "meshdesk-peers-v1")
            put("exportedAtMs", System.currentTimeMillis())
            put("peers", array)
        }.toString(2)
    }

    suspend fun importPeersFromJson(jsonContent: String): Int {
        val root = JSONObject(jsonContent)
        val array = root.getJSONArray("peers")
        var imported = 0
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val ip = obj.optString("tailscaleIp", "").trim()
            if (ip.isEmpty()) continue
            saveOrUpdatePeer(
                alias = obj.optString("alias", ip),
                deskId = obj.optString("deskId", "--- --- ---"),
                tailscaleIp = ip,
                port = obj.optInt("port", WireProtocol.DEFAULT_PORT),
                osType = obj.optString("osType", "android"),
                isFavorite = obj.optBoolean("isFavorite", false),
            )
            imported++
        }
        return imported
    }
}
