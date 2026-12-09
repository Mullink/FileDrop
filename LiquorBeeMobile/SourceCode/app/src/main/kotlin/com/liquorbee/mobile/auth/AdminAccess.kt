package com.liquorbee.mobile.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.liquorbee.mobile.LiquorBeeApplication
import com.liquorbee.mobile.core.network.ApiService
import com.liquorbee.mobile.core.network.MobileAdminPinRequest
import com.liquorbee.mobile.core.ui.LbBad
import com.liquorbee.mobile.core.ui.LbMuted
import kotlinx.coroutines.launch
import java.io.IOException

/** Shown wherever an item change is blocked because the admin PIN wasn't entered. */
const val VIEW_ONLY_NOTE = "View only. Tap VIEW ONLY at the top of Home and enter the admin PIN to change items."

/**
 * Whether this session may change items - false when the store has a mobile admin PIN that wasn't
 * entered (see LiquorBeeApplication.canEditItems).
 */
@Composable
fun rememberCanEditItems(): Boolean {
    val app = LocalContext.current.applicationContext as LiquorBeeApplication
    val canEdit by app.canEditItems.collectAsState()
    return canEdit
}

/** Checks the admin PIN: null when it's correct, otherwise the message to show. */
suspend fun checkAdminPin(api: ApiService, pin: String): String? {
    if (pin.isBlank()) return "Enter the admin PIN."
    return try {
        val response = api.verifyMobileAdminPin(MobileAdminPinRequest(pin.trim()))
        when {
            response.isSuccessful && response.body() == true -> null
            response.isSuccessful -> "That PIN isn't right."
            else -> response.errorBody()?.string()?.trim()?.trim('"')?.takeIf { it.isNotBlank() && it.length < 200 }
                ?: "Couldn't check the PIN. Try again."
        }
    } catch (e: IOException) {
        "Couldn't reach the server. Check your connection and try again."
    } catch (e: Exception) {
        "Couldn't check the PIN. Try again."
    }
}

/** Home's Admin Login: the admin PIN unlocks item changes until Exit Admin, without logging out of the store. */
@Composable
fun AdminPinDialog(onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as LiquorBeeApplication
    val scope = rememberCoroutineScope()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val submit: () -> Unit = {
        if (!working) {
            working = true
            error = null
            scope.launch {
                val problem = checkAdminPin(app.apiService, pin)
                working = false
                if (problem == null) {
                    app.setAdminAccess(pinRequired = true, unlocked = true)
                    onDismiss()
                } else {
                    error = problem
                    pin = ""
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        containerColor = Color.White,
        title = { Text("Admin Login") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("The admin PIN lets you change prices, quantities and other item details.", color = LbMuted, fontSize = 13.sp)
                OutlinedTextField(
                    value = pin, onValueChange = { pin = it.take(20); error = null },
                    label = { Text("Admin PIN") }, singleLine = true, enabled = !working,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (pin.isNotBlank()) submit() }),
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { Text(it, color = LbBad, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = !working && pin.isNotBlank()) {
                if (working) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Log in")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Cancel") } }
    )
}
