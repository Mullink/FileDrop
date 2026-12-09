package com.liquorbee.mobile.wholesale

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquorbee.mobile.carts.TabularNumbers
import com.liquorbee.mobile.carts.money
import com.liquorbee.mobile.core.network.WholesaleOrderDto
import com.liquorbee.mobile.core.ui.LbBorder
import com.liquorbee.mobile.core.ui.LbEmpty
import com.liquorbee.mobile.core.ui.LbFaint
import com.liquorbee.mobile.core.ui.LbFooter
import com.liquorbee.mobile.core.ui.LbMuted
import com.liquorbee.mobile.core.ui.LbPanel
import com.liquorbee.mobile.core.ui.LbPanelShape
import com.liquorbee.mobile.core.ui.LbPrimaryButton
import com.liquorbee.mobile.core.ui.LbScreen
import com.liquorbee.mobile.core.ui.LbSecondaryButton
import com.liquorbee.mobile.core.ui.LbSectionTitle
import com.liquorbee.mobile.core.ui.LbText
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.liquorbee.mobile.auth.VIEW_ONLY_NOTE
import com.liquorbee.mobile.auth.rememberCanEditItems
import com.liquorbee.mobile.carts.ScanSearchField
import com.liquorbee.mobile.core.ui.LbActive
import com.liquorbee.mobile.core.ui.LbBad
import com.liquorbee.mobile.core.ui.LbGood

@Composable
fun WholesaleOrderScreen(viewModel: WholesaleOrderViewModel, onBack: () -> Unit, onOpenPickList: (Int) -> Unit,
                         /** Viewing (not editing): a scan opens Scan, as on other screens. */
                         onScanElsewhere: (String) -> Unit = {}) {
    val uiState by viewModel.uiState.collectAsState()
    val order = uiState.order

    LbScreen(
        title = order?.label?.takeIf { it.isNotBlank() }?.let { "Order #$it" } ?: "Order",
        onBack = onBack,
        bottomBar = {
            if (order != null && uiState.editing) Column(Modifier.fillMaxWidth().background(LbFooter)) {
                HorizontalDivider(color = LbBorder)
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LbSecondaryButton("Cancel", onClick = viewModel::cancelEdit, enabled = !uiState.saving, modifier = Modifier.weight(1f))
                    LbPrimaryButton("Save changes", onClick = viewModel::saveEdit, loading = uiState.saving, modifier = Modifier.weight(1f))
                }
            } else if (order != null) Column(Modifier.fillMaxWidth().background(LbFooter)) {
                HorizontalDivider(color = LbBorder)
                Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    val listId = uiState.pickListId
                    if (listId != null) LbSecondaryButton("Open pick list", onClick = { onOpenPickList(listId) }, modifier = Modifier.fillMaxWidth())
                    else LbPrimaryButton("Send to pick list", onClick = { viewModel.sendToPickList {} }, loading = uiState.sending,
                        enabled = !order.items.isNullOrEmpty(), modifier = Modifier.fillMaxWidth())
                }
            }
        },
        toast = uiState.toast,
        onToastShown = viewModel::toastShown
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                uiState.loading && order == null -> LbEmpty("Loading order…", loading = true)
                order == null -> LbEmpty("Couldn't load the order", uiState.error) { LbSecondaryButton("Try again", onClick = viewModel::load) }
                uiState.editing -> EditBody(order, uiState, viewModel)
                else -> OrderBody(order, uiState, viewModel)
            }
        }
    }

    if (!uiState.editing) com.liquorbee.mobile.core.ui.ScanCapture(key = "wholesale-order-view", onScan = onScanElsewhere)
    if (uiState.confirmDelete) AlertDialog(
        onDismissRequest = viewModel::dismissDelete, containerColor = Color.White,
        title = { Text("Delete order?", color = LbText, fontWeight = FontWeight.Medium) },
        text = { Text("Order #${order?.label.orEmpty()} will be permanently deleted from the POS. This cannot be undone.", color = LbMuted) },
        confirmButton = {
            TextButton(onClick = { viewModel.delete(onDeleted = onBack) }, enabled = !uiState.deleting) {
                Text(if (uiState.deleting) "Deleting…" else "Delete order", color = LbBad)
            }
        },
        dismissButton = { TextButton(onClick = viewModel::dismissDelete, enabled = !uiState.deleting) { Text("Cancel", color = LbText) } }
    )
}

