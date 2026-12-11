package com.jamarr.tv.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jamarr.android.data.JamarrApiException
import com.jamarr.tv.TvContainer
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

fun Throwable.userMessage(): String = when (this) {
    is JamarrApiException -> message ?: "The server answered ${statusCode}."
    is IOException -> "Can't reach the Jamarr server."
    else -> message ?: "Something went wrong."
}

/** A screen that loads one thing from the server, can reload it, and keeps it while it is on the back stack. */
abstract class LoadingViewModel<T>(protected val c: TvContainer) : ViewModel() {
    private val mutable = MutableStateFlow<Load<T>>(Load.Loading)
    val state: StateFlow<Load<T>> = mutable.asStateFlow()
    private var job: Job? = null

    protected val server: String get() = c.serverUrl
    protected val token: String get() = c.tokenHolder.get()

    protected abstract suspend fun load(): T

    fun reload() {
        job?.cancel()
        job = viewModelScope.launch {
            if (mutable.value !is Load.Ready) mutable.value = Load.Loading
            mutable.value = try {
                Load.Ready(load())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Load.Failed(e.userMessage())
            }
        }
    }

    /** Changes the loaded value in place (a favourite toggled, a sort chosen). */
    protected fun update(transform: (T) -> T) {
        val s = mutable.value
        if (s is Load.Ready) mutable.value = Load.Ready(transform(s.value))
    }
}
