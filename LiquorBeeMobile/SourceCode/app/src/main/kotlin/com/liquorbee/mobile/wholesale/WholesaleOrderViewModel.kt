package com.liquorbee.mobile.wholesale

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.liquorbee.mobile.core.network.ApiService
import com.liquorbee.mobile.core.network.CreatePickListItem
import com.liquorbee.mobile.core.network.CreatePickListRequest
import com.liquorbee.mobile.core.network.PickListSource
import com.liquorbee.mobile.core.network.WholesaleOrderDto
import com.liquorbee.mobile.core.ui.LbToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import com.liquorbee.mobile.core.network.PatchWholesaleOrderDto
import com.liquorbee.mobile.core.network.PatchWholesaleOrderItemDto
import com.liquorbee.mobile.core.network.SubCustomerCatalogItemDto

data class WholesaleOrderUiState(
    val order: WholesaleOrderDto? = null,
    val loading: Boolean = true,
    val error: String? = null,
    /** The order's existing Wholesale pick list, if one was already made (at checkout or from here). */
    val pickListId: Int? = null,
    val sending: Boolean = false,
    val toast: LbToast? = null,
    // ---- Wholesale Manager actions ----
    val markingReady: Boolean = false,
    val confirmDelete: Boolean = false,
    val deleting: Boolean = false,
    /** Editing: quantity per existing line (by index; 0 removes it), lines being added, and the notes. */
    val editing: Boolean = false,
    val editQty: List<Int> = emptyList(),
    val added: List<AddedLine> = emptyList(),
    val editNotes: String = "",
    val saving: Boolean = false,
    // search inside the editor
    val query: String = "",
    val searching: Boolean = false,
    val results: List<SubCustomerCatalogItemDto> = emptyList(),
    val searchMessage: SearchMessage? = null,
    val focusToken: Int = 0
) {
    /** Same rules as the web Wholesale Manager: Mark Ready for open orders, Edit only while not closed. */
    val canMarkReady: Boolean get() = order != null && (order.orderStatus == 0 || order.orderStatus == 1)
    val canEdit: Boolean get() = order != null && !order.isClosed
}

data class AddedLine(val item: SubCustomerCatalogItemDto, val qty: Int)

