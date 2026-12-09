package com.liquorbee.mobile.wholesale

import android.content.Context
import com.liquorbee.mobile.core.network.ApiService
import com.liquorbee.mobile.core.network.WholesaleOrderDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Whether this store sells wholesale - the same switch as the web's Wholesale Manager menu
 * (LiquorBeePosCustomers.WholesaleManagerEnabled via Profile/GetPosCustomerSettings).
 * The last answer is kept on the device so Home/Scan show the right tiles instantly; it's
 * re-checked each time Home opens. Unknown (never checked) counts as off.
 *
 * Also keeps the store's last orders list on the device so the Orders tab paints before any
 * network call returns.
 */
class WholesaleAccess(context: Context, private val api: ApiService) {
    private val prefs = context.getSharedPreferences("liquorbee_wholesale", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val ordersSerializer = ListSerializer(WholesaleOrderDto.serializer())

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    suspend fun refresh() {
        val response = runCatching { api.getPosCustomerSettings() }.getOrNull() ?: return
        if (!response.isSuccessful) return
        val on = response.body()?.wholesaleSettings?.wholesaleManagerEnabled == true
        _enabled.value = on
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
    }

    private val _ordersChanged = MutableStateFlow(0)
    /** Bumped when an order is edited, deleted or marked ready here, so open order lists reload. */
    val ordersChanged: StateFlow<Int> = _ordersChanged.asStateFlow()
    fun notifyOrdersChanged() { _ordersChanged.value += 1 }

    /**
     * Orders deleted or marked ready on this device this session. The server's quick list is a copy of
     * its last POS sync and can lag by minutes, so lists apply these on top: a deleted order doesn't come
     * back and a ready one doesn't fall back to Open.
     */
    private val localChanges = java.util.concurrent.ConcurrentHashMap<String, Int>()
    fun noteDeleted(orderId: String) { localChanges[orderId] = DELETED }
    fun noteReady(orderId: String) { localChanges[orderId] = 2 }
    fun applyLocalChanges(orders: List<WholesaleOrderDto>): List<WholesaleOrderDto> = orders.mapNotNull { o ->
        when (val c = o.orderId?.let { localChanges[it] }) {
            null -> o
            DELETED -> null
            else -> if (o.orderStatus < c) o.copy(orderStatus = c) else o
        }
    }

    fun savedOrders(): List<WholesaleOrderDto>? = try {
        prefs.getString(KEY_ORDERS, null)?.let { json.decodeFromString(ordersSerializer, it) }
    } catch (_: Exception) { null }

    fun saveOrders(orders: List<WholesaleOrderDto>) {
        // Headers only, capped so the prefs file stays small.
        val rows = orders.take(MAX_SAVED_ORDERS).map { it.copy(items = null) }
        prefs.edit().putString(KEY_ORDERS, json.encodeToString(ordersSerializer, rows)).apply()
        rememberOrderIds(orders)
    }

    /**
     * POS order ids by order number, so a wholesale pick list (which only knows "#50270") can act on
     * its order without loading the order list - that list can take minutes right after an order is placed.
     */
    fun rememberOrderIds(orders: Collection<WholesaleOrderDto>) {
        val ids = orderIds()
        var changed = false
        for (o in orders) {
            val id = o.orderId?.takeIf { it.isNotBlank() } ?: continue
            for (key in listOfNotNull(o.orderNumber, o.referenceNumber).map { it.trim() }.filter { it.isNotEmpty() }) {
                if (ids[key] != id) { ids.remove(key); ids[key] = id; changed = true }
            }
        }
        if (!changed) return
        while (ids.size > MAX_ORDER_IDS) ids.remove(ids.keys.first())
        prefs.edit().putString(KEY_ORDER_IDS, json.encodeToString(idsSerializer, ids)).apply()
    }

    fun orderIdFor(orderNumber: String): String? = orderIds()[orderNumber.trim()]

    private fun orderIds(): LinkedHashMap<String, String> = try {
        LinkedHashMap(prefs.getString(KEY_ORDER_IDS, null)?.let { json.decodeFromString(idsSerializer, it) } ?: emptyMap())
    } catch (_: Exception) { LinkedHashMap() }

    private val idsSerializer = kotlinx.serialization.builtins.MapSerializer(String.serializer(), String.serializer())

    fun reset() {
        prefs.edit().clear().apply()
        _enabled.value = false
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_ORDERS = "orders"
        const val MAX_SAVED_ORDERS = 300
        const val KEY_ORDER_IDS = "order_ids"
        const val DELETED = -1
        const val MAX_ORDER_IDS = 1000
    }
}
