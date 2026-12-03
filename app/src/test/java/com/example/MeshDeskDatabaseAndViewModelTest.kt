package com.example

import android.app.Application
import android.os.Looper
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.MeshDeskDatabase
import com.example.data.PeerRepository
import com.example.data.SavedPeerEntity
import com.example.data.SessionLogEntity
import com.example.security.CryptoAuth
import com.example.ui.MeshDeskViewModel
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MeshDeskDatabaseAndViewModelTest {

    @Test
    fun roomMigration1To2DeduplicatesPeersAndAddsUniqueIndexAndFingerprint() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val dbName = "migration_test_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // Create schema version 1 manually with duplicate tailscaleIp rows
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `saved_peers` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `alias` TEXT NOT NULL,
                            `deskId` TEXT NOT NULL,
                            `tailscaleIp` TEXT NOT NULL,
                            `port` INTEGER NOT NULL,
                            `osType` TEXT NOT NULL,
                            `isFavorite` INTEGER NOT NULL,
                            `lastConnectedAtMs` INTEGER NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `session_logs` (
                            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `peerName` TEXT NOT NULL,
                            `peerIp` TEXT NOT NULL,
                            `role` TEXT NOT NULL,
                            `authMethod` TEXT NOT NULL,
                            `startedAtMs` INTEGER NOT NULL,
                            `durationSeconds` INTEGER NOT NULL,
                            `avgRttMs` INTEGER NOT NULL,
                            `outcome` TEXT NOT NULL
                        )
                        """.trimIndent()
                    )
                    db.execSQL(
                        "INSERT INTO saved_peers (id, alias, deskId, tailscaleIp, port, osType, isFavorite, lastConnectedAtMs) " +
                            "VALUES (1, 'OldAlias', '111 222 333', '100.64.0.10', 7070, 'android', 0, 1000)"
                    )
                    db.execSQL(
                        "INSERT INTO saved_peers (id, alias, deskId, tailscaleIp, port, osType, isFavorite, lastConnectedAtMs) " +
                            "VALUES (2, 'WorkTablet', '111 222 333', '100.64.0.10', 7070, 'android', 1, 2000)"
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()

        FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase.close()

        val migratedDb = Room.databaseBuilder(context, MeshDeskDatabase::class.java, dbName)
            .addMigrations(MeshDeskDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()

        try {
            val repo = PeerRepository(migratedDb.peerDao(), migratedDb.sessionLogDao())
            val peers = repo.savedPeers.first()
            assertEquals(1, peers.size)
            assertEquals("WorkTablet", peers.first().alias)
            assertEquals("", peers.first().hostIdentityFingerprint)

            // Reconnecting with overwriteAlias = false must preserve custom alias and store fingerprint
            repo.saveOrUpdatePeer(
                alias = "Pixel Device",
                deskId = "111 222 333",
                tailscaleIp = "100.64.0.10",
                port = 7070,
                osType = "android",
                overwriteAlias = false,
                hostIdentityFingerprint = "abcd1234",
            )
            val updated = repo.findPeerByIp("100.64.0.10")
            assertNotNull(updated)
            assertEquals("WorkTablet", updated!!.alias)
            assertEquals("abcd1234", updated.hostIdentityFingerprint)

            repo.resetPeerFingerprint(updated.id)
            assertEquals("", repo.findPeerByIp("100.64.0.10")?.hostIdentityFingerprint)

            repo.logSession(
                SessionLogEntity(
                    peerName = "WorkTablet",
                    peerIp = "100.64.0.10",
                    role = "CONTROLLER",
                    authMethod = "PIN",
                    startedAtMs = 5000L,
                    durationSeconds = 12L,
                    avgRttMs = 28L,
                    outcome = "COMPLETED",
                )
            )
            assertEquals(1, repo.sessionLogs.first().size)
        } finally {
            migratedDb.close()
            File(dbFile.absolutePath).delete()
        }
    }

    @Test
    fun parsePeerTargetInputHandlesInviteCodesInlinePortsAndRejectsInvalid9DigitCodes() {
        val samplePeers = listOf(
            SavedPeerEntity(
                id = 1L,
                alias = "StudioTablet",
                deskId = "482 910 357",
                tailscaleIp = "100.101.42.19",
                port = 8443,
            )
        )

        val inviteIp = "100.101.42.19"
        val inviteCode = com.example.network.InviteCodeCodec.encodeTailscaleIp(inviteIp)!!
        val parsedInvite = MeshDeskViewModel.parsePeerTargetInput("$inviteCode:9001", 7070, emptyList())
        assertEquals(inviteIp to 9001, parsedInvite)

        val parsedSavedDeskId = MeshDeskViewModel.parsePeerTargetInput("482 910 357", 7070, samplePeers)
        assertEquals("100.101.42.19" to 8443, parsedSavedDeskId)

        val parsedInvalidNineDigits = MeshDeskViewModel.parsePeerTargetInput("999 999 999", 7070, emptyList())
        assertNull(parsedInvalidNineDigits)

        val parsedMagicDns = MeshDeskViewModel.parsePeerTargetInput("pixel-host.tailnet.ts.net:7075", 7070, emptyList())
        assertEquals("pixel-host.tailnet.ts.net" to 7075, parsedMagicDns)
    }

    @Test
    fun viewModelEnforcesStrictTailscaleOnlyAndMin10CharUnattendedPassword() = runBlocking<Unit> {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = MeshDeskViewModel(app)

        assertTrue(vm.settings.value.tailscaleOnlyMode)

        // Direct LAN address should be rejected with a clear Tailscale-only message
        val messages = mutableListOf<String>()
        val job = launch(Dispatchers.Unconfined) {
            vm.uiMessages.collect { msg ->
                messages.add(msg)
            }
        }

        vm.connectToPeer("192.168.1.50")
        assertTrue(
            "Expected strict Tailscale-only error message, got: $messages",
            messages.any { it.contains("Strict Tailscale-Only", ignoreCase = true) }
        )

        messages.clear()
        vm.saveUnattendedSettings(enabled = true, newPassword = "short9chr")
        repeat(10) {
            shadowOf(Looper.getMainLooper()).idle()
            if (messages.any { it.contains("10") }) return@repeat
            delay(25L)
        }
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "Expected >=${CryptoAuth.MIN_UNATTENDED_PASSWORD_LENGTH} char requirement message, got: $messages",
            messages.any { it.contains("10") }
        )
        job.cancel()
    }
}
