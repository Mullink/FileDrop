package com.liquorbee.mobile.itemresolve

import com.liquorbee.mobile.core.network.CreateItemDefaultsDto
import com.liquorbee.mobile.core.network.CreateItemForPORequest
import com.liquorbee.mobile.core.network.CreateNewItemInSessionRequest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreateItemCategoryTest {
    @Test fun bothCreateRequestsCarryTheSelectedIdAndLeaveTaxToTheServer() {
        val defaults = Json.decodeFromString<CreateItemDefaultsDto>(
            """{"categories":[{"categoryId":"CategoryA","name":"Snacks"}]}""")
        val form = CreateItemForm(categoryId = defaults.categories.single().categoryId, baseName = "Sample")
            .withGeneratedName()
        val direct = CreateItemForPORequest("Sample", "ABC", "123", 1, 1.0, 2.0, 2.0, 0, form.categoryId)
        val count = CreateNewItemInSessionRequest(1, "Sample", "ABC", "123", form.categoryId)
        for (body in listOf(Json.encodeToString(direct), Json.encodeToString(count))) {
            val fields = Json.parseToJsonElement(body).jsonObject
            assertEquals("CategoryA", fields.getValue("categoryId").jsonPrimitive.content)
            assertFalse(fields.keys.any { it.contains("tax", ignoreCase = true) })
        }
    }

    @Test fun missingCategoriesAndDefaultSelectionAreBackwardsCompatible() {
        assertTrue(Json.decodeFromString<CreateItemDefaultsDto>("{}").categories.isEmpty())
        val direct = CreateItemForPORequest("Sample", "ABC", "123", 1, 1.0, 2.0, 2.0, 0)
        assertFalse(Json.encodeToString(direct).contains("categoryId"))
        assertFalse(Json.encodeToString(CreateNewItemInSessionRequest(1, "Sample", "ABC", "123")).contains("categoryId"))
    }
}
