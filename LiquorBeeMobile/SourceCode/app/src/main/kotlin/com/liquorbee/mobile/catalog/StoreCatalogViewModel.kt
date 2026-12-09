package com.liquorbee.mobile.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liquorbee.mobile.carts.CatalogRepository
import com.liquorbee.mobile.carts.upcMatches
import com.liquorbee.mobile.core.network.StoreCatalogItemDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CatalogKind(val label: String) { ALL("All"), BOTTLES("Bottles"), CASES("Cases") }

/**
 * Items matching the search and filters, in list order. A barcode-looking query (8+ digits) matches
 * main and additional barcodes the way scans do; anything else matches name, SKU or any barcode text.
 */
internal fun filterCatalog(items: List<StoreCatalogItemDto>, query: String, kind: CatalogKind, showInactive: Boolean): List<StoreCatalogItemDto> {
    val q = query.trim()
    val barcode = q.length >= 8 && q.all { it.isDigit() }
    return items.filter { item ->
        (showInactive || item.active) &&
            when (kind) { CatalogKind.ALL -> true; CatalogKind.BOTTLES -> !item.isCase; CatalogKind.CASES -> item.isCase } &&
            (q.isEmpty() || if (barcode) upcMatches(item.upc, q) || item.additionalUpcs.any { upcMatches(it, q) }
                else item.name.contains(q, true) || item.sku.contains(q, true) || item.upc.contains(q, true) ||
                    item.additionalUpcs.any { it.contains(q, true) })
    }
}

data class StoreCatalogState(
    val loading: Boolean = true,
    val error: String? = null,
    val items: List<StoreCatalogItemDto> = emptyList(),
    val visible: List<StoreCatalogItemDto> = emptyList(),
    val query: String = "",
    val kind: CatalogKind = CatalogKind.ALL,
    val showInactive: Boolean = false,
    val expandedId: String? = null,
    /** Item to scroll to (after following a case to its bottle item, or back); the token makes repeats fire. */
    val jumpTo: String? = null,
    val jumpToken: Int = 0,
    val byId: Map<String, StoreCatalogItemDto> = emptyMap(),
    /** A bottle item's cases, found through the case's bottle (same inventory id). */
    val casesByBottle: Map<String, List<StoreCatalogItemDto>> = emptyMap()
)

/** The store's whole item list: bottles and cases, searchable, with each case linked to its bottle item. */
class StoreCatalogViewModel(private val catalogRepository: CatalogRepository) : ViewModel() {
    private val _state = MutableStateFlow(StoreCatalogState())
    val state: StateFlow<StoreCatalogState> = _state.asStateFlow()
    private var filterJob: Job? = null

    init { load() }

    fun load(forceRefresh: Boolean = false) {
        _state.value = _state.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val items = catalogRepository.storeCatalog(forceRefresh)
                val (byId, casesByBottle) = withContext(Dispatchers.Default) {
                    items.associateBy { it.itemId } to items.filter { it.isCase && it.bottleItemId != null }.groupBy { it.bottleItemId!! }
                }
                _state.value = _state.value.copy(loading = false, items = items, byId = byId, casesByBottle = casesByBottle)
                refilter(immediate = true)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _state.value = _state.value.copy(loading = false, error = e.message ?: "Couldn't load your items. Try again.")
            }
        }
    }

    fun onQuery(value: String) { _state.value = _state.value.copy(query = value); refilter() }
    fun setKind(kind: CatalogKind) { _state.value = _state.value.copy(kind = kind); refilter(immediate = true) }
    fun setShowInactive(show: Boolean) { _state.value = _state.value.copy(showInactive = show); refilter(immediate = true) }

    fun toggle(itemId: String) {
        _state.value = _state.value.copy(expandedId = if (_state.value.expandedId == itemId) null else itemId)
    }

    /**
     * Go to another item in the list (a case's bottle item, or one of a bottle's cases): open it and scroll
     * to it, clearing the search and filters first when they would hide it.
     */
    fun jumpTo(itemId: String) {
        val s = _state.value
        val target = s.byId[itemId] ?: return
        val hidden = s.visible.none { it.itemId == itemId }
        _state.value = s.copy(expandedId = itemId, jumpTo = itemId, jumpToken = s.jumpToken + 1,
            query = if (hidden) "" else s.query, kind = if (hidden) CatalogKind.ALL else s.kind,
            showInactive = s.showInactive || !target.active)
        if (hidden || !target.active) refilter(immediate = true)
    }

    private fun refilter(immediate: Boolean = false) {
        filterJob?.cancel()
        filterJob = viewModelScope.launch {
            if (!immediate) delay(200)
            val s = _state.value
            val visible = withContext(Dispatchers.Default) { filterCatalog(s.items, s.query, s.kind, s.showInactive) }
            _state.value = _state.value.copy(visible = visible)
        }
    }
}
