package com.liquorbee.mobile.itemresolve

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.liquorbee.mobile.core.network.InventoryCategoryDto
import com.liquorbee.mobile.pricecheck.PopupPicker

@Composable
internal fun CreateCategoryPicker(categories: List<InventoryCategoryDto>, selected: String,
    disabled: Boolean = false, onSelect: (String) -> Unit) {
    Column {
        Text("Category", style = MaterialTheme.typography.labelMedium)
        PopupPicker("Category", selected,
            listOf("" to "Store default category") + categories.map { it.categoryId to it.name.orEmpty() },
            fallback = "", disabled = disabled || categories.isEmpty(), onSelect = onSelect)
        Text("Sales tax follows the category or uses the store default.", style = MaterialTheme.typography.bodySmall)
    }
}
