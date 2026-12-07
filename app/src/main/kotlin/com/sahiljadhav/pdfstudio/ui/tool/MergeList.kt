
package com.sahiljadhav.pdfstudio.ui.tool

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import com.sahiljadhav.pdfstudio.util.formatBytes
import kotlinx.coroutines.launch

/** File list for Merge: first-page preview, long-press-drag reordering, up/down buttons, remove. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MergeList(
    vm: ToolViewModel,
    sources: List<SourceUi>,
    onMove: (Int, Int) -> Unit,
    onRemove: (Int) -> Unit,
    onPreview: (SourceUi) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val latest by rememberUpdatedState(sources)
    var draggingId by remember { mutableStateOf<Int?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()

    LazyColumn(
        state = listState,
        modifier = modifier.pointerInput(Unit) {
            fun itemAt(y: Float) = listState.layoutInfo.visibleItemsInfo.firstOrNull { y.toInt() in it.offset..(it.offset + it.size) }
            detectDragGesturesAfterLongPress(
                onDragStart = { offset ->
                    dragY = offset.y
                    draggingId = itemAt(offset.y)?.key as? Int
                },
                onDrag = { change, amount ->
                    change.consume()
                    dragY += amount.y
                    val id = draggingId ?: return@detectDragGesturesAfterLongPress
                    val target = itemAt(dragY)
                    val from = latest.indexOfFirst { it.id == id }
                    if (target != null && from >= 0 && target.index != from) onMove(from, target.index)
                    val h = listState.layoutInfo.viewportEndOffset
                    if (dragY < 100f) scope.launch { listState.scrollBy(-24f) }
                    else if (dragY > h - 100f) scope.launch { listState.scrollBy(24f) }
                },
                onDragEnd = { draggingId = null },
                onDragCancel = { draggingId = null },
            )
        },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(sources, key = { _, s -> s.id }) { index, s ->
            val dragging = draggingId == s.id
            val scale by animateFloatAsState(if (dragging) 1.03f else 1f, label = "drag")
            Card(
                modifier = Modifier.animateItem().scale(scale).alpha(if (dragging) 0.75f else 1f).fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(R.drawable.ic_drag, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.width(8.dp))
                    PageThumbnail(
                        vm, s.id, 0, 0,
                        Modifier.width(56.dp).height(76.dp).clip(RoundedCornerShape(8.dp)).clickable { onPreview(s) },
                        widthPx = 200,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${index + 1}. ${s.name}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text("${s.pageCount} pages · ${formatBytes(s.sizeBytes)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (s.wasDecrypted) Text("Unlocked with password", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Column {
                        AppIcon(R.drawable.ic_up, Modifier.size(32.dp).clickable(enabled = index > 0) { onMove(index, index - 1) }.padding(4.dp).alpha(if (index > 0) 1f else 0.3f))
                        AppIcon(R.drawable.ic_down, Modifier.size(32.dp).clickable(enabled = index < sources.lastIndex) { onMove(index, index + 1) }.padding(4.dp).alpha(if (index < sources.lastIndex) 1f else 0.3f))
                    }
                    AppIcon(R.drawable.ic_close, Modifier.size(36.dp).clickable { onRemove(s.id) }.padding(8.dp))
                }
            }
        }
    }
}
