package com.jamarr.tv.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamarr.tv.TvContainer
import com.jamarr.tv.updates.UpdateState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Stream qualities the server offers (`/api/stream-url?quality=`, the phone app's ladder), best first. */
enum class StreamQuality(val value: String, val label: String) {
    Original("original", "Original, as stored"),
    Flac2448("flac_24_48", "FLAC 24-bit / 48 kHz"),
    Flac1648("flac_16_48", "FLAC 16-bit / 48 kHz"),
    Mp3("mp3_320", "MP3 320 kb/s"),
    Opus("opus_128", "Opus 128 kb/s"),
}

class SettingsViewModel(private val c: TvContainer) : ViewModel() {
    val server: String get() = c.serverUrl
    val displayName: StateFlow<String> = c.displayName
    val quality: StateFlow<String> = c.settings.stored.map { it.quality }.stateIn(viewModelScope, SharingStarted.Eagerly, c.quality)
    val update: StateFlow<UpdateState> = c.updater.state
    val updatesEnabled: Boolean get() = c.updater.enabled
    val version: String get() = c.updater.currentName

    fun setQuality(q: StreamQuality) = viewModelScope.launch { c.setQuality(q.value) }
    fun checkForUpdate() = viewModelScope.launch { c.updater.check(force = true) }
    fun installUpdate() = viewModelScope.launch { c.updater.install() }
    fun signOut() = viewModelScope.launch { c.signOut() }
    val recentSearches: StateFlow<List<String>> = c.settings.recent.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    fun clearRecentSearches() = viewModelScope.launch { c.settings.clearRecentSearches() }
}
