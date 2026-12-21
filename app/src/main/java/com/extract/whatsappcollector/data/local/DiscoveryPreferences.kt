package com.extract.whatsappcollector.data.local

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface DiscoveryPreferences {
    val isDiscoveryEnabled: Flow<Boolean>
    fun isDiscoveryEnabledSync(): Boolean
    fun setDiscoveryEnabled(enabled: Boolean)
}

class SharedPrefsDiscoveryPreferences(context: Context) : DiscoveryPreferences {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(prefs.getBoolean(KEY_DISCOVERY_ENABLED, true))

    override val isDiscoveryEnabled: StateFlow<Boolean> = _state.asStateFlow()

    override fun isDiscoveryEnabledSync(): Boolean = _state.value

    override fun setDiscoveryEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DISCOVERY_ENABLED, enabled).apply()
        _state.value = enabled
    }

    companion object {
        private const val PREFS_NAME = "whatsapp_collector_privacy_prefs"
        private const val KEY_DISCOVERY_ENABLED = "group_discovery_enabled"
    }
}

class InMemoryDiscoveryPreferences(initial: Boolean = true) : DiscoveryPreferences {
    private val _state = MutableStateFlow(initial)
    override val isDiscoveryEnabled: Flow<Boolean> = _state.asStateFlow()
    override fun isDiscoveryEnabledSync(): Boolean = _state.value
    override fun setDiscoveryEnabled(enabled: Boolean) {
        _state.value = enabled
    }
}
