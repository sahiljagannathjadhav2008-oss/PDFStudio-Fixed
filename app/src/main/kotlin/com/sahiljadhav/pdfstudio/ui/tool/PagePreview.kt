package com.sahiljadhav.pdfstudio.ui.tool

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sahiljadhav.pdfstudio.R
import com.sahiljadhav.pdfstudio.ui.components.AppIcon
import com.sahiljadhav.pdfstudio.util.rotateBitmap

/** Full-screen page preview with pinch-zoom/pan and previous/next navigation. */
@Composable
fun PagePreviewDialog(vm: ToolViewModel, items: List<PageItem>, startIndex: Int, onDismiss: () -> Unit) {
    var index by remember { mutableIntStateOf(startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val item = items.getOrNull(index)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xE6000000)), contentAlignment = Alignment.Center) {
            if (item != null) {
                val bmp by produceState<Bitmap?>(null, item.sourceId, item.pageIndex) {
                    value = vm.previewBitmap(item.sourceId, item.pageIndex, 1400)
                }
                val b = bmp
                if (b == null) {
                    CircularProgressIndicator(color = Color.White)
                } else {
                    val shown = remember(b, item.rotation) { rotateBitmap(b, item.rotation) }
                    Image(
                        shown.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    scale = (scale * zoom).coerceIn(1f, 5f)
                                    offset = if (scale > 1f) offset + pan else Offset.Zero
                                }
                            }
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp).align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Page ${index + 1} / ${items.size}", color = Color.White, modifier = Modifier.weight(1f))
                Box(Modifier.size(44.dp).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    AppIcon(R.drawable.ic_close, Modifier.size(26.dp), tint = Color.White)
                }
            }
            Row(Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (index > 0) Box(Modifier.size(52.dp).clickable { index--; scale = 1f; offset = Offset.Zero }, contentAlignment = Alignment.Center) {
                        AppIcon(R.drawable.ic_left, Modifier.size(32.dp), tint = Color.White)
                    }
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (index < items.lastIndex) Box(Modifier.size(52.dp).clickable { index++; scale = 1f; offset = Offset.Zero }, contentAlignment = Alignment.Center) {
                        AppIcon(R.drawable.ic_right, Modifier.size(32.dp), tint = Color.White)
                    }
                }
            }
        }
    }
}
