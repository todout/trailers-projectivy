package com.projectivy.trailers

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.projectivy.trailers.data.CatalogRepository
import com.projectivy.trailers.model.CatalogParser
import com.projectivy.trailers.player.YouTubeController
import com.projectivy.trailers.ui.TrailersTvScreen
import com.projectivy.trailers.ui.TvUiState
import com.projectivy.trailers.updater.AppUpdater
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private var uiState by mutableStateOf(TvUiState())
    private lateinit var repository: CatalogRepository
    private lateinit var imageLoader: ImageLoader
    private lateinit var youTubeController: YouTubeController

    private var autoPlayJob: Job? = null
    private var miniBadgeJob: Job? = null
    private var toastJob: Job? = null
    private var isPlayerReady = false
    private var hasStartedInitialPlayback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()

        repository = CatalogRepository(applicationContext)
        imageLoader = ImageLoader.Builder(applicationContext)
            .memoryCache {
                MemoryCache.Builder(applicationContext)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "trailers_image_cache"))
                    .maxSizeBytes(100L * 1024L * 1024L)
                    .build()
            }
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()

        youTubeController = YouTubeController(
            onReadyCallback = {
                isPlayerReady = true
                if (!hasStartedInitialPlayback && uiState.currentItem != null) {
                    hasStartedInitialPlayback = true
                    scheduleAutoPlay(delayMs = 1500L)
                }
            },
            onStateCallback = { state -> handleYouTubeState(state) },
            onErrorCallback = {
                uiState = uiState.copy(isVideoBuffering = false, isVideoPlaying = false)
                showToast("Tráiler no disponible")
            }
        )

        uiState = uiState.copy(appVersionName = AppUpdater.getAppVersionName(this))

        setContent {
            TrailersTvScreen(
                state = uiState,
                imageLoader = imageLoader,
                youTubeController = youTubeController,
                onCardClick = { r, c ->
                    selectPosition(r, c, autoPlayDelayMs = 0L)
                    enterFullscreenAndPlay()
                },
                onCheckUpdatesClick = {
                    AppUpdater.checkForUpdates(this, isManual = true)
                }
            )
        }

        loadCatalog()
    }

    private fun hideSystemUi() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        )
    }

    private fun loadCatalog() {
        lifecycleScope.launch {
            val localRows = repository.loadLocalCatalog()
            if (localRows.isNotEmpty()) {
                uiState = uiState.copy(
                    rows = localRows,
                    isLoadingCatalog = false,
                    selectedRow = 0,
                    selectedCol = 0
                )
                if (isPlayerReady && !hasStartedInitialPlayback) {
                    hasStartedInitialPlayback = true
                    scheduleAutoPlay(delayMs = 1500L)
                }
            }

            // Sincronización silenciosa en segundo plano con GitHub
            val remoteRows = repository.fetchRemoteCatalog()
            if (remoteRows != null && remoteRows.isNotEmpty()) {
                val changed = CatalogParser.signature(remoteRows) != CatalogParser.signature(uiState.rows)
                if (changed || uiState.rows.isEmpty()) {
                    val safeRow = uiState.selectedRow.coerceIn(0, remoteRows.size - 1)
                    val safeCol = uiState.selectedCol.coerceIn(0, (remoteRows[safeRow].items.size - 1).coerceAtLeast(0))
                    uiState = uiState.copy(
                        rows = remoteRows,
                        isLoadingCatalog = false,
                        selectedRow = safeRow,
                        selectedCol = safeCol
                    )
                    if (isPlayerReady && !hasStartedInitialPlayback) {
                        hasStartedInitialPlayback = true
                        scheduleAutoPlay(delayMs = 1200L)
                    }
                }
            } else if (uiState.rows.isEmpty()) {
                uiState = uiState.copy(isLoadingCatalog = false)
            }
        }
    }

    private fun handleYouTubeState(state: Int) {
        when (state) {
            YouTubeController.STATE_PLAYING -> {
                uiState = uiState.copy(
                    isVideoPlaying = true,
                    isVideoBuffering = false,
                    isFullscreen = true,
                    showMiniBadge = true
                )
                scheduleHideMiniBadge()
            }
            YouTubeController.STATE_BUFFERING -> {
                uiState = uiState.copy(isVideoBuffering = true)
            }
            YouTubeController.STATE_PAUSED -> {
                uiState = uiState.copy(isVideoPlaying = false, isVideoBuffering = false)
            }
            YouTubeController.STATE_ENDED -> {
                uiState = uiState.copy(
                    isVideoPlaying = false,
                    isVideoBuffering = false,
                    isFullscreen = false,
                    showMiniBadge = false
                )
            }
        }
    }

    private fun scheduleAutoPlay(delayMs: Long) {
        autoPlayJob?.cancel()
        val item = uiState.currentItem ?: return
        autoPlayJob = lifecycleScope.launch {
            if (delayMs > 0) delay(delayMs)
            if (uiState.currentItem?.youtubeId == item.youtubeId && !uiState.isUpdateRowSelected) {
                uiState = uiState.copy(isVideoBuffering = true)
                youTubeController.loadVideo(item.youtubeId)
            }
        }
    }

    private fun scheduleHideMiniBadge() {
        miniBadgeJob?.cancel()
        miniBadgeJob = lifecycleScope.launch {
            delay(4000L)
            uiState = uiState.copy(showMiniBadge = false)
        }
    }

    private fun showToast(message: String) {
        toastJob?.cancel()
        uiState = uiState.copy(statusToast = message)
        toastJob = lifecycleScope.launch {
            delay(1800L)
            uiState = uiState.copy(statusToast = null)
        }
    }

    private fun selectPosition(newRow: Int, newCol: Int, autoPlayDelayMs: Long = 5000L) {
        val rows = uiState.rows
        if (rows.isEmpty()) return

        val clampedRow = newRow.coerceIn(0, rows.size)
        val clampedCol = if (clampedRow == rows.size) {
            0
        } else {
            newCol.coerceIn(0, (rows[clampedRow].items.size - 1).coerceAtLeast(0))
        }

        if (clampedRow == uiState.selectedRow && clampedCol == uiState.selectedCol && !uiState.isFullscreen) {
            return
        }

        autoPlayJob?.cancel()
        miniBadgeJob?.cancel()
        youTubeController.stopIfActive()

        uiState = uiState.copy(
            selectedRow = clampedRow,
            selectedCol = clampedCol,
            isFullscreen = false,
            isVideoPlaying = false,
            isVideoBuffering = false,
            showMiniBadge = false
        )

        if (clampedRow < rows.size && autoPlayDelayMs > 0L) {
            scheduleAutoPlay(autoPlayDelayMs)
        }
    }

    private fun enterFullscreenAndPlay() {
        if (uiState.isUpdateRowSelected) {
            AppUpdater.checkForUpdates(this, isManual = true)
            return
        }
        val item = uiState.currentItem ?: return
        autoPlayJob?.cancel()

        if (youTubeController.getLoadedVideoId() == item.youtubeId) {
            youTubeController.play()
        } else {
            uiState = uiState.copy(isVideoBuffering = true)
            youTubeController.loadVideo(item.youtubeId)
        }
        uiState = uiState.copy(isFullscreen = true, showMiniBadge = true)
        scheduleHideMiniBadge()
    }

    private fun pauseAndShowMenu() {
        autoPlayJob?.cancel()
        miniBadgeJob?.cancel()
        youTubeController.pause()
        uiState = uiState.copy(
            isFullscreen = false,
            isVideoPlaying = false,
            isVideoBuffering = false,
            showMiniBadge = false
        )
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) {
            return super.dispatchKeyEvent(event)
        }

        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (uiState.isFullscreen) {
                    pauseAndShowMenu()
                    return true
                }
                finish()
                return true
            }

            KeyEvent.KEYCODE_DPAD_UP -> {
                selectPosition(uiState.selectedRow - 1, 0)
                return true
            }

            KeyEvent.KEYCODE_DPAD_DOWN -> {
                selectPosition(uiState.selectedRow + 1, 0)
                return true
            }

            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (uiState.isFullscreen && uiState.isVideoPlaying) {
                    youTubeController.seekBy(-10)
                    showToast("⏪ -10s")
                } else {
                    selectPosition(uiState.selectedRow, uiState.selectedCol - 1)
                }
                return true
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (uiState.isFullscreen && uiState.isVideoPlaying) {
                    youTubeController.seekBy(10)
                    showToast("⏩ +10s")
                } else {
                    selectPosition(uiState.selectedRow, uiState.selectedCol + 1)
                }
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (uiState.isFullscreen) {
                    pauseAndShowMenu()
                } else {
                    enterFullscreenAndPlay()
                }
                return true
            }

            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (uiState.isVideoPlaying) {
                    pauseAndShowMenu()
                    showToast("⏸ Pausa")
                } else {
                    enterFullscreenAndPlay()
                }
                return true
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (uiState.isVideoPlaying) {
                    youTubeController.seekBy(10)
                    showToast("⏩ +10s")
                    return true
                }
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (uiState.isVideoPlaying) {
                    youTubeController.seekBy(-10)
                    showToast("⏪ -10s")
                    return true
                }
            }

            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                AppUpdater.checkForUpdates(this, isManual = true)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
    }

    override fun onPause() {
        super.onPause()
        youTubeController.pause()
    }

    override fun onDestroy() {
        autoPlayJob?.cancel()
        miniBadgeJob?.cancel()
        toastJob?.cancel()
        youTubeController.destroy()
        super.onDestroy()
    }
}
