package com.liquorbee.mobile.carts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquorbee.mobile.core.network.ScannerSalesDto
import com.liquorbee.mobile.core.ui.*
import java.text.NumberFormat
import kotlin.math.ceil

internal data class StockForecast(val target: Int, val shortage: Int)

// Whole units to cover the chosen period at the last 7 complete days' rate.
internal fun stockForecast(units7: Double, weeks: Int, onHand: Int): StockForecast {
    require(weeks in 1..8)
    val target = ceil(units7.coerceAtLeast(0.0) * weeks).toInt()
    return StockForecast(target, (target - onHand.coerceAtLeast(0)).coerceAtLeast(0))
}

private fun period(n: Int) = if (n == 1) "1 week" else "$n weeks"

@Composable
internal fun ForecastControl(weeks: Int, onChange: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Dynamic reorder point", color = LbText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text("7-day unit sales × " + period(weeks), color = LbMuted, fontSize = 12.sp)
        }
        Box {
            OutlinedButton(onClick = { expanded = true }, shape = FieldShape,
                contentPadding = PaddingValues(horizontal = 10.dp), modifier = Modifier.heightIn(min = 44.dp)) {
                Text(period(weeks), color = LiquorBeeNavy)
                Icon(Icons.Filled.ArrowDropDown, "Forecast period", tint = LiquorBeeNavy)
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                for (n in 1..8) DropdownMenuItem(
                    text = { Text(period(n), fontWeight = if (n == weeks) FontWeight.Bold else FontWeight.Normal) },
                    onClick = { expanded = false; onChange(n) })
            }
        }
    }
}

@Composable
internal fun SalesSummary(sales: ScannerSalesDto?, onHand: Int, weeks: Int, loading: Boolean, retry: () -> Unit) {
    if (sales == null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (loading) "Loading sales…" else "Sales unavailable for this item",
                color = LbMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (!loading) TextButton(onClick = retry) { Text("Retry") }
        }
        return
    }
    val formatter = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 } }
    val f = stockForecast(sales.units7, weeks, onHand)
    val (message, color, tint) = when {
        f.target == 0 -> Triple("No net sales in the last 7 days", LbMuted, Color(0xFFF3F4F6))
        f.shortage > 0 -> Triple("Reorder " + f.shortage + if (f.shortage == 1) " unit" else " units",
            Color(0xFF9A3412), Color(0xFFFFF7ED))
        else -> Triple("Stock covers forecast", LbGood, Color(0xFFECFDF5))
    }
    Text("Units sold · through yesterday", color = LbMuted, fontSize = 12.sp,
        modifier = Modifier.padding(top = 8.dp, bottom = 5.dp))
    Column(Modifier.fillMaxWidth().clip(FieldShape).border(1.dp, LbBorder, FieldShape)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            listOf("1 week" to sales.units7, "30 days" to sales.units30, "90 days" to sales.units90).forEach { (label, value) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(label, fontSize = 12.sp, color = LbMuted)
                    Text(formatter.format(value), fontWeight = FontWeight.SemiBold,
                        color = LiquorBeeNavy, fontSize = 17.sp, style = TabularNumbers)
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(tint).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(message, color = color, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            val unitLabel = if (f.target == 1) "unit" else "units"
            Text("$onHand on hand · " + f.target + " $unitLabel needed for " + period(weeks), color = color, fontSize = 12.sp)
        }
    }
}