/** Mark Ready / Edit / Delete, as on the web Wholesale Manager's order drawer. Edit and Delete need the admin PIN. */
@Composable
private fun OrderActions(uiState: WholesaleOrderUiState, viewModel: WholesaleOrderViewModel) {
    val order = uiState.order ?: return
    val canChange = rememberCanEditItems()
    Column(Modifier.padding(top = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!order.isClosed) {
                if (order.orderStatus == 2) LbSecondaryButton("Ready ✓", onClick = {}, enabled = false, modifier = Modifier.weight(1f))
                else LbPrimaryButton("Mark Ready", onClick = viewModel::markReady, loading = uiState.markingReady,
                    enabled = uiState.canMarkReady, modifier = Modifier.weight(1f))
            }
            LbSecondaryButton("Edit", onClick = viewModel::startEdit, enabled = canChange && uiState.canEdit, modifier = Modifier.weight(1f))
            LbSecondaryButton("Delete", onClick = viewModel::askDelete, enabled = canChange, color = LbBad, modifier = Modifier.weight(1f))
        }
        if (!canChange) Text(VIEW_ONLY_NOTE.replace("change items", "edit or delete orders"), color = LbMuted, fontSize = 12.sp,
            modifier = Modifier.padding(top = 6.dp))
        else if (order.isClosed) Text("Closed orders cannot be edited.", color = LbMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Editing: quantities (0 removes a line), scan or search to add, notes. Saved with PatchManagementOrder like the web page. */
@Composable
private fun EditBody(order: WholesaleOrderDto, uiState: WholesaleOrderUiState, viewModel: WholesaleOrderViewModel) {
    val lines = order.items.orEmpty()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(uiState.focusToken) {
        kotlinx.coroutines.delay(150)
        runCatching { focus.requestFocus() }
        keyboard?.hide()
    }
    // Outside the list: a list row can be rebuilt while focused, which drops what the scanner types.
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
            ScanSearchField(value = uiState.query, loading = uiState.searching, onValueChange = viewModel::onQuery,
                onSubmit = viewModel::onSearchSubmit, onClear = viewModel::clearSearch, modifier = Modifier.focusRequester(focus))
            uiState.searchMessage?.let { msg ->
                Text(msg.text, color = if (msg.isError) LbBad else LbGood, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            }
        }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().weight(1f)) {
        if (uiState.results.isNotEmpty()) {
            items(uiState.results, key = { "r:" + it.itemCode + ":" + it.upc }) { item ->
                SearchResultRow(item, inCart = 0) { viewModel.addResult(item) }
            }
            item { HorizontalDivider(color = LbBorder, modifier = Modifier.padding(vertical = 4.dp)) }
        }
        item { LbSectionTitle("Items", trailing = itemCount(uiState.editQty.count { it > 0 } + uiState.added.size)) }
        items(lines.size) { i ->
            val line = lines[i]
            val qty = uiState.editQty.getOrElse(i) { 0 }
            LineRow(title = line.itemName ?: line.itemCode ?: "Item",
                subtitle = listOfNotNull(line.itemCode, "${money(line.price)} each", if (qty == 0) "removed" else null).joinToString("  ·  "),
                qty = qty, trailing = money(line.price * qty), onQty = { viewModel.setLineQty(i, it) })
        }
        items(uiState.added.size) { i ->
            val a = uiState.added[i]
            LineRow(title = a.item.itemName ?: a.item.itemCode.orEmpty(), subtitle = listOfNotNull(a.item.itemCode, "new").joinToString("  ·  "),
                qty = a.qty, trailing = null, onQty = { viewModel.setAddedQty(i, it) })
        }
        item {
            OutlinedTextField(value = uiState.editNotes, onValueChange = viewModel::onEditNotes, label = { Text("Notes") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
    }
}

@Composable
private fun OrderBody(order: WholesaleOrderDto, uiState: WholesaleOrderUiState, viewModel: WholesaleOrderViewModel) {
    val items = order.items.orEmpty()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        item {
            LbPanel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(order.customerName?.takeIf { it.isNotBlank() } ?: "General Customer", color = LbText, fontSize = 16.sp,
                            fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        shortDate(order.createdDate)?.let { Text("Placed $it", color = LbMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)) }
                    }
                    StatusPill(order)
                }
                // Bordered three-column summary strip, like the web order drawer.
                Row(Modifier.fillMaxWidth().padding(top = 12.dp).height(IntrinsicSize.Min).border(1.dp, LbBorder, LbPanelShape)) {
                    SummaryCell("Items", "${items.size}", Modifier.weight(1f))
                    Box(Modifier.width(1.dp).fillMaxHeight().background(LbBorder))
                    SummaryCell("Units", "${items.sumOf { Math.round(it.quantity).toInt() }}", Modifier.weight(1f))
                    Box(Modifier.width(1.dp).fillMaxHeight().background(LbBorder))
                    SummaryCell("Total", money(order.total), Modifier.weight(1f))
                }
                order.notes?.takeIf { it.isNotBlank() }?.let {
                    Text("Notes", color = LbMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
                    Text(it, color = LbText, fontSize = 14.sp)
                }
                OrderActions(uiState, viewModel)
            }
        }
        item { LbSectionTitle("Items", trailing = itemCount(items.size)) }
        if (items.isEmpty()) item { Text("No items on this order.", color = LbMuted, fontSize = 14.sp) }
        items(items) { line ->
            LbPanel(padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(line.itemName ?: line.itemCode ?: "Item", color = LbText, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(line.itemCode, line.size, "${money(line.price)} each").joinToString("  ·  "),
                            color = LbFaint, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("× ${fmtQty(line.quantity)}", color = LbText, fontSize = 15.sp, fontWeight = FontWeight.Medium, style = TabularNumbers)
                        Text(money(line.price * line.quantity), color = LbMuted, fontSize = 12.sp, style = TabularNumbers)
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryCell(label: String, value: String, modifier: Modifier) {
    Column(modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = LbMuted, fontSize = 12.sp)
        Text(value, color = LbText, fontSize = 15.sp, fontWeight = FontWeight.Medium, style = TabularNumbers, maxLines = 1)
    }
}

private fun fmtQty(q: Double) = if (q % 1.0 == 0.0) q.toLong().toString() else q.toString()

