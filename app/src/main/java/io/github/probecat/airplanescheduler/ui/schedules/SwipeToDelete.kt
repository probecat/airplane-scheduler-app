package io.github.probecat.airplanescheduler.ui.schedules

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.probecat.airplanescheduler.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// A swipe far enough asks to delete, and the card springs back into view while the dialog asks.
@Composable
internal fun SwipeToDelete(onDelete: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val scope = rememberCoroutineScope()
    var offset by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }
    var width by remember { mutableIntStateOf(0) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val maxReach = with(LocalDensity.current) { SWIPE_MAX_REACH.toPx() }
    val drag = rememberDraggableState { delta -> offset = (offset + delta).coerceIn(-width.toFloat(), width.toFloat()) }
    Box(
        modifier
            .onSizeChanged { width = it.width }
            .draggable(
                drag,
                Orientation.Horizontal,
                reverseDirection = rtl,
                onDragStarted = { settling?.cancel() },
                onDragStopped = {
                    if (abs(offset) >= minOf(width * SWIPE_DELETE, maxReach)) onDelete()
                    settling = scope.launch { animate(offset, 0f) { value, _ -> offset = value } }
                },
            ),
    ) {
        if (offset != 0f) {
            Box(
                Modifier.matchParentSize(),
                contentAlignment = if (offset > 0) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                val fill = with(LocalDensity.current) { abs(offset).toDp() - 8.dp }
                Surface(
                    shape = RoundedCornerShape(CARD_CORNER),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxHeight().width(fill.coerceAtLeast(0.dp)),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = null)
                    }
                }
            }
        }
        Box(Modifier.offset { IntOffset((if (rtl) -offset else offset).roundToInt(), 0) }) { content() }
    }
}

private const val SWIPE_DELETE = 0.35f
private val SWIPE_MAX_REACH = 160.dp
