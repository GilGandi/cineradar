package com.gilgandi.appfilmes.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage

/** Uma imagem para ampliar: [small] já está na tela e aparece enquanto [full] carrega, ou se ela não vier. */
class Picture(val small: String, val full: String, val label: String)

private const val MAX_ZOOM = 5f

/** As imagens na tela inteira. Pinça ou dois toques aproximam; um toque, o X ou voltar fecham; de lado, a próxima. */
@Composable
fun ImageViewer(pictures: List<Picture>, start: Int, onDismiss: () -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val pager = rememberPagerState(start.coerceIn(pictures.indices)) { pictures.size }
        var zoomed by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            // Com a imagem aproximada, arrastar anda por ela em vez de trocar.
            HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed) { i ->
                ZoomImage(pictures[i], current = i == pager.currentPage, onZoom = { zoomed = it }, onTap = onDismiss)
            }
            if (pictures.size > 1) Text(
                "${pager.currentPage + 1} de ${pictures.size}",
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp).background(Color(0x99000000), CircleShape).padding(horizontal = 12.dp, vertical = 4.dp),
            )
            IconButton(onDismiss, Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp).background(Color(0x99000000), CircleShape)) {
                Icon(Icons.Filled.Close, "Fechar a imagem", tint = Color.White)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoomImage(picture: Picture, current: Boolean, onZoom: (Boolean) -> Unit, onTap: () -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val tap by rememberUpdatedState(onTap)

    fun set(newScale: Float, newOffset: Offset) {
        scale = newScale.coerceIn(1f, MAX_ZOOM)
        // A imagem não sai da tela.
        val x = size.width * (scale - 1) / 2
        val y = size.height * (scale - 1) / 2
        offset = Offset(newOffset.x.coerceIn(-x, x), newOffset.y.coerceIn(-y, y))
        onZoom(scale > 1f)
    }
    // Passou para outra imagem: a de antes volta ao tamanho normal.
    LaunchedEffect(current) { if (!current) { scale = 1f; offset = Offset.Zero } }

    val gesture = rememberTransformableState { zoom, pan, _ -> set(scale * zoom, offset * zoom + pan) }
    Box(
        Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tap() },
                    onDoubleTap = { at ->
                        if (scale > 1f) set(1f, Offset.Zero)
                        else set(2.5f, (Offset(size.width / 2f, size.height / 2f) - at) * 1.5f) // aproxima onde tocou
                    },
                )
            }
            .transformable(gesture, canPan = { scale > 1f })
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    ) {
        AsyncImage(picture.small, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        AsyncImage(picture.full, picture.label, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
}
