package io.github.probecat.airplanescheduler.ui.help

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.probecat.airplanescheduler.R
import io.github.probecat.airplanescheduler.system.App
import io.github.probecat.airplanescheduler.ui.AppViewModel
import io.github.probecat.airplanescheduler.ui.SectionHeader
import io.github.probecat.airplanescheduler.ui.Subpage

@Composable
fun DebugScreen(viewModel: AppViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = App.from(context)
    val schedules by viewModel.schedules.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val access by viewModel.access.collectAsStateWithLifecycle()
    val now by viewModel.now.collectAsStateWithLifecycle()
    val airplane by app.airplane.collectAsStateWithLifecycle()
    val switching by app.transitions.inFlightCount.collectAsStateWithLifecycle()
    val engine by app.engine.states.collectAsStateWithLifecycle()
    val events by app.log.entries.collectAsStateWithLifecycle()
    val sections = DebugReport.sections(
        context = context,
        schedules = schedules,
        settings = settings,
        runtime = DebugReport.Runtime(access, engine, airplane, switching > 0),
        events = events,
        now = now,
    )
    Subpage(
        title = "Debug info",
        onBack = onBack,
        modifier = modifier,
        actions = {
            IconButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Airplane Scheduler debug info", DebugReport.text(sections)))
            }) {
                Icon(painterResource(R.drawable.ic_content_copy), contentDescription = "Copy")
            }
        },
    ) {
        SelectionContainer {
            Column(Modifier.padding(bottom = 24.dp)) {
                sections.forEach { SectionView(it) }
            }
        }
    }
}

@Composable
private fun SectionView(section: DebugReport.Section) = Column {
    SectionHeader(section.title)
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for ((label, value) in section.rows) {
            Row {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(152.dp),
                )
                Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
        }
    }
    // Lines scroll sideways instead of wrapping, so that each takes one row on small screens.
    if (section.lines.isNotEmpty()) {
        Column(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (line in section.lines) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    softWrap = false,
                )
            }
        }
    }
}
