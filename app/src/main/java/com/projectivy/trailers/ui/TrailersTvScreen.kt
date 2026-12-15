package com.projectivy.trailers.ui

import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Size
import com.projectivy.trailers.model.CatalogRow
import com.projectivy.trailers.model.TrailerItem
import com.projectivy.trailers.player.YouTubeController
import kotlinx.coroutines.delay

private val NetflixRed = Color(0xFFE50914)
private val CardBg = Color(0xFF181818)
private val CardDecodeSize = Size(144, 213)

data class TvUiState(
    val rows: List<CatalogRow> = emptyList(),
    val isLoadingCatalog: Boolean = true,
    val selectedRow: Int = 0,
    val selectedCol: Int = 0,
    val isFullscreen: Boolean = false,
    val isVideoPlaying: Boolean = false,
    val isVideoBuffering: Boolean = false,
    val showMiniBadge: Boolean = false,
    val statusToast: String? = null,
    val appVersionName: String = "3.1"
) {
    val isUpdateRowSelected: Boolean
        get() = rows.isNotEmpty() && selectedRow >= rows.size

    val currentItem: TrailerItem?
        get() = rows.getOrNull(selectedRow)?.items?.getOrNull(selectedCol)
}

@Composable
private fun YouTubeBackground(youTubeController: YouTubeController) {
    AndroidView(
        factory = { ctx ->
            youTubeController.createWebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
fun TrailersTvScreen(
    state: TvUiState,
    imageLoader: ImageLoader,
    youTubeController: YouTubeController,
    onCardClick: (Int, Int) -> Unit,
    onCheckUpdatesClick: () -> Unit
) {
    val context = LocalContext.current

    // Precarga COMPLETA al arranque (una sola vez): todos los pósters w185 (~1.5MB total)
    // quedan decodificados en RAM GPU + caché en disco para respuesta 0ms al navegar.
    LaunchedEffect(state.rows) {
        if (state.rows.isEmpty()) return@LaunchedEffect
        state.rows.forEach { row ->
            row.items.forEach { item ->
                if (item.cardPosterUrl.isNotBlank()) {
                    imageLoader.enqueue(
                        ImageRequest.Builder(context)
                            .data(item.cardPosterUrl)
                            .size(CardDecodeSize)
                            .allowHardware(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .build()
                    )
                }
            }
        }
        // Precargar primeros backdrops de las 3 primeras filas
        state.rows.take(3).forEach { row ->
            row.items.take(2).forEach { item ->
                if (item.heroBackdropUrl.isNotBlank()) {
                    imageLoader.enqueue(
                        ImageRequest.Builder(context)
                            .data(item.heroBackdropUrl)
                            .allowHardware(true)
                            .memoryCachePolicy(CachePolicy.ENABLED)
                            .diskCachePolicy(CachePolicy.ENABLED)
                            .build()
                    )
                }
            }
        }
    }

    // Debounce de 140ms para el Hero Backdrop: al moverse rápido con el D-Pad
    // el foco y las tarjetas reaccionan en 0ms sin decodificar backdrops intermedios.
    val rawHeroUrl = state.currentItem?.heroBackdropUrl.orEmpty()
    var debouncedHeroUrl by remember { mutableStateOf(rawHeroUrl) }

    LaunchedEffect(rawHeroUrl) {
        if (debouncedHeroUrl.isBlank()) {
            debouncedHeroUrl = rawHeroUrl
        } else {
            delay(140L)
            debouncedHeroUrl = rawHeroUrl
        }
        // Una vez frenado en una tarjeta, precargar backdrops vecinos en background
        val currentItems = state.rows.getOrNull(state.selectedRow)?.items.orEmpty()
        listOfNotNull(
            currentItems.getOrNull(state.selectedCol + 1)?.heroBackdropUrl,
            currentItems.getOrNull(state.selectedCol - 1)?.heroBackdropUrl,
            state.rows.getOrNull(state.selectedRow + 1)?.items?.firstOrNull()?.heroBackdropUrl
        ).forEach { url ->
            if (url.isNotBlank()) {
                imageLoader.enqueue(
                    ImageRequest.Builder(context)
                        .data(url)
                        .allowHardware(true)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .build()
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // 1. Capa de fondo aislada: jamás se recompone al mover el foco
        YouTubeBackground(youTubeController = youTubeController)

        // 2. Hero Backdrop (esquina superior derecha)
        val showHero = !(state.isFullscreen && state.isVideoPlaying)

        AnimatedVisibility(
            visible = showHero && debouncedHeroUrl.isNotBlank(),
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(350)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.68f)
                .fillMaxHeight(0.76f)
        ) {
            AsyncImage(
                model = remember(debouncedHeroUrl) {
                    ImageRequest.Builder(context)
                        .data(debouncedHeroUrl)
                        .crossfade(160)
                        .allowHardware(true)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .build()
                },
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 3. Máscara superior sutil
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black, Color(0x88000000), Color.Transparent)
                    )
                )
        )

        // 4. Viñetas cinematográficas
        AnimatedVisibility(
            visible = showHero,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(350)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to Color.Black,
                                0.34f to Color.Black,
                                0.56f to Color(0xCC000000),
                                0.78f to Color(0x33000000),
                                1.0f to Color.Transparent
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0x55000000),
                                0.30f to Color.Transparent,
                                0.62f to Color(0xD9000000),
                                0.86f to Color.Black
                            )
                        )
                )
            }
        }

        // 5. Panel OSD Izquierdo
        AnimatedVisibility(
            visible = !state.isFullscreen && !state.isLoadingCatalog,
            enter = slideInHorizontally(tween(220)) { -it / 2 } + fadeIn(tween(180)),
            exit = slideOutHorizontally(tween(240)) { -it } + fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 46.dp, top = 28.dp)
                .width(540.dp)
        ) {
            OsdLeftPanel(
                isUpdateRowSelected = state.isUpdateRowSelected,
                appVersionName = state.appVersionName,
                item = state.currentItem,
                isVideoBuffering = state.isVideoBuffering,
                isVideoPlaying = state.isVideoPlaying
            )
        }

        // 6. Mini Badge superior izquierdo
        AnimatedVisibility(
            visible = state.isFullscreen && state.showMiniBadge && state.currentItem != null,
            enter = slideInVertically(tween(240)) { -it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(240)) { -it } + fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 42.dp, top = 28.dp)
        ) {
            state.currentItem?.let { item ->
                MiniBadgeOverlay(item = item, imageLoader = imageLoader)
            }
        }

        // 7. Pill de feedback rápido (-10s / +10s / PAUSA)
        AnimatedVisibility(
            visible = state.statusToast != null,
            enter = fadeIn(tween(100)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 28.dp, end = 42.dp)
        ) {
            state.statusToast?.let { msg ->
                Box(
                    modifier = Modifier
                        .background(Color(0xCC111111), RoundedCornerShape(20.dp))
                        .border(1.dp, Color(0x44FFFFFF), RoundedCornerShape(20.dp))
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = msg,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // 8. Carruseles inferiores nativos
        AnimatedVisibility(
            visible = !state.isFullscreen && state.rows.isNotEmpty(),
            enter = slideInVertically(tween(200)) { it } + fadeIn(tween(160)),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(160)),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(270.dp)
        ) {
            CatalogRowsPanel(
                rows = state.rows,
                selectedRow = state.selectedRow,
                selectedCol = state.selectedCol,
                appVersionName = state.appVersionName,
                imageLoader = imageLoader,
                onCardClick = onCardClick,
                onCheckUpdatesClick = onCheckUpdatesClick
            )
        }

        // 9. Loader inicial
        AnimatedVisibility(
            visible = state.isLoadingCatalog,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(220)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF080808)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(
                        color = NetflixRed,
                        strokeWidth = 4.dp,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Cargando recomendaciones para vos...",
                        color = Color(0xDDFFFFFF),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun OsdLeftPanel(
    isUpdateRowSelected: Boolean,
    appVersionName: String,
    item: TrailerItem?,
    isVideoBuffering: Boolean,
    isVideoPlaying: Boolean
) {
    val title: String
    val subtitle: String
    val overview: String

    if (isUpdateRowSelected) {
        title = "ACTUALIZAR APLICACIÓN"
        subtitle = "SISTEMA • VERSIÓN v$appVersionName"
        overview = "Presioná OK en el control remoto para comprobar si hay una nueva versión disponible en GitHub."
    } else {
        title = item?.title.orEmpty()
        subtitle = item?.subtitle?.ifBlank { item.mediaType }.orEmpty()
        overview = item?.overview.orEmpty()
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle.uppercase(),
                color = NetflixRed,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.2.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = title.uppercase(),
            color = Color.White,
            fontSize = 34.sp,
            fontWeight = FontWeight.Black,
            lineHeight = 38.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        if (overview.isNotBlank()) {
            Text(
                text = overview,
                color = Color(0xE6FFFFFF),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (isVideoBuffering && !isVideoPlaying && !isUpdateRowSelected) {
            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .background(Color(0xAA000000), RoundedCornerShape(18.dp))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                CircularProgressIndicator(
                    color = NetflixRed,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = "Cargando tráiler...",
                    color = Color(0xE6FFFFFF),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun MiniBadgeOverlay(item: TrailerItem, imageLoader: ImageLoader) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .background(Color(0x99000000), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        if (item.cardPosterUrl.isNotBlank()) {
            AsyncImage(
                model = remember(item.cardPosterUrl) {
                    ImageRequest.Builder(context)
                        .data(item.cardPosterUrl)
                        .size(CardDecodeSize)
                        .allowHardware(true)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .build()
                },
                imageLoader = imageLoader,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(width = 40.dp, height = 58.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(CardBg)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.title.uppercase(),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.width(380.dp)
            )
            Text(
                text = item.subtitle.uppercase(),
                color = NetflixRed,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CatalogRowsPanel(
    rows: List<CatalogRow>,
    selectedRow: Int,
    selectedCol: Int,
    appVersionName: String,
    imageLoader: ImageLoader,
    onCardClick: (Int, Int) -> Unit,
    onCheckUpdatesClick: () -> Unit
) {
    val verticalState = rememberLazyListState()

    LaunchedEffect(selectedRow) {
        val target = selectedRow.coerceIn(0, rows.size)
        verticalState.animateScrollToItem(target)
    }

    LazyColumn(
        state = verticalState,
        contentPadding = PaddingValues(top = 6.dp, bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        userScrollEnabled = false,
        modifier = Modifier.fillMaxSize()
    ) {
        itemsIndexed(
            items = rows,
            key = { index, row -> "${index}_${row.category}" }
        ) { rIdx, row ->
            val rowAlpha = when {
                rIdx == selectedRow -> 1f
                rIdx == selectedRow + 1 -> 0.72f
                else -> 0.25f
            }
            CategoryRowItem(
                row = row,
                rowIndex = rIdx,
                isActiveRow = rIdx == selectedRow,
                selectedCol = if (rIdx == selectedRow) selectedCol else -1,
                rowAlpha = rowAlpha,
                imageLoader = imageLoader,
                onCardClick = onCardClick
            )
        }

        item(key = "footer_update_row") {
            val isSelected = selectedRow == rows.size
            val scale by animateFloatAsState(
                targetValue = if (isSelected) 1.06f else 1f,
                animationSpec = tween(65),
                label = "updateScale"
            )
            Box(
                modifier = Modifier
                    .padding(start = 46.dp, top = 8.dp, bottom = 24.dp)
                    .scale(scale)
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (isSelected) NetflixRed else Color(0x18FFFFFF))
                    .border(
                        width = 1.5.dp,
                        color = if (isSelected) Color.White else Color(0x33FFFFFF),
                        shape = RoundedCornerShape(22.dp)
                    )
                    .clickable { onCheckUpdatesClick() }
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(
                    text = "⚙  Comprobar actualizaciones de la app (v$appVersionName)",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun CategoryRowItem(
    row: CatalogRow,
    rowIndex: Int,
    isActiveRow: Boolean,
    selectedCol: Int,
    rowAlpha: Float,
    imageLoader: ImageLoader,
    onCardClick: (Int, Int) -> Unit
) {
    val horizontalState = rememberLazyListState()

    LaunchedEffect(isActiveRow, selectedCol) {
        if (isActiveRow && selectedCol >= 0) {
            val scrollIndex = (selectedCol - 2).coerceAtLeast(0)
            horizontalState.animateScrollToItem(scrollIndex)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(rowAlpha)
    ) {
        Text(
            text = row.category,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.4.sp,
            modifier = Modifier.padding(start = 46.dp, bottom = 4.dp)
        )

        LazyRow(
            state = horizontalState,
            contentPadding = PaddingValues(horizontal = 46.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            userScrollEnabled = false,
            modifier = Modifier.fillMaxWidth()
        ) {
            itemsIndexed(
                items = row.items,
                key = { cIdx, item -> "${rowIndex}_${cIdx}_${item.tmdbId.ifBlank { item.title }}" }
            ) { cIdx, item ->
                val isSelected = isActiveRow && cIdx == selectedCol
                PosterCard(
                    title = item.title,
                    posterUrl = item.cardPosterUrl,
                    isSelected = isSelected,
                    imageLoader = imageLoader,
                    onClick = remember(rowIndex, cIdx) { { onCardClick(rowIndex, cIdx) } }
                )
            }
        }
    }
}

@Composable
private fun PosterCard(
    title: String,
    posterUrl: String,
    isSelected: Boolean,
    imageLoader: ImageLoader,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val scale by animateFloatAsState(
        targetValue = if (isSelected) 1.12f else 1f,
        animationSpec = tween(65),
        label = "cardScale"
    )

    Box(
        modifier = Modifier
            .size(width = 96.dp, height = 142.dp)
            .scale(scale)
            .clip(RoundedCornerShape(8.dp))
            .background(CardBg)
            .border(
                width = if (isSelected) 2.5.dp else 1.5.dp,
                color = if (isSelected) NetflixRed else Color(0x28FFFFFF),
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
    ) {
        if (posterUrl.isNotBlank()) {
            AsyncImage(
                model = remember(posterUrl) {
                    ImageRequest.Builder(context)
                        .data(posterUrl)
                        .size(CardDecodeSize)
                        .allowHardware(true)
                        .crossfade(false)
                        .diskCachePolicy(CachePolicy.ENABLED)
                        .memoryCachePolicy(CachePolicy.ENABLED)
                        .build()
                },
                imageLoader = imageLoader,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (isSelected) 1f else 0.85f)
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color(0xEB000000))
                    )
                )
                .padding(horizontal = 5.dp, vertical = 4.dp)
        ) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
