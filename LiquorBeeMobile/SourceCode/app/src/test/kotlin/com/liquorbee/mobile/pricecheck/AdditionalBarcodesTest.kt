package com.liquorbee.mobile.pricecheck

import com.liquorbee.mobile.carts.matchCatalogBarcode
import com.liquorbee.mobile.catalog.CatalogKind
import com.liquorbee.mobile.catalog.filterCatalog
import com.liquorbee.mobile.core.network.PriceCheckEditDto
import com.liquorbee.mobile.core.network.StoreCatalogItemDto
import com.liquorbee.mobile.core.network.SubCustomerCatalogItemDto
import org.junit.Assert.*
import org.junit.Test

class AdditionalBarcodesTest {
    private val item = PriceCheckEditDto("item", "rev", "Name", "080480015404", "S1", 10.0, 5.0, 3, "vendor",
        additionalUpcs = listOf("0080480015411"))

    @Test fun addRemoveAndValidate() {
        val draft = PriceCheckDraft.from(item)
        assertEquals(listOf("0080480015411"), draft.extras)
        assertFalse(draft.isDirty(item))
        assertEquals("That's already the main UPC.", draft.extraError("080480015404"))
        assertEquals("That barcode is already listed.", draft.extraError("0080480015411"))
        assertNotNull(draft.extraError("MISSING-1"))
        assertNotNull(draft.extraError("12 34"))
        val added = draft.withExtra(" 012345678905 ")
        assertEquals(listOf("0080480015411", "012345678905"), added.extras)
        assertTrue(added.isDirty(item))
        assertEquals(listOf("0080480015411", "012345678905"), added.request(item).additionalUpcs)
        assertFalse(added.withoutExtra("012345678905").isDirty(item))
    }

    @Test fun makeMainSwapsWithTheCurrentUpc() {
        val swapped = PriceCheckDraft.from(item).withMainUpc("0080480015411")
        assertEquals("0080480015411", swapped.upc)
        assertEquals(listOf("080480015404"), swapped.extras)
        val request = swapped.request(item)
        assertEquals("0080480015411", request.upc)
        assertEquals(listOf("080480015404"), request.additionalUpcs)
        // A placeholder main UPC isn't kept as an additional barcode.
        val placeholder = item.copy(upc = "MISSING-S1")
        assertEquals(emptyList<String>(), PriceCheckDraft.from(placeholder).withMainUpc("0080480015411").extras)
    }

    @Test fun olderServerWithoutExtrasLeavesThemAlone() {
        val old = item.copy(additionalUpcs = null)
        assertNull(PriceCheckDraft.from(old).copy(price = "11.0").request(old).additionalUpcs)
    }

    @Test fun scansFindItemsByAdditionalBarcode() {
        val catalog = listOf(
            SubCustomerCatalogItemDto(itemId = "a", itemCode = "A", upc = "111111111117"),
            SubCustomerCatalogItemDto(itemId = "b", itemCode = "B", upc = "222222222224", additionalUpcs = listOf("0333333333331")))
        assertEquals(listOf("b"), matchCatalogBarcode(catalog, "333333333331").map { it.itemId })
        assertEquals(listOf("a"), matchCatalogBarcode(catalog, "111111111117").map { it.itemId })
        assertTrue(matchCatalogBarcode(catalog, "444444444440").isEmpty())
    }

    @Test fun catalogFilter() {
        val items = listOf(
            StoreCatalogItemDto(itemId = "b", name = "Tito's Vodka 750ml", sku = "100", upc = "619947000020", additionalUpcs = listOf("0619947000037")),
            StoreCatalogItemDto(itemId = "c", name = "Tito's Vodka Case(12)", sku = "100", upc = "10619947000027", isCase = true, caseSize = 12, bottleItemId = "b"),
            StoreCatalogItemDto(itemId = "x", name = "Old Rum", sku = "200", active = false))
        assertEquals(listOf("b", "c"), filterCatalog(items, "tito", CatalogKind.ALL, false).map { it.itemId })
        assertEquals(listOf("c"), filterCatalog(items, "", CatalogKind.CASES, false).map { it.itemId })
        assertEquals(listOf("b"), filterCatalog(items, "619947000037", CatalogKind.ALL, false).map { it.itemId })
        assertEquals(listOf("x"), filterCatalog(items, "rum", CatalogKind.ALL, true).map { it.itemId })
        assertTrue(filterCatalog(items, "rum", CatalogKind.ALL, false).isEmpty())
    }
}
