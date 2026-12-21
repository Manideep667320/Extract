package com.extract.whatsappcollector.data.local

import android.content.Context
import com.extract.whatsappcollector.core.Constants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class SyncSettingsState(
    val clientDeviceId: String,
    val backendBaseUrl: String = Constants.DEFAULT_BACKEND_BASE_URL,
    val cloudSyncEnabled: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val lastSyncTimestamp: Long = 0L,
    val lastSyncSummary: String = "Not synced yet"
)

interface SyncPreferences {
    val state: Flow<SyncSettingsState>
    fun current(): SyncSettingsState
    fun setBackendBaseUrl(url: String)
    fun setCloudSyncEnabled(enabled: Boolean)
    fun setOnboardingCompleted(completed: Boolean)
    fun recordSyncResult(timestamp: Long, summary: String)
}

class SharedPrefsSyncPreferences(context: Context) : SyncPreferences {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(loadInitial())
    override val state: StateFlow<SyncSettingsState> = _state.asStateFlow()

    private fun loadInitial(): SyncSettingsState {
        var deviceId = prefs.getString(KEY_DEVICE_ID, null)
        if (deviceId.isNullOrBlank()) {
            deviceId = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_DEVICE_ID, deviceId).apply()
        }
        var baseUrl = prefs.getString(KEY_BASE_URL, Constants.DEFAULT_BACKEND_BASE_URL)
            ?.takeIf { it.isNotBlank() } ?: Constants.DEFAULT_BACKEND_BASE_URL
        if (!prefs.getBoolean(KEY_MIGRATED_CLOUD_DEFAULT, false)) {
            if (baseUrl == LEGACY_EMULATOR_URL) {
                baseUrl = Constants.DEFAULT_BACKEND_BASE_URL
                prefs.edit().putString(KEY_BASE_URL, baseUrl).apply()
            }
            prefs.edit().putBoolean(KEY_MIGRATED_CLOUD_DEFAULT, true).apply()
        }
        return SyncSettingsState(
            clientDeviceId = deviceId,
            backendBaseUrl = normalizeBaseUrl(baseUrl),
            cloudSyncEnabled = prefs.getBoolean(KEY_SYNC_ENABLED, true),
            onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false),
            lastSyncTimestamp = prefs.getLong(KEY_LAST_SYNC_TS, 0L),
            lastSyncSummary = prefs.getString(KEY_LAST_SYNC_SUMMARY, "Not synced yet") ?: "Not synced yet"
        )
    }

    override fun current(): SyncSettingsState = _state.value

    override fun setBackendBaseUrl(url: String) {
        val normalized = normalizeBaseUrl(url)
        prefs.edit().putString(KEY_BASE_URL, normalized).apply()
        _state.value = _state.value.copy(backendBaseUrl = normalized)
    }

    override fun setCloudSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SYNC_ENABLED, enabled).apply()
        _state.value = _state.value.copy(cloudSyncEnabled = enabled)
    }

    override fun setOnboardingCompleted(completed: Boolean) {
        prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, completed).apply()
        _state.value = _state.value.copy(onboardingCompleted = completed)
    }

    override fun recordSyncResult(timestamp: Long, summary: String) {
        prefs.edit()
            .putLong(KEY_LAST_SYNC_TS, timestamp)
            .putString(KEY_LAST_SYNC_SUMMARY, summary)
            .apply()
        _state.value = _state.value.copy(
            lastSyncTimestamp = timestamp,
            lastSyncSummary = summary
        )
    }

    companion object {
        private const val PREFS_NAME = "extract_sync_prefs"
        private const val KEY_DEVICE_ID = "client_device_id"
        private const val KEY_BASE_URL = "backend_base_url"
        private const val KEY_SYNC_ENABLED = "cloud_sync_enabled"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
        private const val KEY_LAST_SYNC_TS = "last_sync_timestamp"
        private const val KEY_LAST_SYNC_SUMMARY = "last_sync_summary"
        private const val KEY_MIGRATED_CLOUD_DEFAULT = "migrated_cloud_default_v1"
        private const val LEGACY_EMULATOR_URL = "http://10.0.2.2:8000/"

        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return Constants.DEFAULT_BACKEND_BASE_URL
            val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                val scheme = if (isLocalHost(trimmed)) "http://" else "https://"
                "$scheme$trimmed"
            }
            return if (withScheme.endsWith("/")) withScheme else "$withScheme/"
        }

        private fun isLocalHost(hostWithOptionalPort: String): Boolean {
            val host = hostWithOptionalPort.substringBefore("/").substringBefore(":").lowercase()
            return host == "localhost" ||
                host == "127.0.0.1" ||
                host == "10.0.2.2" ||
                host.startsWith("192.168.") ||
                host.startsWith("10.") ||
                host.matches(Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*"))
        }
    }
}

class InMemorySyncPreferences(
    initial: SyncSettingsState = SyncSettingsState(clientDeviceId = UUID.randomUUID().toString())
) : SyncPreferences {
    private val _state = MutableStateFlow(initial)
    override val state: Flow<SyncSettingsState> = _state.asStateFlow()
    override fun current(): SyncSettingsState = _state.value
    override fun setBackendBaseUrl(url: String) {
        _state.value = _state.value.copy(backendBaseUrl = SharedPrefsSyncPreferences.normalizeBaseUrl(url))
    }
    override fun setCloudSyncEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(cloudSyncEnabled = enabled)
    }
    override fun setOnboardingCompleted(completed: Boolean) {
        _state.value = _state.value.copy(onboardingCompleted = completed)
    }
    override fun recordSyncResult(timestamp: Long, summary: String) {
        _state.value = _state.value.copy(lastSyncTimestamp = timestamp, lastSyncSummary = summary)
    }
}
