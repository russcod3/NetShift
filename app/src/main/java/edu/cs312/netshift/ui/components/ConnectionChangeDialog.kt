package edu.cs312.netshift.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import edu.cs312.netshift.model.NetworkTransport

@Composable
fun ConnectionChangeDialog(transport: NetworkTransport, onOkay: () -> Unit) {
    val name = if (transport == NetworkTransport.CELLULAR) "mobile data" else "Wi-Fi"
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Switched to $name") },
        text = { Text("Your current connection is now $name.") },
        confirmButton = { TextButton(onClick = onOkay) { Text("Okay") } },
    )
}
