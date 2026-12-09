package com.liquorbee.mobile.wholesale

import com.liquorbee.mobile.carts.CatalogRepository
import com.liquorbee.mobile.carts.matchBarcode
import com.liquorbee.mobile.carts.matchCatalogBarcode
import com.liquorbee.mobile.core.network.SubCustomerCatalogItemDto
import com.liquorbee.mobile.itemresolve.ItemMatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SearchMessage(val text: String, val isError: Boolean)

/**
 * The Scan screen's matching for a search box that adds straight to a list (the wholesale cart, an order
 * being edited): an exact barcode or SKU adds the item, a case barcode adds a case's worth of its bottle
 * item, anything else lists matches to tap.
 */
class CatalogItemSearch(private val catalogRepository: CatalogRepository) {
    sealed interface Outcome {
        data class Add(val item: SubCustomerCatalogItemDto, val qty: Int) : Outcome
        data class Pick(val items: List<SubCustomerCatalogItemDto>, val message: SearchMessage?) : Outcome
    }

    private var catalog: List<SubCustomerCatalogItemDto>? = null

    /** [fromEnter]: the scanner (or keyboard) finished the entry; otherwise typing paused. */
    suspend fun search(raw: String, fromEnter: Boolean): Outcome {
        val q = raw.trim()
        val items = try {
            catalog ?: catalogRepository.generalCatalog().also { catalog = it }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            return Outcome.Pick(emptyList(), SearchMessage(e.message ?: "Could not load items. Check your connection and try again.", true))
        }
        val (exact, matches) = withContext(Dispatchers.Default) {
            val upcHits = matchCatalogBarcode(items, q).distinctBy { it.itemCode }
            val codeHits = items.filter { it.itemCode?.trim().equals(q, ignoreCase = true) }.distinctBy { it.itemCode }
            val contains = items.asSequence().filter {
                it.itemName?.contains(q, ignoreCase = true) == true ||
                    it.itemCode?.contains(q, ignoreCase = true) == true ||
                    it.upc?.contains(q, ignoreCase = true) == true
            }.distinctBy { it.itemCode to it.upc }.take(60).toList()
            val exact = when {
                upcHits.isNotEmpty() && (fromEnter || q.length >= 6) -> upcHits
                fromEnter -> codeHits
                else -> emptyList()
            }
            exact to contains
        }
        // Not a bottle barcode: a case's? Its bottle item (same SKU), a case's worth.
        if (exact.isEmpty() && ItemMatching.looksLikeBarcode(q) && (fromEnter || q.length >= 6)) {
            val case = matchBarcode(catalogRepository.caseBarcodes(), q) { it.upc }.firstOrNull()
            if (case != null) {
                val bottles = items.filter { it.itemCode?.trim().equals(case.sku, ignoreCase = true) }
                if (bottles.size == 1) return Outcome.Add(bottles.first(), case.caseSize)
                return Outcome.Pick(bottles, SearchMessage(
                    if (bottles.isEmpty()) "${case.name.ifBlank { case.sku }} is a case of ${case.caseSize}, but its bottle item (SKU ${case.sku}) isn't in your item list."
                    else "Case of ${case.caseSize} · pick the bottle item", bottles.isEmpty()))
            }
        }
        if (exact.size == 1) return Outcome.Add(exact.first(), 1)
        val shown = if (exact.size > 1) exact else matches
        return Outcome.Pick(shown, if (shown.isEmpty() && fromEnter) SearchMessage("No item found for \"$q\".", true) else null)
    }
}