/** One wholesale order with its lines; can be sent to Pick Lists. */
class WholesaleOrderViewModel(
    private val api: ApiService,
    private val catalogRepository: com.liquorbee.mobile.carts.CatalogRepository,
    private val access: WholesaleAccess,
    private val orderId: String
) : ViewModel() {
    private val _uiState = MutableStateFlow(WholesaleOrderUiState())
    val uiState: StateFlow<WholesaleOrderUiState> = _uiState.asStateFlow()

    /** The last change this screen announced itself; others (a pick list marking it ready) reload it. */
    private var ownChange = -1

    init {
        load()
        viewModelScope.launch {
            access.ordersChanged.drop(1).collect { n ->
                val st = _uiState.value
                if (n != ownChange && !st.editing && !st.deleting && !st.saving) load()
            }
        }
    }

    private fun announceChange() { access.notifyOrdersChanged(); ownChange = access.ordersChanged.value }

    fun toastShown() { _uiState.value = _uiState.value.copy(toast = null) }

    fun load() {
        _uiState.value = _uiState.value.copy(loading = true, error = null)
        viewModelScope.launch {
            try {
                val response = api.getWholesaleOrderDetail(orderId)
                if (!response.isSuccessful) error(response.failureMessage("Could not load the order"))
                val order = response.body() ?: error("Order not found.")
                access.rememberOrderIds(listOf(order))
                _uiState.value = _uiState.value.copy(order = order, loading = false, pickListId = findPickList(order))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _uiState.value = _uiState.value.copy(loading = false, error = e.message ?: "Could not load the order.") }
        }
    }

    private suspend fun findPickList(order: WholesaleOrderDto): Int? = runCatching {
        val label = order.label.takeIf { it.isNotBlank() } ?: return null
        api.getPickLists(status = "all", source = PickListSource.WHOLESALE, search = label).body().orEmpty()
            .firstOrNull { it.sourceRef.equals(label, ignoreCase = true) }?.id
    }.getOrNull()

    fun sendToPickList(onCreated: (Int) -> Unit) {
        val order = _uiState.value.order ?: return
        if (_uiState.value.sending) return
        _uiState.value = _uiState.value.copy(sending = true)
        viewModelScope.launch {
            try {
                // Order lines are keyed by POS ItemId and only sometimes carry the SKU; the store catalog
                // fills in SKU + UPC so the pick list can be checked off by scanning.
                val byItemId = runCatching { catalogRepository.generalCatalog() }.getOrDefault(emptyList())
                    .filter { !it.itemId.isNullOrBlank() }.associateBy { it.itemId!!.trim() }
                val lines = order.items.orEmpty().mapNotNull { line ->
                    val match = line.itemId?.trim()?.let { byItemId[it] }
                    val code = line.itemCode?.takeIf { it.isNotBlank() } ?: match?.itemCode?.takeIf { it.isNotBlank() }
                        ?: line.itemId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val qty = Math.round(line.quantity).toInt().takeIf { it > 0 } ?: return@mapNotNull null
                    CreatePickListItem(code, line.itemName ?: match?.itemName, match?.upc?.takeIf { it.isNotBlank() }, qty)
                }
                if (lines.isEmpty()) error("This order has no items to pick.")
                val response = api.createPickList(CreatePickListRequest(
                    name = wholesalePickListName(order.label, order.customerName), source = PickListSource.WHOLESALE,
                    sourceRef = order.label.takeIf { it.isNotBlank() }, notes = order.notes, items = lines))
                val created = response.body()
                if (!response.isSuccessful || created == null) error(response.failureMessage("Could not create the pick list"))
                _uiState.value = _uiState.value.copy(sending = false, pickListId = created.id, toast = LbToast("Pick list created."))
                onCreated(created.id)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { _uiState.value = _uiState.value.copy(sending = false, toast = LbToast(e.message ?: "Could not create the pick list.", isError = true)) }
        }
    }

    // ---- Mark Ready ----

    fun markReady() {
        if (!_uiState.value.canMarkReady || _uiState.value.markingReady) return
        _uiState.value = _uiState.value.copy(markingReady = true)
        viewModelScope.launch {
            val toast = try {
                val response = api.markWholesaleOrderReady(orderId)
                when {
                    response.isSuccessful -> {
                        _uiState.value.order?.let { _uiState.value = _uiState.value.copy(order = it.copy(orderStatus = 2)) }
                        access.noteReady(orderId)
                        announceChange()
                        LbToast("Order marked ready.")
                    }
                    response.code() == 502 -> LbToast(POS_REJECTED_READY, isError = true)
                    else -> LbToast("Could not mark this order ready. Refresh to check its status, then retry.", isError = true)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { LbToast("Could not update the ready status. Refresh to check the order before retrying.", isError = true) }
            _uiState.value = _uiState.value.copy(markingReady = false, toast = toast)
        }
    }

    // ---- Delete ----

    fun askDelete() { _uiState.value = _uiState.value.copy(confirmDelete = true) }
    fun dismissDelete() { if (!_uiState.value.deleting) _uiState.value = _uiState.value.copy(confirmDelete = false) }

    fun delete(onDeleted: () -> Unit) {
        if (_uiState.value.deleting) return
        _uiState.value = _uiState.value.copy(deleting = true)
        viewModelScope.launch {
            try {
                val response = api.deleteWholesaleOrder(orderId)
                if (!response.isSuccessful) error(response.failureMessage("Could not delete the order"))
                access.noteDeleted(orderId)
                _uiState.value = _uiState.value.copy(deleting = false, confirmDelete = false)
                announceChange()
                onDeleted()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _uiState.value = _uiState.value.copy(deleting = false, confirmDelete = false,
                    toast = LbToast(e.message ?: "Could not delete the order. Please try again.", isError = true))
            }
        }
    }

    // ---- Edit: change quantities, remove or add lines, change notes ----

    private val itemSearch = CatalogItemSearch(catalogRepository)
    private var searchJob: Job? = null

    fun startEdit() {
        val order = _uiState.value.order ?: return
        if (!_uiState.value.canEdit) return
        _uiState.value = _uiState.value.copy(editing = true, added = emptyList(), editNotes = userNotesOf(order.notes),
            editQty = order.items.orEmpty().map { Math.round(it.quantity).toInt().coerceAtLeast(0) },
            query = "", results = emptyList(), searchMessage = null)
    }

    fun cancelEdit() {
        searchJob?.cancel()
        if (!_uiState.value.saving) _uiState.value = _uiState.value.copy(editing = false, query = "", results = emptyList(), searchMessage = null)
    }

    fun setLineQty(index: Int, qty: Int) {
        val list = _uiState.value.editQty.toMutableList()
        if (index !in list.indices) return
        list[index] = qty.coerceIn(0, MAX_EDIT_QTY)
        _uiState.value = _uiState.value.copy(editQty = list)
    }

    fun setAddedQty(index: Int, qty: Int) {
        val list = _uiState.value.added.toMutableList()
        if (index !in list.indices) return
        if (qty <= 0) list.removeAt(index) else list[index] = list[index].copy(qty = qty.coerceAtMost(MAX_EDIT_QTY))
        _uiState.value = _uiState.value.copy(added = list)
    }

    fun onEditNotes(v: String) { _uiState.value = _uiState.value.copy(editNotes = v) }

    fun onQuery(value: String) {
        searchJob?.cancel()
        _uiState.value = _uiState.value.copy(query = value, searching = value.isNotBlank(), searchMessage = null,
            results = if (value.isBlank()) emptyList() else _uiState.value.results)
        if (value.isBlank()) return
        searchJob = viewModelScope.launch { delay(250); runSearch(value, fromEnter = false) }
    }

    fun onSearchSubmit() {
        val value = _uiState.value.query
        if (value.isBlank()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch { runSearch(value, fromEnter = true) }
    }

    fun clearSearch() {
        searchJob?.cancel()
        _uiState.value = _uiState.value.copy(query = "", searching = false, results = emptyList(), searchMessage = null,
            focusToken = _uiState.value.focusToken + 1)
    }

    fun addResult(item: SubCustomerCatalogItemDto) = addToEdit(item, 1)

    private suspend fun runSearch(raw: String, fromEnter: Boolean) {
        when (val outcome = itemSearch.search(raw, fromEnter)) {
            is CatalogItemSearch.Outcome.Add -> addToEdit(outcome.item, outcome.qty)
            is CatalogItemSearch.Outcome.Pick -> _uiState.value = _uiState.value.copy(searching = false, results = outcome.items,
                searchMessage = outcome.message)
        }
    }

    /** A scanned/picked item: bump its existing line on the order, else its added line, else add one. */
    private fun addToEdit(item: SubCustomerCatalogItemDto, qty: Int) {
        val state = _uiState.value
        val lines = state.order?.items.orEmpty()
        val existing = lines.indexOfFirst { sameItem(it.itemId, it.itemCode, item) }
        val name = item.itemName ?: item.itemCode.orEmpty()
        val (editQty, added, now) = if (existing >= 0) {
            val q = state.editQty.toMutableList().also { it[existing] = (it[existing] + qty).coerceAtMost(MAX_EDIT_QTY) }
            Triple(q, state.added, q[existing])
        } else {
            val i = state.added.indexOfFirst { it.item.itemCode == item.itemCode && it.item.itemId == item.itemId }
            val a = state.added.toMutableList()
            if (i >= 0) a[i] = a[i].copy(qty = (a[i].qty + qty).coerceAtMost(MAX_EDIT_QTY)) else a.add(AddedLine(item, qty))
            Triple(state.editQty, a, a[if (i >= 0) i else a.lastIndex].qty)
        }
        _uiState.value = state.copy(editQty = editQty, added = added, query = "", searching = false, results = emptyList(),
            searchMessage = SearchMessage("✓ $name · $now on order", false), focusToken = state.focusToken + 1)
    }

    fun saveEdit() {
        val state = _uiState.value
        val order = state.order ?: return
        if (state.saving) return
        val lines = order.items.orEmpty()
        val items = lines.mapIndexed { i, line ->
            PatchWholesaleOrderItemDto(cartId = line.cartId, itemId = line.itemId, itemCode = line.itemCode, itemName = line.itemName,
                quantity = state.editQty.getOrElse(i) { Math.round(line.quantity).toInt() }, price = line.price, note = line.note)
        } + state.added.map { a ->
            PatchWholesaleOrderItemDto(itemId = a.item.itemId, itemCode = a.item.itemCode, itemName = a.item.itemName, quantity = a.qty)
        }
        if (items.none { it.quantity > 0 }) {
            _uiState.value = state.copy(toast = LbToast("An order needs at least one item. Delete the order instead.", isError = true))
            return
        }
        _uiState.value = state.copy(saving = true)
        viewModelScope.launch {
            try {
                val response = api.patchWholesaleOrder(PatchWholesaleOrderDto(orderId, items, state.editNotes.trim()))
                if (!response.isSuccessful) error(response.failureMessage("Could not update the order"))
                _uiState.value = _uiState.value.copy(saving = false, editing = false, toast = LbToast("Order updated."))
                announceChange()
                load()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _uiState.value = _uiState.value.copy(saving = false, toast = LbToast(e.message ?: "Could not update the order.", isError = true))
            }
        }
    }

    private fun sameItem(itemId: String?, itemCode: String?, item: SubCustomerCatalogItemDto): Boolean {
        val id = itemId?.trim()
        if (!id.isNullOrEmpty() && !item.itemId.isNullOrBlank()) return id.equals(item.itemId.trim(), ignoreCase = true)
        return !itemCode.isNullOrBlank() && itemCode.trim().equals(item.itemCode?.trim(), ignoreCase = true)
    }
}

internal const val POS_REJECTED_READY = "The POS terminal didn't accept the ready status, so this order was not marked ready. " +
    "Make sure the terminal is updated to the latest version, or reach out to the dev team if this keeps happening."
private const val MAX_EDIT_QTY = 99999

/**
 * The part of an order note the user wrote. The server keeps a first line of order metadata
 * ("Wholesale Order - ..." or "[W]...") itself and puts the notes it is sent after it, so editing
 * must send only what follows that line - sending it too would duplicate it on the order.
 */
internal fun userNotesOf(notes: String?): String {
    val lines = notes.orEmpty().lines()
    val first = lines.firstOrNull()?.trim().orEmpty()
    val isMetadata = first.startsWith("[W]") || first.startsWith("Wholesale Order ", ignoreCase = true)
    return (if (isMetadata) lines.drop(1) else lines).joinToString("\n").trim()
}
