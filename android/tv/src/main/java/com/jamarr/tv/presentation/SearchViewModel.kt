package com.jamarr.tv.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamarr.android.data.SearchResponse
import com.jamarr.tv.TvContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SearchFilter(val label: String) { All("All"), Artists("Artists"), Albums("Albums"), Tracks("Tracks") }

data class SearchUi(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.All,
    val results: Load<SearchResponse>? = null,
)

/** Search as you type (after a short pause); the query is kept in Recent once it found something. */
class SearchViewModel(private val c: TvContainer) : ViewModel() {
    private val mutable = MutableStateFlow(SearchUi())
    val state: StateFlow<SearchUi> = mutable.asStateFlow()
    val recent: StateFlow<List<String>> = c.settings.recent.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private var job: Job? = null

    /**
     * [immediate] skips the typing pause; [remember] keeps the query in Recent when it finds something (a submitted,
     * spoken or picked search; never the pauses while typing).
     */
    fun setQuery(q: String, immediate: Boolean = false, remember: Boolean = false) {
        mutable.value = mutable.value.copy(query = q)
        job?.cancel()
        if (q.isBlank()) {
            mutable.value = mutable.value.copy(results = null)
            return
        }
        job = viewModelScope.launch {
            if (!immediate) delay(350)
            if (mutable.value.results == null) mutable.value = mutable.value.copy(results = Load.Loading)
            val result = try {
                Load.Ready(c.api.search(c.serverUrl, c.tokenHolder.get(), q.trim()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Failed(e.userMessage())
            }
            mutable.value = mutable.value.copy(results = result)
            if (remember && result is Load.Ready && (result.value.artists.isNotEmpty() || result.value.albums.isNotEmpty() || result.value.tracks.isNotEmpty())) {
                c.settings.addRecentSearch(q)
            }
        }
    }

    fun setFilter(f: SearchFilter) { mutable.value = mutable.value.copy(filter = f) }

    /** A result was opened or played: the query was worth keeping. */
    fun remember() {
        val q = mutable.value.query
        if (q.isNotBlank()) viewModelScope.launch { c.settings.addRecentSearch(q) }
    }
}
