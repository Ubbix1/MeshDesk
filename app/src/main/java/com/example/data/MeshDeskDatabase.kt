package com.example.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.network.WireProtocol
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

@Entity(
    tableName = "saved_peers",
    indices = [Index(value = ["tailscaleIp"], unique = true)],
)
data class SavedPeerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val alias: String,
    val deskId: String,
    val tailscaleIp: String,
    val port: Int = WireProtocol.DEFAULT_PORT,
    val osType: String = "android",
    val isFavorite: Boolean = false,
    val lastConnectedAtMs: Long = System.currentTimeMillis(),
    val hostIdentityFingerprint: String = "",
)

@Entity(tableName = "session_logs")
data class SessionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val peerName: String,
    val peerIp: String,
    val role: String, // "HOST" or "CONTROLLER"
    val authMethod: String, // "PIN", "UNATTENDED", "RECONNECT_TOKEN", "TAILSCALE_GUARD", "RATE_LIMIT"
    val startedAtMs: Long,
    val durationSeconds: Long,
    val avgRttMs: Long,
    val outcome: String, // "COMPLETED", "HOST_DISCONNECTED", "REJECTED", "AUTH_FAILED", "AUTH_LOCKED_OUT", "BLOCKED_NON_TAILSCALE", "RECONNECT_FAILED", "ERROR"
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

    @Query("UPDATE saved_peers SET alias = :alias WHERE id = :id")
    suspend fun updateAlias(id: Long, alias: String)

    @Query("UPDATE saved_peers SET hostIdentityFingerprint = :fingerprint WHERE tailscaleIp = :ip")
    suspend fun updateIdentityFingerprint(ip: String, fingerprint: String)

    @Query("UPDATE saved_peers SET hostIdentityFingerprint = '' WHERE id = :id")
    suspend fun clearIdentityFingerprint(id: Long)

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
    version = 2,
    exportSchema = false,
)
abstract class MeshDeskDatabase : RoomDatabase() {
    abstract fun peerDao(): PeerDao
    abstract fun sessionLogDao(): SessionLogDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "DELETE FROM saved_peers WHERE id NOT IN (SELECT MAX(id) FROM saved_peers GROUP BY tailscaleIp)"
                )
                db.execSQL(
                    "ALTER TABLE saved_peers ADD COLUMN hostIdentityFingerprint TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_saved_peers_tailscaleIp ON saved_peers(tailscaleIp)"
                )
            }
        }
    }
}

class PeerRepository(
    private val peerDao: PeerDao,
    private val sessionLogDao: SessionLogDao,
) {
    val savedPeers: Flow<List<SavedPeerEntity>> = peerDao.observeAllPeers()
    val sessionLogs: Flow<List<SessionLogEntity>> = sessionLogDao.observeRecentLogs()

    suspend fun findPeerByIp(ip: String): SavedPeerEntity? = peerDao.findByIp(ip.trim())

    suspend fun saveOrUpdatePeer(
        alias: String,
        deskId: String,
        tailscaleIp: String,
        port: Int,
        osType: String,
        isFavorite: Boolean = false,
        overwriteAlias: Boolean = false,
        hostIdentityFingerprint: String = "",
    ) {
        val cleanIp = tailscaleIp.trim()
        if (cleanIp.isEmpty()) return
        val existing = peerDao.findByIp(cleanIp)
        val entity = if (existing != null) {
            existing.copy(
                alias = if (overwriteAlias && alias.isNotBlank()) alias.trim() else existing.alias.ifBlank { alias.trim() },
                deskId = deskId.ifBlank { existing.deskId },
                port = port,
                osType = osType.ifBlank { existing.osType },
                lastConnectedAtMs = System.currentTimeMillis(),
                hostIdentityFingerprint = hostIdentityFingerprint.ifBlank { existing.hostIdentityFingerprint },
            )
        } else {
            SavedPeerEntity(
                alias = alias.trim().ifBlank { cleanIp },
                deskId = deskId.ifBlank { "--- --- ---" },
                tailscaleIp = cleanIp,
                port = port,
                osType = osType.ifBlank { "android" },
                isFavorite = isFavorite,
                lastConnectedAtMs = System.currentTimeMillis(),
                hostIdentityFingerprint = hostIdentityFingerprint,
            )
        }
        peerDao.upsertPeer(entity)
    }

    suspend fun toggleFavorite(peer: SavedPeerEntity) {
        peerDao.setFavorite(peer.id, !peer.isFavorite)
    }

    suspend fun renamePeer(id: Long, newAlias: String) {
        val clean = newAlias.trim()
        if (clean.isNotEmpty()) {
            peerDao.updateAlias(id, clean)
        }
    }

    suspend fun updatePeerFingerprint(tailscaleIp: String, fingerprint: String) {
        if (tailscaleIp.isNotBlank() && fingerprint.isNotBlank()) {
            peerDao.updateIdentityFingerprint(tailscaleIp.trim(), fingerprint)
        }
    }

    suspend fun resetPeerFingerprint(id: Long) {
        peerDao.clearIdentityFingerprint(id)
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
                    if (p.hostIdentityFingerprint.isNotBlank()) {
                        put("hostIdentityFingerprint", p.hostIdentityFingerprint)
                    }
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
                overwriteAlias = true,
                hostIdentityFingerprint = obj.optString("hostIdentityFingerprint", ""),
            )
            imported++
        }
        return imported
    }
}
