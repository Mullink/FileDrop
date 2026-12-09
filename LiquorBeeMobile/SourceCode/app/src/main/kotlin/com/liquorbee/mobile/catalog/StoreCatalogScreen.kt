package com.liquorbee.mobile.catalog

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquorbee.mobile.core.network.StoreCatalogItemDto
import com.liquorbee.mobile.core.ui.*
import java.text.NumberFormat
import java.util.Locale

private val CaseColor = Color(0xFFB45309)

/**
 * Item Catalog: the store's whole item list, scrollable and searchable (name, SKU or any barcode, or a
 * scan into the search box). Case items are listed too; each case links to its bottle item and each
 * bottle item lists its cases. Open item shows the full Edit Item (or Item Details when view only).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoreCatalogScreen(viewModel: StoreCatalogViewModel, onBack: () -> Unit, onOpenItem: (String) -> Unit) {
    val state by viewModel.state.collectAsState()
    val money = remember { NumberFormat.getCurrencyInstance(Locale.US) }
    val listState = rememberLazyListState()
    BackHandler(onBack = onBack)

    // Scroll to the item a "Bottle item" / case link pointed at once it's in the (re)filtered list.
    var handledJump by remember { mutableIntStateOf(0) }
    LaunchedEffect(state.jumpToken, state.visible) {
        if (state.jumpToken == handledJump) return@LaunchedEffect
        val index = state.visible.indexOfFirst { it.itemId == state.jumpTo }
        if (index >= 0) { handledJump = state.jumpToken; listState.animateScrollToItem(index) }
    }

    Scaffold(
        containerColor = LbPage,
        topBar = {
            TopAppBar(title = { Text("Item Catalog", fontSize = 19.sp, fontWeight = FontWeight.Medium) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { IconButton(onClick = { viewModel.load(forceRefresh = true) }, enabled = !state.loading) { Icon(Icons.Filled.Refresh, "Reload items") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = LiquorBeeNavy, titleContentColor = Color.White,
                    navigationIconContentColor = Color.White, actionIconContentColor = Color.White))
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.background(Color.White).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = state.query, onValueChange = viewModel::onQuery, singleLine = true,
                    placeholder = { Text("Search name, SKU or barcode", color = LbFaint) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = LbMuted) },
                    trailingIcon = { if (state.query.isNotEmpty()) IconButton(onClick = { viewModel.onQuery("") }) { Icon(Icons.Filled.Close, "Clear search", tint = LbMuted) } },
                    shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = LbBorder, focusedBorderColor = LbActive))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CatalogKind.entries.forEach { kind ->
                        FilterChip(selected = state.kind == kind, onClick = { viewModel.setKind(kind) }, label = { Text(kind.label) })
                    }
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.clickable { viewModel.setShowInactive(!state.showInactive) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = state.showInactive, onCheckedChange = viewModel::setShowInactive)
                        Text("Inactive", color = LbText, fontSize = 13.sp, modifier = Modifier.padding(end = 4.dp))
                    }
                }
            }
            HorizontalDivider(color = LbBorder)
            when {
                state.loading && state.items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = LbActive)
                        Text("Loading your items…", color = LbMuted, fontSize = 14.sp)
                    }
                }
                state.error != null && state.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(state.error!!, color = LbBad, fontSize = 14.sp)
                        OutlinedButton(onClick = { viewModel.load(forceRefresh = true) }) { Text("Try again") }
                    }
                }
                else -> {
                    val cases = state.visible.count { it.isCase }
                    Text("${"%,d".format(state.visible.size)} items" + (if (cases > 0) " · ${"%,d".format(cases)} cases" else "") +
                        (if (state.loading) " · refreshing…" else ""),
                        color = LbMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                    if (state.visible.isEmpty()) {
                        Text(if (state.query.isBlank()) "No items to show." else "No items match \"${state.query.trim()}\".",
                            color = LbMuted, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
                    }
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(state.visible, key = { it.itemId }) { item ->
                            CatalogRow(item, expanded = state.expandedId == item.itemId, money = money,
                                bottle = item.bottleItemId?.let { state.byId[it] },
                                cases = if (item.isCase) emptyList() else state.casesByBottle[item.itemId].orEmpty(),
                                onToggle = { viewModel.toggle(item.itemId) }, onJump = viewModel::jumpTo, onOpen = { onOpenItem(item.itemId) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogRow(item: StoreCatalogItemDto, expanded: Boolean, money: NumberFormat, bottle: StoreCatalogItemDto?,
    cases: List<StoreCatalogItemDto>, onToggle: () -> Unit, onJump: (String) -> Unit, onOpen: () -> Unit) {
    Surface(color = Color.White, shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, if (expanded) LbActive.copy(alpha = 0.5f) else LbBorder), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.clickable(onClick = onToggle).padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (item.isCase) Badge("CASE OF ${item.caseSize}", CaseColor)
                        if (!item.active) Badge("INACTIVE", LbMuted)
                    }
                    Text(item.name.ifBlank { item.sku }, color = LbText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = if (expanded) 4 else 2, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 8.dp)) {
                    Text(money.format(item.price), color = LbGood, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(if (item.isCase) "${item.quantity} btl on hand" else "${item.quantity} on hand", color = LbMuted, fontSize = 12.sp)
                }
            }
            val barcodes = listOf(item.upc).filter { it.isNotBlank() } + item.additionalUpcs
            Text(listOfNotNull("SKU ${item.sku.ifBlank { "—" }}", barcodes.firstOrNull()?.let { "UPC $it" },
                (barcodes.size - 1).takeIf { it > 0 }?.let { "+$it barcode" + if (it > 1) "s" else "" }).joinToString("  ·  "),
                color = LbMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.isCase) {
                // A case's bottle item: the loose item with the same inventory id.
                if (bottle != null) LinkLine("Bottle item: ${bottle.name}") { onJump(bottle.itemId) }
                else Text("Bottle item not found in your list.", color = LbFaint, fontSize = 12.sp)
            } else if (cases.isNotEmpty() && !expanded) {
                Text(cases.joinToString("  ·  ") { "Case of ${it.caseSize}" }, color = CaseColor, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            if (expanded) {
                HorizontalDivider(color = LbDivider, modifier = Modifier.padding(vertical = 6.dp))
                Detail("Cost", money.format(item.cost))
                if (item.categoryName.isNotBlank()) Detail("Category", item.categoryName)
                if (item.vendorName.isNotBlank()) Detail("Vendor", item.vendorName)
                // Other vendors this item has come in from on scanned invoices.
                if (item.additionalVendors.isNotEmpty())
                    Detail(if (item.vendorName.isBlank()) "Vendors" else "Also from", item.additionalVendors.joinToString(", "))
                Detail("UPC", item.upc.ifBlank { "None" })
                if (item.additionalUpcs.isNotEmpty()) Detail("Additional", item.additionalUpcs.joinToString(", "))
                if (cases.isNotEmpty()) {
                    Text("Cases", color = LbMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp))
                    cases.forEach { c -> LinkLine("Case of ${c.caseSize} · ${money.format(c.price)}" + if (!c.active) " · inactive" else "") { onJump(c.itemId) } }
                }
                Button(onClick = onOpen, shape = RoundedCornerShape(6.dp), modifier = Modifier.padding(top = 6.dp).heightIn(min = 44.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = LiquorBeeNavy)) { Text("Open item") }
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.background(color.copy(alpha = 0.1f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
}

@Composable
private fun LinkLine(text: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = LbActive, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = LbActive, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Row {
        Text(label, color = LbMuted, fontSize = 13.sp, modifier = Modifier.width(84.dp))
        Text(value, color = LbText, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}
