package com.example.bookingregister.catalogue

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineDispatcher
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
internal class CatalogueScreenViewModel(private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default) : ViewModel() {
    private val mutable = MutableStateFlow<CatalogueScreenState>(CatalogueScreenState.Idle)
    val state = mutable.asStateFlow()
    var filters = CatalogueFilters()
        private set
    var scrollPosition = 0
    var scrollOffset = 0
    var scrollRowId: String? = null
    var detailDraft: CatalogueDetailDraft? = null
    var parentDraft: CatalogueParentDraft? = null
    var customDraft: CatalogueCustomDraft? = null
    private var projection: CatalogueScreenProjection? = null
    private val loadMutex = Mutex()
    private var job: Job? = null

    fun open(context: Context) {
        if (mutable.value == CatalogueScreenState.Idle) load(context, filters)
    }

    fun load(context: Context, next: CatalogueFilters, debounce: Boolean = false) {
        val app = context.applicationContext
        if (next != filters) {
            scrollPosition = 0
            scrollOffset = 0
            scrollRowId = null
            detailDraft = null
            parentDraft = null
            customDraft = null
        }
        filters = next
        job?.cancel()
        mutable.value = CatalogueScreenState.Loading(next)
        job = viewModelScope.launch {
            try {
                if (debounce) delay(150)
                val page = withContext(workerDispatcher) {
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
    fun detail(row: CatalogueScreenRow): CatalogueDetail? {
        val ready = mutable.value as? CatalogueScreenState.Ready ?: return null
        if (!ready.page.editingAllowed || row !in ready.page.rows || ready.page.filters != filters) return null
        return projection?.detail(filters.scope,filters.tab,row.id)
    }

    fun save(context: Context, detail: CatalogueDetail, change: CatalogueChange, reason: String): String? {
        if (mutable.value !is CatalogueScreenState.Ready) return "Catalogue is loading. Reopen the detail."
        val current = projection ?: return "Catalogue unavailable."
        return try {
            current.save(filters.scope,detail,change,"edit-" + java.util.UUID.randomUUID(),reason)
            load(context,filters.copy(offset = 0))
            null
        } catch (e: IllegalArgumentException) {
            e.message ?: "Invalid preference. Check the selected groups, units and revision."
        }
    }

    fun customOverview(): DemoCustomOverview? {
        val ready = mutable.value as? CatalogueScreenState.Ready ?: return null
        if (!ready.page.editingAllowed || ready.page.filters != filters) return null
        return projection?.customOverview(filters.scope)
    }

    fun saveCustom(context: Context, captured: DemoCatalogueScope, revision: Long,
                   change: CatalogueChange, reason: String): String? {
        if (mutable.value !is CatalogueScreenState.Ready) return "Catalogue unavailable; reopen editor."
        val current = projection ?: return "Catalogue unavailable."
        return try {
            current.saveCustom(filters.scope,captured,revision,change,"custom-edit-" + java.util.UUID.randomUUID(),reason)
            load(context,filters.copy(offset = 0))
            null
        } catch (e: IllegalArgumentException) {
            e.message ?: "Invalid custom record. Check identity, group, units and revision."
        }
    }

    fun vendorSettings(scope: CatalogueScope): ScopedCatalogueSettings {
        require(scope.propertyId in CataloguePreviewRepository.PROPERTIES)
        return projection?.vendorSettings(scope.propertyId)?.copy(scope = scope) ?: ScopedCatalogueSettings(scope)
    }

    fun parentOptions(): List<CatalogueParentOption> {
        val ready = mutable.value as? CatalogueScreenState.Ready ?: return emptyList()
        if (ready.page.filters != filters) return emptyList()
        return projection?.parentOptions(filters.tab).orEmpty()
    }

    fun parentDetail(id: String): CatalogueParentDetail? {
        val ready = mutable.value as? CatalogueScreenState.Ready ?: return null
        if (!ready.page.editingAllowed || ready.page.filters != filters) return null
        return projection?.parentDetail(filters.scope,filters.tab,id)
    }

    fun saveParent(context: Context, detail: CatalogueParentDetail, activation: Activation, reason: String): String? {
        if (mutable.value !is CatalogueScreenState.Ready) return "Catalogue unavailable; reopen editor."
        val current = projection ?: return "Catalogue unavailable."
        return try {
            current.saveParent(filters.scope,filters.tab,detail,activation,"parent-edit-" + java.util.UUID.randomUUID(),reason)
            load(context,filters.copy(offset = 0))
            null
        } catch (e: IllegalArgumentException) {
            e.message ?: "Invalid activation or outdated revision."
        }
    }

    fun retry(context: Context) = load(context, filters)
}
