package io.github.probecat.airplanescheduler.ui.schedules

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.data.Schedule
import io.github.probecat.airplanescheduler.ui.rememberFormat
import java.time.LocalDate

@Composable
fun DeleteDialog(schedule: Schedule, onClose: () -> Unit, onDelete: () -> Unit) {
    val label = rememberFormat().label(schedule, LocalDate.now())
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.delete_title)) },
        text = { Text(stringResource(R.string.delete_text, label)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onClose()
                    onDelete()
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.action_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
