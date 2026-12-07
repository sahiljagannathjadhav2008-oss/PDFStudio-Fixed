
package com.sahiljadhav.pdfstudio.ui.tool

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import kotlinx.coroutines.launch

/**
 * Thumbnail grid used by Remove / Extract / Organize / Rotate. Tap = select. When [reorderable],
 * long-press then drag to move a page (the toolbar's move buttons offer the same without gestures).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PageGrid(
    vm: ToolViewModel,
    pages: List<PageItem>,
    selected: Set<Long>,
    multiSource: Boolean,
    reorderable: Boolean,
    onToggle: (Long) -> Unit,
    onMove: (Int, Int) -> Unit,
    onPreview: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()
    val latestPages by rememberUpdatedState(pages)
    var draggingUid by remember { mutableStateOf<Long?>(null) }
    var dragPos by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()
    val dragModifier = if (!reorderable) Modifier else Modifier.pointerInput(Unit) {
        fun itemAt(pos: Offset) = gridState.layoutInfo.visibleItemsInfo.firstOrNull {
            Rect(it.offset.x.toFloat(), it.offset.y.toFloat(), (it.offset.x + it.size.width).toFloat(), (it.offset.y + it.size.height).toFloat()).contains(pos)
        }
        // Own long-press-and-drag gesture observed in the Initial pass. The previous detectDragGesturesAfterLongPress sat outside the grid:
        // the grid's scroll handler consumed the first finger movement, which cancelled the drag, so pages never moved.
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val startKey = itemAt(down.position)?.key as? Long ?: return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            // Not consuming while waiting, so taps and normal scrolling keep working.
            val endedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var over = false
                while (!over) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id }
                    if (ch == null || !ch.pressed || (ch.position - down.position).getDistance() > slop) over = true
                }
                true
            }
            if (endedEarly == true) return@awaitEachGesture
            draggingUid = startKey
            dragPos = down.position
            try {
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume() // keeps the grid from scrolling under the dragged page
                    if (!ch.pressed) break
                    dragPos += ch.positionChange()
                    val target = itemAt(dragPos)
                    val from = latestPages.indexOfFirst { it.uid == startKey }
                    if (target != null && from >= 0 && target.index != from) onMove(from, target.index)
                    val h = gridState.layoutInfo.viewportSize.height
                    if (dragPos.y < 120f) scope.launch { gridState.scrollBy(-28f) }
                    else if (dragPos.y > h - 120f) scope.launch { gridState.scrollBy(28f) }
                }
            } finally {
                draggingUid = null
            }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        state = gridState,
        modifier = modifier.then(dragModifier),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(pages, key = { it.uid }) { item ->
            val index = pages.indexOfFirst { it.uid == item.uid }
            val isSelected = item.uid in selected
            val isDragging = draggingUid == item.uid
            val scale by animateFloatAsState(if (isDragging) 1.06f else 1f, label = "drag")
            Box(
                Modifier
                    .animateItem()
                    .scale(scale)
                    .alpha(if (isDragging) 0.7f else 1f)
                    .aspectRatio(0.72f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onToggle(item.uid) },
            ) {
                Surface(
                    Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(if (isSelected) 3.dp else 1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    color = androidx.compose.ui.graphics.Color.White,
                ) {
                    PageThumbnail(vm, item.sourceId, item.pageIndex, item.rotation, Modifier.fillMaxSize().padding(2.dp))
                }
                Text(
                    "${index + 1}" + if (multiSource) " · F${item.sourceId + 1}" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.9f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                if (isSelected) {
                    Box(
                        Modifier.align(Alignment.TopStart).padding(6.dp).size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center,
                    ) { AppIcon(R.drawable.ic_check, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary) }
                }
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))
                        .clickable { onPreview(index) },
                    contentAlignment = Alignment.Center,
                ) { AppIcon(R.drawable.ic_zoom, Modifier.size(16.dp)) }
            }
        }
    }
}
