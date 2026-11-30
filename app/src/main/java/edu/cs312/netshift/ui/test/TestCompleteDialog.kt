package edu.cs312.netshift.ui.test

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import edu.cs312.netshift.ui.components.CompletionBurst
import kotlin.math.min

@Composable
internal fun TestCompleteDialog(saveError: Boolean, onOkay: () -> Unit) {
    val artHeight = min(160f / LocalDensity.current.fontScale.coerceAtLeast(1f), LocalConfiguration.current.screenHeightDp * .22f).dp
    AlertDialog(
        onDismissRequest = onOkay,
        icon = { CompletionBurst(Modifier.fillMaxWidth().height(artHeight)) },
        title = { Text("Test complete") },
        text = { Text(if (saveError)
            "Your measurements are ready, but still need to be saved. Use Retry saving below."
        else "Your measurements are ready. The meter and results stay here. Tap Test again for another run.") },
        confirmButton = { TextButton(onClick = onOkay) { Text("Okay") } },
    )
}
