package com.rebook.app.data.sync

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.sftpDataStore by preferencesDataStore(name = "rebook_sftp_sync_prefs")

data class SftpConfig(
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val usePrivateKey: Boolean = false,
    val password: String = "",
    val privateKeyPem: String = "",
    val privateKeyPassphrase: String = "",
    val remotePath: String = "/rebook",
    val localTreeUri: String = "",
    val localFolderLabel: String = "",
    val parallelWorkers: Int = 4,
    val verifyIntegrity: Boolean = true,
    val syncDownload: Boolean = true,
    val syncUpload: Boolean = true,
    val syncProgressAndNotes: Boolean = true,
    val syncReaderSettings: Boolean = true,
    val autoSyncOnStart: Boolean = false,
    val lastSyncedAt: Long = 0L,
    val lastSyncSummary: String = ""
) {
    val isConfigured: Boolean
        get() = host.isNotBlank() && username.isNotBlank() && (
            if (usePrivateKey) privateKeyPem.isNotBlank() else password.isNotBlank()
        )
}

class SftpConfigRepository(private val context: Context) {

    private object Keys {
        val HOST = stringPreferencesKey("sftp_host")
        val PORT = intPreferencesKey("sftp_port")
        val USERNAME = stringPreferencesKey("sftp_username")
        val USE_PRIVATE_KEY = booleanPreferencesKey("sftp_use_private_key")
        val PASSWORD = stringPreferencesKey("sftp_password")
        val PRIVATE_KEY_PEM = stringPreferencesKey("sftp_private_key_pem")
        val PRIVATE_KEY_PASSPHRASE = stringPreferencesKey("sftp_private_key_passphrase")
        val REMOTE_PATH = stringPreferencesKey("sftp_remote_path")
        val LOCAL_TREE_URI = stringPreferencesKey("sftp_local_tree_uri")
        val LOCAL_FOLDER_LABEL = stringPreferencesKey("sftp_local_folder_label")
        val PARALLEL_WORKERS = intPreferencesKey("sftp_parallel_workers")
        val VERIFY_INTEGRITY = booleanPreferencesKey("sftp_verify_integrity")
        val SYNC_DOWNLOAD = booleanPreferencesKey("sftp_sync_download")
        val SYNC_UPLOAD = booleanPreferencesKey("sftp_sync_upload")
        val SYNC_PROGRESS_NOTES = booleanPreferencesKey("sftp_sync_progress_notes")
        val SYNC_READER_SETTINGS = booleanPreferencesKey("sftp_sync_reader_settings")
        val AUTO_SYNC_ON_START = booleanPreferencesKey("sftp_auto_sync_on_start")
        val LAST_SYNCED_AT = longPreferencesKey("sftp_last_synced_at")
        val LAST_SYNC_SUMMARY = stringPreferencesKey("sftp_last_sync_summary")
    }

    val configFlow: Flow<SftpConfig> = context.sftpDataStore.data.map { p ->
        SftpConfig(
            host = p[Keys.HOST] ?: "",
            port = (p[Keys.PORT] ?: 22).coerceIn(1, 65535),
            username = p[Keys.USERNAME] ?: "",
            usePrivateKey = p[Keys.USE_PRIVATE_KEY] ?: false,
            password = p[Keys.PASSWORD] ?: "",
            privateKeyPem = p[Keys.PRIVATE_KEY_PEM] ?: "",
            privateKeyPassphrase = p[Keys.PRIVATE_KEY_PASSPHRASE] ?: "",
            remotePath = (p[Keys.REMOTE_PATH] ?: "/rebook").ifBlank { "/rebook" },
            localTreeUri = p[Keys.LOCAL_TREE_URI] ?: "",
            localFolderLabel = p[Keys.LOCAL_FOLDER_LABEL] ?: "",
            parallelWorkers = (p[Keys.PARALLEL_WORKERS] ?: 4).coerceIn(1, 6),
            verifyIntegrity = p[Keys.VERIFY_INTEGRITY] ?: true,
            syncDownload = p[Keys.SYNC_DOWNLOAD] ?: true,
            syncUpload = p[Keys.SYNC_UPLOAD] ?: true,
            syncProgressAndNotes = p[Keys.SYNC_PROGRESS_NOTES] ?: true,
            syncReaderSettings = p[Keys.SYNC_READER_SETTINGS] ?: true,
            autoSyncOnStart = p[Keys.AUTO_SYNC_ON_START] ?: false,
            lastSyncedAt = p[Keys.LAST_SYNCED_AT] ?: 0L,
            lastSyncSummary = p[Keys.LAST_SYNC_SUMMARY] ?: ""
        )
    }

    suspend fun getConfig(): SftpConfig = configFlow.first()

    suspend fun setSyncReaderSettings(enabled: Boolean) {
        context.sftpDataStore.edit { p ->
            p[Keys.SYNC_READER_SETTINGS] = enabled
        }
    }

    suspend fun saveConfig(config: SftpConfig) {
        context.sftpDataStore.edit { p ->
            p[Keys.HOST] = config.host.trim()
            p[Keys.PORT] = config.port.coerceIn(1, 65535)
            p[Keys.USERNAME] = config.username.trim()
            p[Keys.USE_PRIVATE_KEY] = config.usePrivateKey
            p[Keys.PASSWORD] = config.password
            p[Keys.PRIVATE_KEY_PEM] = config.privateKeyPem.trim()
            p[Keys.PRIVATE_KEY_PASSPHRASE] = config.privateKeyPassphrase
            p[Keys.REMOTE_PATH] = config.remotePath.trim().ifBlank { "/rebook" }
            p[Keys.LOCAL_TREE_URI] = config.localTreeUri.trim()
            p[Keys.LOCAL_FOLDER_LABEL] = config.localFolderLabel.trim()
            p[Keys.PARALLEL_WORKERS] = config.parallelWorkers.coerceIn(1, 6)
            p[Keys.VERIFY_INTEGRITY] = config.verifyIntegrity
            p[Keys.SYNC_DOWNLOAD] = config.syncDownload
            p[Keys.SYNC_UPLOAD] = config.syncUpload
            p[Keys.SYNC_PROGRESS_NOTES] = config.syncProgressAndNotes
            p[Keys.SYNC_READER_SETTINGS] = config.syncReaderSettings
            p[Keys.AUTO_SYNC_ON_START] = config.autoSyncOnStart
        }
    }

    suspend fun recordSyncResult(timestamp: Long, summary: String) {
        context.sftpDataStore.edit { p ->
            p[Keys.LAST_SYNCED_AT] = timestamp
            p[Keys.LAST_SYNC_SUMMARY] = summary
        }
    }
}
