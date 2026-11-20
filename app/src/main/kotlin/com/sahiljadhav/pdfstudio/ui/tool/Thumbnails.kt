package com.sahiljadhav.pdfstudio.ui.tool

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.sahiljadhav.pdfstudio.util.rotateBitmap

/** Lazily rendered page thumbnail (cached + memory bounded in the ViewModel). Cancelled when it leaves composition. */
@Composable
fun PageThumbnail(vm: ToolViewModel, sourceId: Int, pageIndex: Int, rotation: Int, modifier: Modifier = Modifier, widthPx: Int = 320) {
    val bmp by produceState<Bitmap?>(null, sourceId, pageIndex, widthPx) {
        value = vm.thumbnail(sourceId, pageIndex, widthPx)
    }
    Box(modifier.background(Color.White), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) {
            val shown = remember(b, rotation) { rotateBitmap(b, rotation) }
            Image(shown.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        } else {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
    }
}
