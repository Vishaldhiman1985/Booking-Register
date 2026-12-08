package com.example.bookingregister.catalogue

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed interface CatalogueScreenState {
    data object Idle : CatalogueScreenState
    data class Loading(val filters: CatalogueFilters) : CatalogueScreenState
    data class Ready(val page: CatalogueScreenPage) : CatalogueScreenState
    data class Error(val filters: CatalogueFilters) : CatalogueScreenState
}

/** Lazy synthetic state retained across activity recreation; no live IDs, network or disk writes. */
internal class CatalogueScreenViewModel : ViewModel() {
    private val mutable = MutableStateFlow<CatalogueScreenState>(CatalogueScreenState.Idle)
    val state = mutable.asStateFlow()
    var filters = CatalogueFilters()
        private set
    var scrollPosition = 0
    private var projection: CatalogueScreenProjection? = null
    private val loadMutex = Mutex()
    private var job: Job? = null

    fun open(context: Context) {
        if (mutable.value == CatalogueScreenState.Idle) load(context, filters)
    }

    fun load(context: Context, next: CatalogueFilters, debounce: Boolean = false) {
        val app = context.applicationContext
        if (next != filters) scrollPosition = 0
        filters = next
        job?.cancel()
        mutable.value = CatalogueScreenState.Loading(next)
        job = viewModelScope.launch {
            try {
                if (debounce) delay(150)
                val page = withContext(Dispatchers.Default) {
                    loadMutex.withLock {
                        val current = projection ?: CatalogueSeed.load(app).let { seed ->
                            CatalogueScreenProjection(seed, CataloguePreviewRepository(seed))
                        }.also { projection = it }
                        current.page(next)
                    }
                }
                mutable.value = CatalogueScreenState.Ready(page)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.value = CatalogueScreenState.Error(next)
            }
        }
    }
    fun retry(context: Context) = load(context, filters)
}
