package com.winlator.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.winlator.R
import com.winlator.ui.theme.WinlatorTheme

/**
 * Compose content for the legacy loading overlays ([com.winlator.core.PreloaderDialog]
 * and [com.winlator.core.DownloadProgressDialog]).
 *
 * The Java facades keep their original show/close API and own the Dialog window;
 * this file only renders the centered Material3 card. State lives in the plain
 * holder classes below so background-thread callers keep working exactly as they
 * did with the old XML views, and text/icon/progress writes recompose in place.
 */
class PreloaderDialogState {
    var text by mutableStateOf("")
    var icon by mutableStateOf<Bitmap?>(null)
}

class DownloadProgressDialogState {
    var text by mutableStateOf<String?>(null)
    var progress by mutableIntStateOf(0)
    var cancelCallback by mutableStateOf<Runnable?>(null)

    /** Bytes transferred so far; -1 total means the size is unknown (chunked response). */
    var downloadedBytes by mutableLongStateOf(0)
    var totalBytes by mutableLongStateOf(-1)

    /** Estimated seconds remaining, smoothed over recent samples; -1 until estimable. */
    var etaSeconds by mutableLongStateOf(-1)

    /** Smoothed transfer rate in bytes/sec; 0 until estimable. */
    var transferRateBytesPerSec by mutableDoubleStateOf(0.0)

    private var lastSampleBytes = 0L
    private var lastSampleTimeMs = 0L

    fun resetProgress() {
        progress = 0
        downloadedBytes = 0
        totalBytes = -1
        etaSeconds = -1
        transferRateBytesPerSec = 0.0
        lastSampleBytes = 0
        lastSampleTimeMs = 0
    }

    /**
     * Records a byte-count progress sample. Derives the percent (when the total
     * is known) and an ETA from an exponentially smoothed transfer rate, so a
     * single fast/slow burst does not make the estimate jump around.
     */
    fun updateProgress(downloaded: Long, total: Long) {
        val downloadedClamped = downloaded.coerceAtLeast(0)
        downloadedBytes = downloadedClamped
        totalBytes = total
        if (total > 0) {
            progress = ((downloadedClamped * 100) / total).toInt().coerceIn(0, 100)
        }

        val now = System.currentTimeMillis()
        if (lastSampleTimeMs > 0) {
            val elapsedMs = now - lastSampleTimeMs
            val deltaBytes = downloadedClamped - lastSampleBytes
            if (elapsedMs > 0 && deltaBytes > 0) {
                val instantRate = deltaBytes * 1000.0 / elapsedMs
                transferRateBytesPerSec = if (transferRateBytesPerSec == 0.0) {
                    instantRate
                } else {
                    transferRateBytesPerSec * 0.7 + instantRate * 0.3
                }
            }
        }
        lastSampleBytes = downloadedClamped
        lastSampleTimeMs = now

        etaSeconds = if (total > downloadedClamped && transferRateBytesPerSec > 0) {
            ((total - downloadedClamped) / transferRateBytesPerSec).toLong()
        } else {
            -1
        }
    }
}

object LoadingDialogUI {
    @JvmStatic
    fun bindPreloader(view: ComposeView, state: PreloaderDialogState) {
        view.setContent {
            WinlatorTheme(christmasDecoration = false) {
                PreloaderContent(state)
            }
        }
    }

    @JvmStatic
    fun bindDownloadProgress(view: ComposeView, state: DownloadProgressDialogState) {
        view.setContent {
            WinlatorTheme(christmasDecoration = false) {
                DownloadProgressContent(state)
            }
        }
    }
}

@Composable
private fun PreloaderContent(state: PreloaderDialogState) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .widthIn(min = 220.dp, max = 320.dp)
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(40.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        strokeWidth = 4.dp,
                    )
                    val icon = state.icon
                    if (icon != null) {
                        Spacer(Modifier.width(16.dp))
                        Image(
                            bitmap = icon.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                }
                if (state.text.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = state.text,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadProgressContent(state: DownloadProgressDialogState) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(min = 280.dp, max = 340.dp)
                    .padding(horizontal = 24.dp, vertical = 20.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = state.text ?: stringResource(R.string.downloading_file),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(16.dp))
                    // With an unknown total the bar is indeterminate; a "0%" label would lie.
                    if (state.totalBytes > 0 || state.progress > 0) {
                        Text(
                            text = "${state.progress}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (state.totalBytes > 0) {
                    LinearProgressIndicator(
                        progress = { state.progress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                }
                DownloadDetailsRow(state)
                val cancelCallback = state.cancelCallback
                if (cancelCallback != null) {
                    Spacer(Modifier.height(16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        TextButton(onClick = { cancelCallback.run() }) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Secondary line under the bar: transferred/total size on the left, ETA on the
 * right. Hidden until the first byte-count sample arrives so percent-only
 * callers (setProgress) keep the compact card.
 */
@Composable
private fun DownloadDetailsRow(state: DownloadProgressDialogState) {
    val total = state.totalBytes
    val downloaded = state.downloadedBytes
    if (total < 0 && downloaded == 0L) return

    val context = LocalContext.current
    val bytesText = if (total > 0) {
        "${Formatter.formatShortFileSize(context, downloaded)} / ${Formatter.formatShortFileSize(context, total)}"
    } else {
        stringResource(R.string.download_bytes_downloaded, Formatter.formatShortFileSize(context, downloaded))
    }
    val etaText = when {
        total <= 0 || downloaded >= total -> null
        state.etaSeconds > 0 -> stringResource(
            R.string.download_eta_left,
            DateUtils.formatElapsedTime(state.etaSeconds),
        )
        else -> stringResource(R.string.download_eta_calculating)
    }
    val speedText = if (state.transferRateBytesPerSec > 0) {
        stringResource(
            R.string.download_speed,
            Formatter.formatShortFileSize(context, state.transferRateBytesPerSec.toLong()),
        )
    } else {
        null
    }
    val rightText = listOfNotNull(speedText, etaText).joinToString(" · ")

    Spacer(Modifier.height(12.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = bytesText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (rightText.isNotEmpty()) {
            Spacer(Modifier.width(16.dp))
            Text(
                text = rightText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
