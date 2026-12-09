package com.liquorbee.mobile.pricecheck

import com.liquorbee.mobile.core.network.PriceCheckEditDto
import java.math.BigDecimal
import java.math.RoundingMode

internal fun adjustedQuantity(current: String, amount: String, subtract: Boolean): String? {
    val quantity = current.toIntOrNull() ?: return null
    val change = amount.toIntOrNull()?.takeIf { it > 0 } ?: return null
    val result = quantity.toLong() + if (subtract) -change.toLong() else change.toLong()
    return result.takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toString()
}

internal fun priceFromPercentage(cost: String, percent: String, margin: Boolean): String? {
    val c = cost.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: return null
    val p = percent.toBigDecimalOrNull() ?: return null
    val factor = p.divide(BigDecimal(100))
    val price = if (margin) {
        if (p >= BigDecimal(100)) return null
        c.divide(BigDecimal.ONE - factor, 2, RoundingMode.HALF_UP)
    } else (c * (BigDecimal.ONE + factor)).setScale(2, RoundingMode.HALF_UP)
    return price.takeIf { it > BigDecimal.ZERO }?.toPlainString()
}

internal fun pricePercentage(price: String, cost: String, margin: Boolean): String {
    val p = price.toBigDecimalOrNull() ?: return ""
    val c = cost.toBigDecimalOrNull() ?: return ""
    val divisor = if (margin) p else c
    if (divisor <= BigDecimal.ZERO) return ""
    return ((p - c) * BigDecimal(100)).divide(divisor, 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

/** A real, scannable barcode (not blank, all zeros or a MISSING- placeholder). */
internal fun isRealBarcode(upc: String?): Boolean {
    val u = upc?.trim().orEmpty()
    return u.isNotEmpty() && u.trim('0').isNotEmpty() && !u.startsWith("MISSING", ignoreCase = true)
}

private val BARCODE_PATTERN = Regex("^[A-Za-z0-9-]{1,50}$")
internal const val MAX_ADDITIONAL_UPCS = 20

internal data class PriceCheckDraft(
    val name: String, val upc: String, val sku: String, val description: String,
    val price: String, val cost: String, val quantity: String, val vendorId: String, val categoryId: String,
    val active: Boolean, val tracking: Boolean, val markup: String, val margin: String, val percentageError: String = "",
    /** Additional barcodes (empty, and never sent, when the server doesn't support them). */
    val extras: List<String> = emptyList()
) {
    companion object {
        fun from(item: PriceCheckEditDto) = PriceCheckDraft(item.name, item.upc, item.sku, item.description,
            item.price.toString(), item.cost.toString(), item.quantity.toString(), item.vendorId, item.categoryId,
            item.status == 1, item.trackInventory == 1,
            pricePercentage(item.price.toString(), item.cost.toString(), false), pricePercentage(item.price.toString(), item.cost.toString(), true),
            extras = item.additionalUpcs.orEmpty())
    }
    private fun extrasChanged(item: PriceCheckEditDto) =
        extras.map { it.uppercase() }.toSet() != item.additionalUpcs.orEmpty().map { it.uppercase() }.toSet()

    fun isDirty(item: PriceCheckEditDto) = name != item.name || upc != item.upc || sku != item.sku || description != item.description ||
        price.toDoubleOrNull() != item.price || cost.toDoubleOrNull() != item.cost || quantity.toIntOrNull() != item.quantity ||
        vendorId != item.vendorId || categoryId != item.categoryId || active != (item.status == 1) || tracking != (item.trackInventory == 1) ||
        percentageError.isNotEmpty() || extrasChanged(item)

    /** Why [code] can't be added as an additional barcode, or null when it can. */
    fun extraError(code: String): String? {
        val c = code.trim()
        return when {
            c.isEmpty() -> "Scan or type a barcode."
            !BARCODE_PATTERN.matches(c) -> "Barcodes use letters, digits and dashes, up to 50 characters."
            !isRealBarcode(c) -> "That's a placeholder, not a barcode."
            c.equals(upc.trim(), ignoreCase = true) -> "That's already the main UPC."
            extras.any { it.equals(c, ignoreCase = true) } -> "That barcode is already listed."
            extras.size >= MAX_ADDITIONAL_UPCS -> "An item can have up to $MAX_ADDITIONAL_UPCS additional barcodes."
            else -> null
        }
    }

    fun withExtra(code: String) = if (extraError(code) == null) copy(extras = extras + code.trim()) else this

    fun withoutExtra(code: String) = copy(extras = extras.filterNot { it.equals(code, ignoreCase = true) })

    /** Swap: [code] becomes the main UPC and the current main UPC (when it's a real barcode) becomes additional. */
    fun withMainUpc(code: String): PriceCheckDraft {
        val old = upc.trim()
        val rest = extras.filterNot { it.equals(code, ignoreCase = true) }
        return copy(upc = code, extras = if (isRealBarcode(old) && rest.none { it.equals(old, ignoreCase = true) }) listOf(old) + rest else rest)
    }

    fun withPricing(price: String = this.price, cost: String = this.cost) = copy(price = price, cost = cost,
        markup = pricePercentage(price, cost, false), margin = pricePercentage(price, cost, true), percentageError = "")

    fun withPercent(value: String, isMargin: Boolean): PriceCheckDraft {
        val next = priceFromPercentage(cost, value, isMargin)
        if (next == null) return if (isMargin) copy(margin = value, percentageError = "Use a positive cost and margin below 100%.")
            else copy(markup = value, percentageError = "Use a positive cost and markup above -100%.")
        return if (isMargin) copy(price = next, margin = value, markup = pricePercentage(next, cost, false), percentageError = "")
            else copy(price = next, markup = value, margin = pricePercentage(next, cost, true), percentageError = "")
    }

    fun error(item: PriceCheckEditDto): String? {
        val p = price.toBigDecimalOrNull()
        val c = cost.toBigDecimalOrNull()
        return when {
            name.isBlank() || name.length > 200 -> "Enter an item name, up to 200 characters."
            sku.isBlank() || sku.length > 50 -> "Enter a SKU, up to 50 characters."
            upc.length > 100 -> "UPC must be at most 100 characters."
            extras.any { it.equals(upc.trim(), ignoreCase = true) } -> "The main UPC is also listed as an additional barcode. Remove it there."
            description.length > 2000 -> "Description must be at most 2,000 characters."
            categoryId.isBlank() && categoryId != item.categoryId -> "Choose a category."
            p == null || p <= BigDecimal.ZERO || p > BigDecimal("99999999.99") || (p.toDouble() != item.price && p.stripTrailingZeros().scale() > 2) -> "Enter a positive price with at most two decimal places."
            c == null || c < BigDecimal.ZERO || c > BigDecimal("99999999.99") || (c.toDouble() != item.cost && c.stripTrailingZeros().scale() > 2) -> "Enter a non-negative cost with at most two decimal places."
            quantity.toIntOrNull() == null -> "Quantity must be a whole number."
            percentageError.isNotEmpty() -> percentageError
            else -> null
        }
    }

    fun request(item: PriceCheckEditDto): PriceCheckEditDto {
        require(error(item) == null)
        // Untouched text goes back exactly as loaded, so the server sees no change and never re-sends
        // it to the POS (an item's blank/"0" UPC re-sent is rejected as a duplicate).
        fun kept(edited: String, original: String) = if (edited.trim() == original.trim()) original else edited.trim()
        return item.copy(name = kept(name, item.name), upc = kept(upc, item.upc), sku = kept(sku, item.sku),
            description = if (description.trim() == item.description.trim()) item.description else description,
            price = price.toDouble(), cost = cost.toDouble(), quantity = quantity.toInt(), vendorId = vendorId,
            categoryId = categoryId, status = if (active) 1 else 0, trackInventory = if (tracking) 1 else 0,
            // Null (leave alone) when the server didn't send any - it doesn't support them.
            additionalUpcs = if (item.additionalUpcs == null) null else extras)
    }
}
